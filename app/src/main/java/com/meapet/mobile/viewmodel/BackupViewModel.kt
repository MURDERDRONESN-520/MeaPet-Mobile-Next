/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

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
import java.util.EnumMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 已选包的摘要行：类别、字节、包内路径（UI 只认这个，不认 zip4j 的条目头）。 */
data class StagedEntryRow(val category: BackupCategory, val bytes: Long, val path: String)

/**
 * 数据管理节的种类（data-category-clear）。词表沿用 BackupCategory，
 * 但 ATTACHMENTS 按 `AttachmentKind` 拆两行（IMAGE / TEXT_DOC——存储层本就分家，
 * 图片落 `<id>.jpg`、文本落正文），比导出侧更细；两侧不强行对称。
 */
enum class ManagedKind { CHAT, ATTACH_IMAGE, ATTACH_FILE, SETTINGS, CREDENTIALS, MEMORY, NOTES, KNOWLEDGE, WALLPAPER, PET_FORM, AVATAR }

/** 一种类的现存量：条数为主，文件类（壁纸/头像）带字节。`isEmpty` 决定清除按钮灰不灰。 */
data class ManagedCount(val count: Int, val bytes: Long = 0L) {
    val isEmpty: Boolean get() = count == 0 && bytes == 0L
}

data class BackupUiState(
    /**
     * 导出默认勾全部，但**凭证/敏感类别默认不勾**（2026-12-07 人裁）：
     * api_key、联网搜索 key、两条取诗隐私确认态都是敏感项，必须用户显式点名才进包。
     * 来这一页的前提是"我要备份"，但那不等于同意把凭证/隐私同意态交出去。
     */
    val exportSelection: Set<BackupCategory> = BackupCategory.values().toSet() - BackupCategory.CREDENTIALS,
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
    /**
     * 数据管理节（按种类清除）的专用回执：与 [notice] 分开，因为数据管理与导出导入
     * 是两张卡片——清除的回执必须长在清除那一节下面，不能串到另一张卡里。
     */
    val clearNotice: String? = null,
    /**
     * 「滚木密码？」彩蛋的显示旗标（import-password-egg，人裁 2026-12-07，同日纠正）：
     * 口令清空后点「导入勾选的 N 类」置 true —— 按钮文本换「滚木密码？」，**5 秒后自动落回**；
     * 「请输入文本」走 Toast（安卓那个不需要权限的提示），**不写 [notice]**。
     * 纯显示旗标：不解包、不进 busy、不动暂存，也**不拦原本的导入流程**——
     * zip4j 的 `Password is null or empty` 报错照旧走原路径进回执。
     */
    val importEgg: Boolean = false,

    /**
     * 内置文件选择器开关（built-in-file-picker，默认关）。
     * 授权态不在这里缓存：`Environment.isExternalStorageManager()` 是运行时读数，
     * 用户在系统设置里开/关不需要重启本页，UI 侧每次现读（`FilePickerAccess`）。
     */
    val builtinFilePickerEnabled: Boolean = SettingsKeys.Defaults.BUILTIN_FILE_PICKER_ENABLED,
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

    /**
     * 数据管理节各行现存量（data-category-clear）。与 [BackupUiState.available] 分开：
     * available 答「这一类可不可导」，这里答「清掉这一类会少多少」——同一份磁盘真值，
     * 两把尺子（附件按 kind 分、聊天连归档片算），不共用一套计数免漂移。
     */
    private val _managedCounts = MutableStateFlow<Map<ManagedKind, ManagedCount>>(emptyMap())
    val managedCounts: StateFlow<Map<ManagedKind, ManagedCount>> = _managedCounts.asStateFlow()

    /** 解析结果只在内存持有（暂存文件 + 校验后的内容）；导入成功或换文件即清。 */
    private var staged: Pair<File, BackupContents>? = null

    /** 「滚木密码？」彩蛋的 5s 落回计时；连点时旧计时先 cancel，免旧任务提前收掉新彩蛋。 */
    private var importEggJob: Job? = null

    init {
        // 进页清扫：上次崩溃/被杀留下的暂存料
        service.sweepStaleStaging()
        _state.update {
            it.copy(
                backupNoticeAcked = container.settingsManager.isBackupNoticeAcked(),
                builtinFilePickerEnabled = container.settingsManager.isBuiltinFilePickerEnabled(),
            )
        }
        refreshAvailability()
    }

    /**
     * 开/关内置文件选择器（built-in-file-picker）。
     * 开时只写偏好，**不申请权限**——这条权限只能由用户在系统设置页手动开（运行时对话框给不了）；
     * 引导跳转归 UI 侧（那里有 context）。VM 只记用户的选择。
     */
    fun setBuiltinFilePickerEnabled(enabled: Boolean) {
        _state.update { it.copy(builtinFilePickerEnabled = enabled) }
        viewModelScope.launch { container.settingsManager.setBuiltinFilePickerEnabled(enabled) }
    }

    /**
     * 这个入口这次该弹内置文件选择器还是走 SAF（built-in-file-picker）。点击处现读现判，
     * 授权态不进快照（同 `builtinFilePickerEnabled` 注释那条口径）。
     */
    fun useBuiltinFilePicker(): Boolean =
        com.meapet.mobile.storage.FilePickerGate.useBuiltin(
            container.settingsManager.isBuiltinFilePickerEnabled()
        )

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
        refreshManagedCounts()
    }

    /**
     * 刷新一遍「每一类现在有多少」。判据尽量复用导出侧同一份磁盘事实（`currentSources()`），
     * 只有导出侧一把抓的附件在这里按 kind 拆开、聊天连归档片一起数（导出包不含归档段）。
     * 会话库打不开按 0 处置——和可用性同一口径，真清不掉由 [clearCategory] 的回执交代。
     */
    fun refreshManagedCounts() {
        viewModelScope.launch {
            val counts = withContext(Dispatchers.IO) {
                runCatching { computeManagedCounts() }.getOrDefault(emptyMap())
            }
            _managedCounts.update { counts }
        }
    }

    private suspend fun computeManagedCounts(): Map<ManagedKind, ManagedCount> {
        val settings = container.settingsManager
        val out = EnumMap<ManagedKind, ManagedCount>(ManagedKind::class.java)
        out[ManagedKind.CHAT] = ManagedCount(container.chatService.chatDataCount())
        out[ManagedKind.ATTACH_IMAGE] =
            ManagedCount(container.chatService.attachmentRefCount(com.meapet.mobile.chat.AttachmentKind.IMAGE))
        out[ManagedKind.ATTACH_FILE] =
            ManagedCount(container.chatService.attachmentRefCount(com.meapet.mobile.chat.AttachmentKind.TEXT_DOC))
        // SETTINGS：DataStore 总有快照，这一行永不为空（清它就是恢复出厂）
        out[ManagedKind.SETTINGS] = ManagedCount(settings.exportSnapshot().asMap().size)
        // 凭证 = 白名单三键 + provider 派生键（provider_key_*）。数的是「这一类里存在的格」，
        // 与 clearCredentials() 的删除口径逐字一致（它删的就是这些）。
        out[ManagedKind.CREDENTIALS] = ManagedCount(
            settings.exportSnapshot().asMap().count { (k, v) ->
                v is String && (
                    k.name in com.meapet.mobile.settings.BackupExportKeys.CREDENTIALS ||
                        k.name.startsWith(com.meapet.mobile.settings.ProviderStore.KEY_PREFIX)
                )
            }
        )
        out[ManagedKind.MEMORY] = ManagedCount(container.memoryStore.getStats().totalCount)
        out[ManagedKind.NOTES] = ManagedCount(container.noteStore.all().size)
        out[ManagedKind.KNOWLEDGE] = ManagedCount(container.knowledgeStore.all().size)
        out[ManagedKind.WALLPAPER] = run {
            val f = container.wallpaperStore.backupFileFor(settings.getWallpaperPath())
            ManagedCount(if (f != null) 1 else 0, f?.length() ?: 0L)
        }
        out[ManagedKind.AVATAR] = run {
            val f = container.avatarStore.backupFileFor(
                (com.meapet.mobile.avatar.AvatarSpec.decode(settings.getAvatar())
                    as? com.meapet.mobile.avatar.AvatarSpec.Image)?.path
            )
            ManagedCount(if (f != null) 1 else 0, f?.length() ?: 0L)
        }
        out[ManagedKind.PET_FORM] = run {
            val forms = petFormStore().installed()
            ManagedCount(forms.size, forms.sumOf { it.bytes })
        }
        return out
    }

    /**
     * 清除一个种类（data-category-clear）。**调用方（UI）必须先过确认闸**——
     * 这里不再设第二道闸，但也不信 UI：空种类直接拒绝（按钮本就灰置，走到这里说明状态已旧）。
     *
     * 路由与语义逐类钉死（种类隔离是反证项）：
     * - CHAT：走 [ChatService.clearAllChatData]——它先 drain inbox 给在途排队终态、
     *   再清活动段+归档片+会话诊断日志（事件 payload 存着消息正文副本，人裁一并归零）、
     *   最后**按引用级联删附件文件**。直连 conversationManager 会漏在途 turn 收尾并留孤儿字节。
     * - ATTACH_IMAGE / ATTACH_FILE：按引用列的 kind 删落盘文件，**消息行保留**，
     *   气泡与组装回落文件名占位 / `[附件缺失: 名]`（attachment-input 既有降级）。
     * - PET_FORM：删全部已导入形象 + 选中键归默认 + 重载旗 + bump 列表订阅，
     *   缺一环立绘就挂在一个已不存在的目录上。
     * - SETTINGS：`clearAll()` 全清（等同恢复出厂，UI 文案已点名）+ 重载客户端。
     * - KNOWLEDGE：清完派生向量一并归零（索引含内存缓存，只删表会让旧向量继续冒充现值）。
     */
    fun clearCategory(kind: ManagedKind) {
        if (_state.value.busy) return
        if (_managedCounts.value[kind]?.isEmpty == true) return
        _state.update { it.copy(busy = true, clearNotice = null) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    // 清聊天前先等在途 turn 真正收尾（ChatViewModel.clearConversation 同口径）：
                    // 否则旧轮的落库晚于清空，把刚清掉的内容又写回历史。只对 CHAT 有必要——
                    // 其余种类不在聊天写路上，清它们不碰 turn。
                    if (kind == ManagedKind.CHAT) container.chatService.cancelActiveTurnAndJoin()
                    runClear(kind)
                }
            }
            result.onSuccess { removed ->
                _state.update {
                    it.copy(
                        busy = false,
                        clearNotice = text(R.string.settings_data_cleared_fmt, text(kind.labelRes()), removed),
                    )
                }
                refreshAvailability()
                refreshManagedCounts()
            }.onFailure { t ->
                _state.update { it.copy(busy = false, clearNotice = t.readableMessage()) }
                refreshManagedCounts()
            }
        }
    }

    private suspend fun runClear(kind: ManagedKind): Int = when (kind) {
        ManagedKind.CHAT -> container.chatService.clearAllChatData()
        ManagedKind.ATTACH_IMAGE ->
            container.chatService.clearAttachmentsByKind(com.meapet.mobile.chat.AttachmentKind.IMAGE)
        ManagedKind.ATTACH_FILE ->
            container.chatService.clearAttachmentsByKind(com.meapet.mobile.chat.AttachmentKind.TEXT_DOC)
        ManagedKind.SETTINGS -> {
            val n = container.settingsManager.exportSnapshot().asMap().size
            container.settingsManager.clearAll()
            container.reloadClient()
            n
        }
        ManagedKind.CREDENTIALS -> container.settingsManager.clearCredentials()
        ManagedKind.MEMORY -> {
            val n = container.memoryStore.getStats().totalCount
            container.memoryStore.clear()
            n
        }
        ManagedKind.NOTES -> container.noteStore.clearAll()
        ManagedKind.KNOWLEDGE -> {
            val n = container.knowledgeStore.clearAll()
            // 派生向量随正身归零：RoomEventVectorIndex 的内存缓存必须一并清
            container.eventVectorIndex.clearAll()
            n
        }
        ManagedKind.WALLPAPER -> {
            container.wallpaperStore.clearAll()
            container.settingsManager.setWallpaperPath("")
            1
        }
        ManagedKind.AVATAR -> {
            container.avatarStore.clearAll()
            container.settingsManager.setAvatar("")
            1
        }
        ManagedKind.PET_FORM -> {
            val forms = petFormStore().installed()
            val n = petFormStore().clearAll()
            if (container.settingsManager.getPetForm().isNotBlank()) {
                container.settingsManager.setPetForm(com.meapet.mobile.settings.SettingsKeys.Defaults.PET_FORM)
            }
            com.meapet.mobile.live2d.PetFormLoadFailure.clear()
            com.meapet.mobile.live2d.PetFormApplier.apply(getApplication(), "")
            com.meapet.mobile.live2d.PetFormsRevision.bump()
            forms.size.coerceAtLeast(n)
        }
    }

    private fun petFormStore() = com.meapet.mobile.live2d.PetFormStore(getApplication())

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
            // 曲库（music-player，人裁 2026-12-23 乙档 1）：导入的曲目本体随备份走
            musicFilesDir = java.io.File(
                container.filesDir, com.meapet.mobile.music.MusicLibrary.DIRECTORY_NAME
            ),
            // 本地状态（2026-12-07 严格口径）：搜索历史与知识库清除锚点都随包走
            searchHistoryText = com.meapet.mobile.settings.DiarySearchHistoryStore(getApplication()).exportRaw(),
            knowledgeClearedDate = container.knowledgeStore.clearedOn()?.toString(),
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

    fun dismissClearNotice() = _state.update { it.copy(clearNotice = null) }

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

    /**
     * 点亮「滚木密码？」彩蛋（import-password-egg，人裁 2026-12-07，同日纠正）。
     *
     * 载体口径（同日纠正）：「请输入文本」这条提示是 **Toast**（安卓那个不需要权限的提示），
     * 由 UI 侧就地弹——本方法**不写 [BackupUiState.notice]**；原本的导入流程照走，
     * zip4j 的 `Password is null or empty` 报错仍进回执，彩蛋不拦路、不吞报错。
     * 旗标 5 秒后自动落回常规文案（人裁「加 5s 后变回去的逻辑」）；连点重置计时。
     */
    fun pingImportEgg() {
        _state.update { it.copy(importEgg = true) }
        importEggJob?.cancel()
        importEggJob = viewModelScope.launch {
            delay(IMPORT_EGG_VISIBLE_MS)
            _state.update { it.copy(importEgg = false) }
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

/** 「滚木密码？」彩蛋的可见时长（人裁 2026-12-07「加 5s 后变回去的逻辑」）。 */
internal const val IMPORT_EGG_VISIBLE_MS = 5_000L

/** 数据管理行的种类名（VM 回执与页内行共用这一份词表，两处不各写一遍）。 */
internal fun ManagedKind.labelRes(): Int = when (this) {
    ManagedKind.CHAT -> R.string.settings_data_mgmt_chat
    ManagedKind.ATTACH_IMAGE -> R.string.settings_data_mgmt_attach_image
    ManagedKind.ATTACH_FILE -> R.string.settings_data_mgmt_attach_file
    ManagedKind.SETTINGS -> R.string.settings_data_mgmt_settings
    ManagedKind.CREDENTIALS -> R.string.settings_data_mgmt_credentials
    ManagedKind.MEMORY -> R.string.settings_data_mgmt_memory
    ManagedKind.NOTES -> R.string.settings_data_mgmt_notes
    ManagedKind.KNOWLEDGE -> R.string.settings_data_mgmt_knowledge
    ManagedKind.WALLPAPER -> R.string.settings_data_mgmt_wallpaper
    ManagedKind.PET_FORM -> R.string.settings_data_mgmt_pet_form
    ManagedKind.AVATAR -> R.string.settings_data_mgmt_avatar
}
