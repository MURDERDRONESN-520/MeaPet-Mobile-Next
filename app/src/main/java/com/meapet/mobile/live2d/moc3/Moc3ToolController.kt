/*
 * Copyright (c) 2026 MURDERDRONESN-520
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package com.meapet.mobile.live2d.moc3

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.meapet.mobile.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** 清除模式：与 `moc3tool.py` 向导的 a / b 两个选项同义。 */
enum class Moc3FixMode(val labelRes: Int) {
    /** a) 普通清除：主犯 + 连带。 */
    NORMAL(R.string.moc3_mode_normal),

    /** b) 深度清除：再并上低分候选。 */
    DEEP(R.string.moc3_mode_deep),
}

/** 当前页面的阶段（决定 UI 显示哪一块）。 */
enum class Moc3Stage { IDLE, ANALYZING, REPORT, FIXING, DONE, FAILED }

/**
 * 「扩展 → 模型体检」的全部状态。
 *
 * 一个页面只需要一份；修完回读用的是同一份 [Moc3Analyzer.Report] 结构，
 * 所以 DONE 阶段仍能展示"修后还剩多少"。
 */
internal data class Moc3UiState(
    val stage: Moc3Stage = Moc3Stage.IDLE,
    /** 用户选中的文件显示名。 */
    val fileName: String = "",
    /** 用户选中的文件大小（字节）。 */
    val fileSize: Long = 0L,
    /** 分析报告；分析失败时为 null。 */
    val report: Moc3Analyzer.Report? = null,
    /** 当前选中的清除模式（默认普通，误伤面最小）。 */
    val mode: Moc3FixMode = Moc3FixMode.NORMAL,
    /** 修补结果。 */
    val patch: Moc3Patcher.Result? = null,
    /** 用户可见的提示（成功/失败/警告）。 */
    val message: String? = null,
    /** 失败详情（红色显示）。 */
    val failure: String? = null,
    /** 输出落盘位置（供"打开所在目录"提示）。 */
    val outputPath: String = "",
    /** 源文件备份到下载目录后的路径（如 `Download/MeaPet-moc3/xxx.moc3`）。 */
    val backupPath: String = "",
    /**
     * 清除闸对当前模式目标的判定（[Moc3FixGate]，上限 8 = 脚本 `--max-hide`）。
     * 分析完成或切换模式时刷新；UI 用它决定"开始清除"是否可用。
     */
    val gate: Moc3FixGate.Decision? = null,
)

/**
 * 模型体检/修复的业务入口（UI 只碰这里）。
 *
 * 读写都在 [Dispatchers.IO]：一个 10MB 的 moc3 解析 + 修补实测几十毫秒，
 * 但用户可能选到上百 MB 的包，不能放主线程。
 */
internal class Moc3ToolController(private val context: Context) {
    private companion object {
        const val TAG = "Moc3Tool"
    }

    private val _state = MutableStateFlow(Moc3UiState())
    val state: StateFlow<Moc3UiState> = _state.asStateFlow()

    /** 选中的 content Uri（只在本进程内有效，不落盘）。 */
    private var pickedUri: Uri? = null

    /**
     * 当前模式下的目标数对应的清除闸判定。
     *
     * 旧实现是 `needsConfirm`（>200 个或 >20% 才要二次确认）——它已被人裁 2026-12-13
     * 判作废（转换口径以脚本为准），改由 [Moc3FixGate] 硬拒，上限 8。
     */
    private fun gateOf(report: Moc3Analyzer.Report, mode: Moc3FixMode): Moc3FixGate.Decision =
        Moc3FixGate.decide(
            when (mode) {
                Moc3FixMode.NORMAL -> report.normalTargets.size
                Moc3FixMode.DEEP -> report.deepTargets.size
            }
        )

    /**
     * 选中文件 → 立即解析。
     *
     * UI 侧必须在一个协程里调用（`scope.launch { controller.pick(uri) }`），
     * 因为解析要下到 IO 线程且可能耗时。
     */
    suspend fun pick(uri: Uri) {
        pickedUri = uri
        _state.value = Moc3UiState(
            stage = Moc3Stage.ANALYZING,
            fileName = displayName(uri),
            fileSize = querySize(uri),
            message = context.getString(R.string.moc3_analyzing),
        )
        analyzeNow(uri)
    }

