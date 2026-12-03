package com.meapet.mobile.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meapet.mobile.R
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.backup.BackupCategory
import com.meapet.mobile.backup.BackupContentMapper
import com.meapet.mobile.backup.BackupCollector
import com.meapet.mobile.backup.BackupContents
import com.meapet.mobile.backup.BackupExporter
import com.meapet.mobile.backup.BackupImportException
import com.meapet.mobile.backup.BackupImporter
import com.meapet.mobile.backup.BackupInspector
import com.meapet.mobile.backup.BackupService
import com.meapet.mobile.backup.BackupSources
import com.meapet.mobile.backup.ManifestRejectException
import com.meapet.mobile.dataconv.dataConversionCauseMessage
import com.meapet.mobile.dataconv.isDataConversionFailure
import com.meapet.mobile.settings.SettingsKeys
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 已选包的摘要行：类别、字节、包内路径（UI 只认这个，不认 zip4j 的条目头）。 */
data class StagedEntryRow(val category: BackupCategory, val bytes: Long, val path: String)

data class BackupUiState(
    /** 导出默认全勾——来这一页的前提就是"我要备份"。 */
    val exportSelection: Set<BackupCategory> = BackupCategory.values().toSet(),
    /** 导入默认全不勾——覆盖在用数据这件事必须逐项点名。 */
    val importSelection: Set<BackupCategory> = emptySet(),
    val busy: Boolean = false,
    val stagedName: String? = null,
    val stagedCreatedAt: String? = null,
    val stagedRows: List<StagedEntryRow> = emptyList(),
    /** 结果回执：成功与失败同一格，失败带原因但不承诺"数据一定找回"。 */
    val notice: String? = null,
    /** 「导出包里有什么」的告知是否已确认过（首次导出前先看到一次，之后不再拦路）。 */
    val backupNoticeAcked: Boolean = SettingsKeys.Defaults.BACKUP_NOTICE_ACKED,
    /** 本机现在有东西的类别（判据与采集层一致），UI 用它给勾选行加提示。 */
    val available: Set<BackupCategory> = emptySet(),
    /**
     * 最近一次导出是否成功（成功置 true、再次导出开始时清回 false）。
     * 给「升级首开备份门」这类外部观察者一个确定信号，避免对 [notice] 文本做匹配。
     */
    val exportSucceeded: Boolean = false,
    /**
     * 转换失败弹窗（人裁「失败用户可见行为应是弹窗」）：非 null 即弹，值是底层原因行。
     * 与 [notice]（行内回执）分流：口令错、没连网这类重试就能好的走行内；
     * 数据转不过来的重试无意义，弹窗说清「原件没动、拿备份包导回来」。
     */
    val conversionFailed: String? = null,
    /**
     * 旧包（llz 1.9.0 / 我方 <1.8.3，无 provider 数据）导入时须先命名供应商：
     * true 即弹命名框；命名后把单份配置保存为一个 provider（人裁 2026-11-29）。
     */
    val needProviderName: Boolean = false,
    /** 命名确认后的 provider id，runImport 成功后据此保存当前选择为 provider。 */
    val stagedProviderId: String? = null,
)

/**
 * 「数据与备份」页 ViewModel。
 *
 * 口令的寿命限于一次调用：UI 传字符串进来，这里就地转 CharArray，不写进任何状态格、
 * 不进日志、不落盘。导出侧由写出层用完清零；导入侧用完即随作用域结束交给 GC。
 */
class BackupViewModel(application: Application) : AndroidViewModel(application) {

    private val container = MeaPetApplication.from(application)
    private val service: BackupService = container.backupService

    /** 用户可见回执统一走 Application 的资源（per-app locale 在 AppLocales 里已接好）。 */
    private fun text(res: Int, vararg args: Any?): String =
        if (args.isEmpty()) getApplication<Application>().getString(res)
        else getApplication<Application>().getString(res, *args)

    private val _state = MutableStateFlow(BackupUiState())
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    /** 解析结果只在内存持有（暂存文件 + 校验后的内容）；导入成功或换文件即清。 */
    private var staged: Pair<File, BackupContents>? = null

    init {
        // 进页清扫：上次崩溃/被杀留下的暂存料
        service.sweepStaleStaging()
        _state.update { it.copy(backupNoticeAcked = container.settingsManager.isBackupNoticeAcked()) }
        refreshAvailability()
    }

    /**
     * 刷新一遍"本机哪些类别有东西"。
     *
     * 设置类永远在（DataStore 总有一个快照），其余三类看文件存不存在，所以磁盘变化只影响
     * 后三类——但这里按四路整体重算，不给"哪路变了"这种事实编造增量逻辑。磁盘动作在
     * IO 线程上跑，不占主线程（`exportSnapshot()` 内部是 runBlocking 读）。
     */
    fun refreshAvailability() {
        viewModelScope.launch {
            // 可用性只是提示：会话库打不开（密钥档等）在这里按"没有"处理，
            // 真正的导出失败由 runExport 的回执交代
            val available = withContext(Dispatchers.IO) {
                runCatching { BackupCollector.availableCategories(currentSources()) }.getOrDefault(emptySet())
            }
            _state.update { it.copy(available = available) }
        }
    }

    /** 采集四路源（导出口径与可用性提示共用这一份，避免两处真值漂移）。 */
    private suspend fun currentSources(): BackupSources {
        val settings = container.settingsManager
        return BackupSources(
            settingsPrefs = settings.exportSnapshot(),
            chatText = container.conversationStore.exportText(),
            memoryText = container.memoryStore.exportText(),
            knowledgeText = container.knowledgeStore.exportText(),
            notesText = container.noteStore.exportText(),
            wallpaperFile = container.wallpaperStore.backupFileFor(settings.getWallpaperPath()),
            // 头像只在图片档时有成品可导；文本档那格是设置值，已随 SETTINGS 走
            avatarFile = container.avatarStore.backupFileFor(
                (com.meapet.mobile.avatar.AvatarSpec.decode(settings.getAvatar())
                    as? com.meapet.mobile.avatar.AvatarSpec.Image)?.path
            ),
            petFormsDir = java.io.File(container.filesDir, com.meapet.mobile.live2d.PetFiles.ROOT_DIR)
                .takeIf { it.isDirectory },
            selectedPetForm = settings.getPetForm().ifBlank { null },
            cacheDir = container.cacheDir,
            // 聊天附件：目录存在且有落盘文件才算这一类有东西（判据与采集层一致）
            attachmentFilesDir = java.io.File(
                container.filesDir, com.meapet.mobile.chat.AttachmentStore.CHAT_ATTACHMENTS_DIR
            ),
        )
    }

    /** UI 侧的前置校验（口令空/两次不一致）也走同一格回执，避免两套提示口径。 */
    fun report(message: String) = _state.update { it.copy(notice = message) }

    /** 记录「导出包里有什么」的告知已看过（只写 true，幂等）。 */
    fun acknowledgeBackupNotice() {
        _state.update { it.copy(backupNoticeAcked = true) }
        viewModelScope.launch { container.settingsManager.setBackupNoticeAcked() }
    }

    fun toggleExport(category: BackupCategory, on: Boolean) =
        _state.update { it.copy(exportSelection = it.exportSelection.with(category, on)) }

    fun toggleImport(category: BackupCategory, on: Boolean) =
        _state.update { it.copy(importSelection = it.importSelection.with(category, on)) }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    /** 转换失败弹窗关闭（UI 只负责收格；数据与暂存原样保留）。 */
    fun dismissConversionFailed() = _state.update { it.copy(conversionFailed = null) }