    /** 重扫：清掉修补结果，对同一个文件再跑一次分析（修完复查用）。 */
    suspend fun rescan() {
        val uri = pickedUri ?: return
        _state.update {
            it.copy(stage = Moc3Stage.ANALYZING, patch = null, outputPath = "", failure = null,
                message = context.getString(R.string.moc3_analyzing))
        }
        analyzeNow(uri)
    }

    /** 供 ViewModel 调用：真正解析文件并发布报告。 */
    suspend fun analyzeNow(uri: Uri) {
        _state.update { it.copy(stage = Moc3Stage.ANALYZING, failure = null, message = context.getString(R.string.moc3_analyzing)) }
        val bytes = try {
            readBytes(uri)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            fail(context.getString(R.string.moc3_err_read_fmt, describe(t)))
            return
        }
        try {
            val report = Moc3Analyzer.analyze(bytes)
            Log.i(
                TAG,
                "分析完成：${report.meshCount} 网格，主犯 ${report.primary.size}，" +
                    "连带 ${report.linked.size}，候选 ${report.candidates.size}，已隐藏 ${report.alreadyHidden.size}"
            )
            _state.update {
                it.copy(
                    stage = Moc3Stage.REPORT,
                    report = report,
                    gate = gateOf(report, it.mode),
                    message = if (report.isClean) context.getString(R.string.moc3_clean) else null,
                    failure = null,
                )
            }
        } catch (e: Moc3Format.Error) {
            fail(e.message ?: context.getString(R.string.moc3_err_parse))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(TAG, "分析失败", t)
            fail(context.getString(R.string.moc3_err_parse_fmt, describe(t)))
        }
    }

    fun selectMode(mode: Moc3FixMode) {
        val report = _state.value.report
        _state.update { it.copy(mode = mode, gate = report?.let { r -> gateOf(r, mode) }) }
    }