    /** 选完文件 + 输入口令 → 暂存并校验。不合格就地报错，不进入"可导入"态。 */
    fun inspectPackage(uri: Uri, password: String) {
        if (password.isEmpty()) {
            _state.update { it.copy(notice = text(R.string.backup_enter_password)) }
            return
        }
        if (_state.value.busy) return
        clearStaged(notice = null)
        _state.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val pwd = password.toCharArray()
            // 暂存料要在失败时自己收走：clearStaged 已经把上一次的清了，
            // 这一次 stageForRead 落的新文件只有这里拿得到引用。
            var stagedFile: File? = null
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val file = service.stageForRead(uri)
                    stagedFile = file
                    file to BackupInspector.inspect(file, pwd, ::text)
                }
            }
            outcome.onSuccess { (file, contents) ->
                staged = file to contents
                _state.update {
                    it.copy(
                        busy = false,
                        stagedName = service.displayName(uri) ?: file.name,
                        stagedCreatedAt = contents.createdAt,
                        stagedRows = contents.perCategory
                            .map { (category, pair) ->
                                StagedEntryRow(category, pair.second.uncompressedSize, pair.first)
                            }
                            .sortedBy { row -> row.category.ordinal },
                        importSelection = emptySet(),
                        // 旧包无 provider 数据：导入前须命名供应商（人裁）
                        needProviderName = BackupContentMapper.detect(contents.manifest) !=
                            com.meapet.mobile.backup.BackupContentMapper.Source.NATIVE,
                        stagedProviderId = null,
                        notice = text(R.string.backup_parsed_fmt, contents.perCategory.size),
                    )
                }
            }.onFailure { t ->
                runCatching { stagedFile?.delete() }
                staged = null
                _state.update {
                    it.copy(
                        busy = false,
                        stagedName = null,
                        stagedCreatedAt = null,
                        stagedRows = emptyList(),
                        notice = t.readableMessage(),
                    )
                }
            }
        }
    }

    /**
     * 旧包导入前命名供应商：id 永久不可改，故由用户显式定（小写 [a-z0-9-]、唯一）。
     * 命名后暂存，runImport 成功后把恢复出的单份配置保存为该 provider。
     */
    fun confirmProviderName(id: String) {
        val trimmed = id.trim()
        if (!Regex("[a-z0-9-]+").matches(trimmed)) {
            _state.update { it.copy(notice = text(R.string.backup_provider_name_invalid)) }
            return
        }
        if (container.providerStore.providersSnapshot().any { it.id == trimmed }) {
            _state.update { it.copy(notice = text(R.string.backup_provider_name_exists)) }
            return
        }
        _state.update { it.copy(needProviderName = false, stagedProviderId = trimmed) }
    }

    fun cancelProviderName() = _state.update { it.copy(needProviderName = false, stagedProviderId = null) }

    /** [notice] 缺省是「已清除所选文件」回执；`notice = null` 表示清而不扰（换包重来时用）。 */
    fun clearStaged(notice: String? = text(R.string.backup_staged_cleared)) {
        staged?.let { (file, _) -> runCatching { file.delete() } }
        staged = null
        _state.update {
            it.copy(
                stagedName = null,
                stagedCreatedAt = null,
                stagedRows = emptyList(),
                importSelection = emptySet(),
                notice = notice,
            )
        }
    }

    /** 执行导入（调用方必须先过强制确认弹窗；导哪些类别由勾选集决定）。 */
    fun runImport(password: String) {
        val file = staged?.first ?: run {
            _state.update { it.copy(notice = text(R.string.backup_select_package_first)) }
            return
        }
        val selected = _state.value.importSelection
        if (selected.isEmpty()) {
            _state.update { it.copy(notice = text(R.string.backup_nothing_selected)) }
            return
        }
        _state.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val pwd = password.toCharArray()
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    BackupImporter(container.newBackupApplier(service.stagingDir), ::text)
                        .import(file, pwd, selected)
                }
            }
            result.onSuccess { summary ->
                // 旧包导入：把恢复出的单份配置保存为一个 provider（用户已命名 id）
                _state.value.stagedProviderId?.let { pid ->
                    val sm = container.settingsManager
                    val cur = sm.currentSelection()
                    container.providerStore.addProvider(com.meapet.mobile.settings.ProviderConfig(
                        id = pid,
                        displayName = pid,
                        apiUrl = cur.apiUrl,
                        protocol = cur.protocol.wire,
                        models = listOf(com.meapet.mobile.settings.ProviderModel(id = cur.model)),
                    ))
                    container.providerStore.setKey(pid, cur.apiKey)
                }
                // 暂存料（导入包体 + 换下来的旧图副本）只服务于这一次操作，成功即扫干净
                service.sweepStaleStaging()
                staged = null
                _state.update {
                    it.copy(
                        busy = false,
                        stagedName = null,
                        stagedCreatedAt = null,
                        stagedRows = emptyList(),
                        importSelection = emptySet(),
                        stagedProviderId = null,
                        notice = text(
                            R.string.backup_import_done_fmt,
                            summary.applied.size, summary.bytes, summary.createdAt
                        ),
                    )
                }
                // 回灌改的是磁盘，可导类别集照着重算一遍（refreshAvailability 自带异步）
                refreshAvailability()
            }.onFailure { t ->
                // 失败时保留暂存与解析结果：回滚已经做完，改对口令可以直接重试。
                // 转换失败是例外：重试没有意义（数据本身就是转不过来），单独弹窗说清出路
                if (t.isDataConversionFailure()) {
                    _state.update {
                        it.copy(busy = false, conversionFailed = t.dataConversionCauseMessage(), notice = null)
                    }
                } else {
                    _state.update {
                        it.copy(
                            busy = false,
                            notice = (if (t is BackupImportException) "" else text(R.string.backup_import_failed_prefix)) +
                                t.readableMessage(),
                        )
                    }
                }
            }
        }
    }

    /** 执行导出：目标由 SAF「创建文档」给出，口令由 UI 收集并已二次确认。 */
    fun runExport(target: Uri, password: String) {
        if (_state.value.busy) return
        val selected = _state.value.exportSelection
        if (selected.isEmpty()) {
            _state.update { it.copy(notice = text(R.string.backup_nothing_selected)) }
            return
        }
        _state.update { it.copy(busy = true, notice = null, exportSucceeded = false) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val items = BackupCollector.collect(selected, currentSources())
                    if (items.isEmpty()) error("选中的类别在这台机器上都没有内容")
                    val pwd = password.toCharArray()
                    val bytes = service.openWriteSink(target).use { sink ->
                        BackupExporter.writeBackup(
                            sink = sink,
                            password = pwd,
                            items = items,
                            createdAt = BackupService.utcCompactNow(),
                        )
                    }
                    items.size to bytes
                }
            }
            result.onSuccess { (count, bytes) ->
                _state.update {
                    it.copy(busy = false, notice = text(R.string.backup_export_done_fmt, count, bytes), exportSucceeded = true)
                }
            }.onFailure { t ->
                _state.update { it.copy(busy = false, notice = t.readableMessage()) }
            }
        }
    }

    private fun Throwable.readableMessage(): String = when (this) {
        is ManifestRejectException, is BackupImportException -> message ?: text(R.string.backup_verify_failed)
        // 导出线的密钥档：说清"解不开所以不出包"，不让人以为包写坏了
        is com.meapet.mobile.security.KeyUnavailableException ->
            text(R.string.backup_export_key_unavailable_fmt, message)
        else -> message ?: javaClass.simpleName
    }
}

private fun Set<BackupCategory>.with(category: BackupCategory, on: Boolean): Set<BackupCategory> =
    if (on) this + category else this - category