    /**
     * 执行清除。流程与脚本不同的一点：**先备份、再原地替换源文件**。
     *
     * 1. 把源 `.moc3` 原样备份到 `Download/MeaPet-moc3/<时间戳>_<原名>`；
     * 2. 在临时副本上打补丁 → 回读校验；
     * 3. 校验通过才写回源路径（原子 rename），校验不过就放弃，源文件保持原样。
     *
     * 为什么必须是这个顺序：修补是等长原地改写，一旦写回就覆盖了用户的原始资产；
     * 备份是唯一能拿回原模型的途径，不能放在写回之后。
     */
    suspend fun applyFix() {
        val s = _state.value
        val report = s.report ?: return
        val uri = pickedUri ?: return
        val targets = when (s.mode) {
            Moc3FixMode.NORMAL -> report.normalTargets
            Moc3FixMode.DEEP -> report.deepTargets
        }
        if (targets.isEmpty()) {
            _state.update { it.copy(message = context.getString(R.string.moc3_nothing_to_fix)) }
            return
        }
        // 清除闸：脚本 `--max-hide` 默认 8，超过就跳过不修。App 不得比脚本宽。
        if (Moc3FixGate.decide(targets.size) is Moc3FixGate.Decision.Refused) {
            Log.w(TAG, "清除闸拒绝：目标 ${targets.size} 个 > ${Moc3FixGate.MAX_HIDE}")
            // 理由文案由 UI 的"清除模式"段按 state.gate 显示（此处再放一份会在同一页出现两遍）
            _state.update { it.copy(stage = Moc3Stage.REPORT, gate = Moc3FixGate.Decision.Refused(targets.size)) }
            return
        }
        _state.update { it.copy(stage = Moc3Stage.FIXING, failure = null, message = context.getString(R.string.moc3_backing_up)) }
        val workDir = File(context.filesDir, "moc3tool").apply { mkdirs() }
        var tmp: File? = null
        try {
            val bytes = readBytes(uri)
            val stamp = System.currentTimeMillis()
            val stem = s.fileName.substringBeforeLast('.').ifBlank { "model" }
            val ext = s.fileName.substringAfterLast('.', "moc3")

            // ── 1. 备份到下载目录（先备份，后改写）──
            val backupName = "${stamp}_$stem.$ext"
            val backup = Moc3BackupStore.backup(context, bytes, backupName)
            Log.i(TAG, "备份：${backup.displayPath}")
            _state.update { it.copy(message = context.getString(R.string.moc3_fixing)) }

            // ── 2. 在临时副本上打补丁 ──
            tmp = File(workDir, "${stamp}_work.$ext").apply { writeBytes(bytes) }
            val patched = File(workDir, "${stamp}_patched.$ext")
            val result = Moc3Patcher.hide(tmp, patched, targets.map { it.index })

            if (!result.verified || !result.sameSize) {
                Log.w(TAG, "校验未通过，放弃写回：verified=${result.verified} sameSize=${result.sameSize}")
                _state.update {
                    it.copy(
                        stage = Moc3Stage.DONE,
                        patch = result,
                        backupPath = backup.displayPath,
                        message = context.getString(R.string.moc3_done_backup_only_fmt, backup.displayPath),
                        failure = if (!result.verified) context.getString(R.string.moc3_verify_failed)
                                  else context.getString(R.string.moc3_size_diff),
                    )
                }
                return
            }

            // ── 3. 写回源文件（原子替换）──
            writeBack(uri, patched.readBytes(), patched.name)
            patched.delete()
            Log.i(TAG, "已写回源文件：$uri")

            _state.update {
                it.copy(
                    stage = Moc3Stage.DONE,
                    patch = result,
                    backupPath = backup.displayPath,
                    outputPath = uri.toString(),
                    message = context.getString(
                        R.string.moc3_done_fmt,
                        result.hiddenCount, result.changedSlots, backup.displayPath,
                    ),
                    failure = null,
                )
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(TAG, "清除失败", t)
            fail(context.getString(R.string.moc3_err_fix_fmt, describe(t)))
        } finally {
            tmp?.delete()
        }
    }

    /**
     * 把新字节写回源位置。
     *
     * 两条路，按能否解析出真实文件路径分流：
     * - 是 `file://` 或能映射到绝对路径（有 MANAGE_EXTERNAL_STORAGE 时的内置选择器就给这种）：
     *   直接原子替换该文件；
     * - 纯 SAF `content://`（DocumentProvider 管理，拿不到真实路径）：用 `"rwt"` 模式
     *   重写流，长度不变所以不会残留尾巴。
     */
    private suspend fun writeBack(uri: Uri, bytes: ByteArray, hintName: String) = withContext(Dispatchers.IO) {
        val direct = when (uri.scheme) {
            "file" -> uri.path?.let(::File)
            else -> null
        }
        if (direct != null) {
            val staging = File(direct.parentFile ?: direct, "${direct.name}.tmp-${System.nanoTime()}")
            try {
                staging.writeBytes(bytes)
                if (!staging.renameTo(direct)) {
                    direct.writeBytes(bytes)
                    staging.delete()
                }
            } finally {
                if (staging.exists()) staging.delete()
            }
            return@withContext
        }
        // SAF 流重写：rwt = 读写并清空原内容，配合"等长"特性不会留下旧字节
        context.contentResolver.openOutputStream(uri, "rwt")?.use { it.write(bytes) }
            ?: throw IOException(context.getString(R.string.moc3_err_write_back_fmt, hintName))
    }


    fun reset() {
        pickedUri = null
        _state.value = Moc3UiState()
    }

    private fun fail(reason: String) {
        _state.update { it.copy(stage = Moc3Stage.FAILED, message = null, failure = reason) }
    }

    private suspend fun readBytes(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException(context.getString(R.string.moc3_err_read_fmt, "openInputStream = null"))
    }

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()

    private fun querySize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L } ?: 0L
    }.getOrDefault(0L)

    private fun describe(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
}
