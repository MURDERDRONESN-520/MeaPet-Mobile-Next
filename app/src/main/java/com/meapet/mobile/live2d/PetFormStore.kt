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

package com.meapet.mobile.live2d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.meapet.mobile.R
import com.meapet.mobile.live2d.moc3.Moc3Analyzer
import com.meapet.mobile.live2d.moc3.Moc3FixGate
import com.meapet.mobile.live2d.moc3.Moc3Format
import com.meapet.mobile.live2d.moc3.Moc3Patcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 用户导入形象的落地、清点与删除（立绘线）。
 *
 * 目录约定（与 [PetFiles] 一致）：`filesDir/pet/<id>/` 放 Live2D 模型包本体，
 * `filesDir/pet/<id>/meta.json` 记显示名与导入参数。
 *
 * **纹理降采样是硬约束，不是优化**：云吞/玳瑁那类 11–13 张 4096² 的包，
 * 解码后要 700–830MB 显存（实测 5×2048² 就已经让系统开始杀进程）。
 * 导入时按「单边上限 与 单模型纹理预算 取更小者」等比缩，缩放发生在解压后原地，
 * 不额外留一份原图；用户可在设置里把上限继续调低，但不能高于默认值。
 */
class PetFormStore(private val context: Context) {

    /** 档位常量与推档算式（默认保守、双向可改，唯一能越过默认上限的是原画质哨兵）。 */
    companion object {
        private const val TAG = "PetFormStore"

        const val DEFAULT_MAX_EDGE = 2048

        /** 原画质：不按档位降采样，只受设备单张纹理硬上限约束。 */
        const val ORIGINAL_EDGE = 0

        /**
         * 条目名解码字符集。
         *
         * **不是笔误，是 GBK。** `ZipInputStream` 的规则是：条目的 general-purpose bit 11（EFS）置位时
         * 一律按 UTF-8 解，未置位时用这里给的字符集。中文打包的模型 zip 常常是 **GBK 名 + EFS 未置位**
         * （实测狐坂那个包：`flag=0x0000`，raw 名字节 `d0c2b0e6c8f4d4e5c4a3d0cd` 只有 GBK 能解成「新版若藻模型」）。
         * 按默认 UTF-8 解会得到一串替换字符，于是**磁盘上的文件名是乱码的**，
         * 而 model3.json 内部的 `"Moc": "若藻.moc3"` 是真 UTF-8 文本——两边对不上，
         * 症状就是"缺少 moc3：若藻.moc3"：文件明明在包里，只是落地时名字被解坏了。
         *
         * 换成 GBK 之后：EFS 置位的包照旧走 UTF-8（不受影响），未置位的中文包终于能对上。
         */
        private val ENTRY_NAME_CHARSET: java.nio.charset.Charset =
            runCatching { java.nio.charset.Charset.forName("GBK") }.getOrDefault(Charsets.UTF_8)

        /** 唯一的 zip 打开口：条目名解码规则只允许这一处定义。 */
        fun openZipStream(input: java.io.InputStream): java.util.zip.ZipInputStream =
            java.util.zip.ZipInputStream(input, ENTRY_NAME_CHARSET)

        /** 目录内元信息文件名。 */
        const val META = "meta.json"

        /** 导入时统一改名后的 model3 文件名（加载端只认这个，见 PetRenderBackend）。 */
        const val MODEL_JSON = "mea.model3.json"

        /** PNG 立绘在目录内的文件名。 */
        const val IMAGE = "image.png"
        const val MIN_MAX_EDGE = 512

        /** 问不到设备上限时用的保守天花板（不把猜测写成"通用上限"当默认值）。 */
        private const val FALLBACK_GL_MAX_EDGE = 2048

        /** 单个模型解码后纹理总量预算（含 mipmap 约 1/3 开销）。 */
        private const val TEXTURE_BUDGET_BYTES = 120L * 1024 * 1024

        /** 单个模型解压后的硬上限：防 zip 炸弹/畸形包写满存储（1 GiB，正常模型包远小于此）。 */
        private const val MAX_UNCOMPRESSED_BYTES = 1L * 1024 * 1024 * 1024

        /** 每像素 RGBA 4 字节 + mipmap 约 1/3。 */
        private const val BYTES_PER_PIXEL_WITH_MIP = 5.32

        /**
         * 把用户选的档位夹进合法值。原画质是**唯一**能越过 [DEFAULT_MAX_EDGE] 的取值——
         * 它推翻的是"不许调高"那条旧裁（2026-11-02 改判：设计要随实际变化，推翻裁决正常）。
         */
        fun clampMaxEdge(requested: Int): Int =
            if (requested == ORIGINAL_EDGE) ORIGINAL_EDGE
            else requested.coerceIn(MIN_MAX_EDGE, DEFAULT_MAX_EDGE)

        /**
         * 推一个"实际使用的单边"。
         * - **原画质**：不受预算约束，只被设备单张纹理上限夹——超过硬上限是直接上传失败，
         *   那属于格式合法性，不是画质取舍。
         * - 其余档位：取档位与预算允许值的较小者，下限 [MIN_MAX_EDGE]，最后再被设备上限夹一次；
         *   [pow2Floor] 为真时还要**向下取 2 的幂**。
         *
         * 为什么地板只在 Live2D 那一路施加——它防的是采样器配置，不是尺寸本身：
         * - Live2D（[pow2Floor]=true）：`MainActivity` 要 ES2 上下文，`Live2dTextureManager`
         *   用 `GL_LINEAR_MIPMAP_LINEAR` 且从未设过 WRAP ⇒ 默认 `GL_REPEAT`。
         *   ES2 规范下 NPOT 配这套是 **incomplete 纹理**，采样结果未定义（常见表现为整块黑）。
         * - 立绘（[pow2Floor]=false）：`PortraitRenderer` 用 `GL_LINEAR` + `GL_CLAMP_TO_EDGE`，
         *   **正是规范允许 NPOT 的那组配置**，取幂对它是纯损失。
         *   设备上的现成对照：那张 1200×1800 的测试立绘一直是 NPOT，跑得好好的——那不是驱动宽容，是合规。
         *
         * 仍然如实记着：这里**只夹最长边**、短边按比例算，所以 Live2D 的非正方图集缩完仍可能是 NPOT，
         * 这道地板防不住那一格（要防得住得改采样器或升 ES3）。工作项 `pet-texture-npot-floor`。
         */
        fun effectiveEdge(maxEdge: Int, textureCount: Int, glMaxEdge: Int, pow2Floor: Boolean): Int {
            val glCap = if (glMaxEdge > 0) glMaxEdge else FALLBACK_GL_MAX_EDGE
            if (maxEdge == ORIGINAL_EDGE) return glCap
            val count = textureCount.coerceAtLeast(1)
            val perTexture = TEXTURE_BUDGET_BYTES / count
            val byBudget = sqrt(perTexture / BYTES_PER_PIXEL_WITH_MIP).toInt()
            val capped = min(clampMaxEdge(maxEdge), byBudget).coerceAtLeast(MIN_MAX_EDGE)
            if (!pow2Floor) return min(capped, glCap)
            var pow = MIN_MAX_EDGE
            while (pow * 2 <= capped) pow *= 2
            return min(pow, glCap)
        }

        /**
         * 显存占用的**唯一**算式：像素数 × 每像素字节。
         * 这是算术不是设备自述，可以拿去给用户看。
         */
        fun estimatedVramForPixels(pixels: Long): Long =
            (pixels * BYTES_PER_PIXEL_WITH_MIP).toLong()

        /**
         * 一个 zip 里**一套自包含模型**的切分结果。
         *
         * 纯数据 + 纯函数，JVM 单测能直接跑：这一步不需要 org.json，也不需要文件系统，
         * 而它恰恰是今天出错的地方（"恰好一个"这条约定把双版本包整个拒掉）。
         */
        data class ModelInZip(
            /** 包内相对前缀（含尾斜杠）；"" = 就在包根。 */
            val prefix: String,
            /** 去掉前缀后的 model3 文件名（落地后统一改名成 mea.model3.json）。 */
            val modelFileName: String,
            /** 命名线索：model3 的父目录名；在包根时为空串。 */
            val dirHint: String,
            /** 子树里嵌着的**别人**的前缀，拷贝时要整支排除，否则父模型把子模型吞进来。 */
            val excludedPrefixes: List<String>,
        )

        /**
         * 从条目清单切出"每套模型一个子树"。
         *
         * 判据只有一条：一个 `*.model3.json` = 一套模型。
         * 子树 = 它所在目录往下，**但**要剔掉里面嵌着的其他模型的目录。
         * 排序按路径，保证同一份包每次导入产出的顺序一致。
         */
        fun modelsInZip(entries: List<String>): List<ModelInZip> {
            val models = entries.filter { it.endsWith(".model3.json", ignoreCase = true) }.sorted()
            val bases = models.map { it.substringBeforeLast('/', "") }
            return models.mapIndexed { i, rel ->
                val base = bases[i]
                val excluded = bases.filter { it != base && it.startsWith("$base/") }.map { "$it/" }
                ModelInZip(
                    prefix = if (base.isEmpty()) "" else "$base/",
                    modelFileName = rel.substringAfterLast('/'),
                    // 兜底值必须是 base 本身而不是空串：单层目录（"A"）里没有斜杠，
                    // substringAfterLast 拿不到分隔符时会返回 missingDelimiterValue，
                    // 传空串就让 A 那套掉回文件名、显示成小写 "a"（2026-11-05 探针包实测到）。
                    dirHint = base.substringAfterLast('/', base),
                    excludedPrefixes = excluded,
                )
            }
        }

        /** 正方纹理图集的便捷写法（Live2D 那边按张数 × 边²）。 */
        fun estimatedVramBytes(textureCount: Int, edge: Int): Long =
            estimatedVramForPixels(textureCount.coerceAtLeast(1).toLong() * edge * edge)
    }

    /**
     * 一套已导入的形象。
     *
     * 这里**不再有缩放**：用户 2026-11-04 裁「缩放是全局的，没有内置一说」，
     * 它和偏移一样是设置里的一个全局值（`PET_SCALE`）。
     * 先前那版"每套自己存 meta.json"的代价：内置没有目录也就没有 meta，缩放无处落、
     * 按 ❎ 静默不保存；而用户本来就没把"该多大"当成按形象存的量。
     * 分区交点同理早已收回矩形中心，不是存储项（裁 A）。
     */
    data class Installed(
        val id: String,
        val displayName: String,
        val bytes: Long,
        val type: String,
        /**
         * 这套是不是"去水印派生"出来的、从哪套派生的（人裁 2026-12-13）。
         * 派生形象本身就是"修过的文件"，源形象就是"原值"，所以这里只记父子关系，
         * 不记被改动槽位的原值（那条路线已被同一条裁撤销）。
         */
        val derivedFrom: String? = null,
    )

    /** 一次"另存成去水印形象"的结果。 */
    data class WashedReport(
        val id: String,
        val displayName: String,
        val sourceId: String,
        val hiddenMeshes: Int,
        val changedSlots: Int,
        val bytes: Long,
        /**
         * true = 幂等复用：该源此前已有派生，本次没有新建，直接返回那一份（人裁 2026-12-13 禁止同母多派生）。
         * 复用时 [hiddenMeshes]/[changedSlots] 无新补丁可报，UI 走"已存在、已切到"文案而非"隐藏 N 个网格"。
         */
        val reused: Boolean = false,
    )

    data class ImportReport(
        val id: String,
        val displayName: String,
        val textureEdge: Int,
        val textureCount: Int,
        val estimatedVramBytes: Long,
    )

    /** 删源结果的三种形态（人裁 2026-12-13：删源先把派生补完为完全体，再真删）。 */
    sealed class DeleteOutcome {
        /** 源已删。[completedDerivedId] = 被补完为独立形象的派生 id（没有派生则 null）。 */
        data class Deleted(val completedDerivedId: String?) : DeleteOutcome()

        /** 补完失败：源保留、派生不动，[detail] 只进日志/括注，不给用户看。 */
        data class CompletionFailed(val detail: String) : DeleteOutcome()

        /** 源目录不在 pet 根内或已不存在。 */
        object NotFound : DeleteOutcome()
    }

    fun root(): File = PetFiles.root(context)

    /**
     * `meta.json` 的唯一写法。
     *
     * `edge` 记的是**实际生效的天花板**，不是文件真实尺寸——所以单看它分不出
     * "2048 档没动" 和 "原画质被设备夹到 16383"。后者另记一笔 `original: true`，
     * 将来要按原档重导时读那个字段，别去猜 edge。
     */
    private fun metaJson(
        name: String,
        type: String,
        edge: Int,
        original: Boolean,
        derivedFrom: String? = null,
    ): String {
        val o = JSONObject()
            .put("name", name)
            .put("type", type)
            .put("edge", edge)
        if (original) o.put("original", true)
        if (derivedFrom != null) o.put("derivedFrom", derivedFrom)
        return o.put("importedAt", System.currentTimeMillis()).toString()
    }

    fun dirOf(id: String): File = File(root(), id)

    /**
     * 「去水印」派生的结果分支（人裁 2026-12-13：底层采纳脚本的另存、表层是新形象）。
     *
     * 用分支类型而不是"失败字符串"，是因为 UI 对这三种情况说的话完全不同：
     * 拒绝要解释为什么不敢修，无目标要说"这套本来就干净"。
     */
    sealed class WashOutcome {
        /** 已另存出一套去水印形象。 */
        data class Done(val report: WashedReport) : WashOutcome()

        /** 判定目标超过清除闸（[com.meapet.mobile.live2d.moc3.Moc3FixGate.MAX_HIDE]），未另存。 */
        data class Refused(val targets: Int) : WashOutcome()

        /** 这套判不出可疑网格，没有可另存的东西。 */
        object NothingToWash : WashOutcome()

        /**
         * 没能另存。[failure] 是给用户挑文案用的类别，[detail] 是给日志/括注用的技术诊断串
         * （不是本地化文案）——本类不读 strings.xml，用户的话由调用侧（SettingsViewModel）组装。
         *
         * 为什么不在这里 getString：实测（2026-12-13）开了 `isIncludeAndroidResources` 让
         * Robolectric 改读真 manifest，`MeaPetApplication.onCreate` 就在单测里真跑起来，
         * 连带把 3 条 Knowledge*MigrationTest 与 PetFormApplierTimingTest 变红。
         * 存储层只报事实、不组文案，JVM 单测才能钉住它而不必付那笔全局代价。
         */
        data class Failed(val failure: WashFailure, val detail: String? = null) : WashOutcome()
    }

    /** [WashOutcome.Failed] 的类别。每一个都对应一句给用户的话，映射在 SettingsViewModel。 */
    enum class WashFailure {
        /** 目录不在 pet 根内或已不存在（可能被删过）。 */
        SOURCE_MISSING,

        /** PNG 形象没有 moc3，谈不上注入网格。 */
        NOT_LIVE2D,

        /** 目录里没有 [MODEL_JSON]，定位不到 moc3（半成品的处置不归这一格）。 */
        MODEL_JSON_MISSING,

        /** model3.json 指的 moc3 不在目录里。detail = 那个相对路径。 */
        MOC_MISSING,

        /** moc3 解析失败（文件损坏或不是 moc3）。detail = 解析器给的原因。 */
        PARSE,

        /** 补丁回读校验未通过，因此不落盘。 */
        VERIFY,

        /** 临时目录建不出来。 */
        MKDIR,

        /** 临时目录改名成正式形象失败（目标已存在？）。 */
        LANDING,

        /** 其余 IO 错误。detail = 异常消息。 */
        INTERNAL,
    }

    /**
     * 落地过程中某一步的失败——类别在**抛出点**就定好。
     *
     * 不这么写的话 catch 只能按异常类型猜，而 `mkdirs()` 返回 false、`renameTo()` 返回 false、
     * 校验不过这三处抛的都是普通 [IOException]，猜不出来，三个类别会变成不可达的装饰。
     */
    private class WashStepException(val failure: WashFailure, message: String) : IOException(message)

    /** 已导入（清点 meta.json；缺 meta 的目录一律不认，避免半成品被切过去）。 */
    fun installed(): List<Installed> = runCatching {
        root().listFiles { f -> f.isDirectory && File(f, META).isFile }
            ?.map { dir ->
                val meta = runCatching { JSONObject(File(dir, META).readText()) }.getOrNull()
                Installed(
                    id = dir.name,
                    displayName = meta?.optString("name").orEmpty().ifBlank { dir.name },
                    bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                    type = meta?.optString("type").orEmpty().ifBlank { "live2d" },
                    derivedFrom = meta?.optString("derivedFrom").orEmpty().ifBlank { null },
                )
            }
            ?.sortedByDescending { it.id }
            ?: emptyList()
    }.getOrElse { emptyList() }

    /** 目录必须真的落在 pet 根里面——id 来自界面，但写路径不赌它干净。 */
    private fun insideRoot(dir: File): Boolean = try {
        dir.canonicalPath.startsWith(root().canonicalPath + File.separator)
    } catch (_: java.io.IOException) {
        false
    }

    fun delete(id: String): Boolean {
        val dir = dirOf(id)
        if (!insideRoot(dir)) return false
        return dir.deleteRecursively()
    }

    /**
     * 删源形象（人裁 2026-12-13）：派生靠 `../源id/` 引用源的贴图，直接删会让派生悬空。
     * 所以先把每个 `derivedFrom == sourceId` 的派生**补完为完全体**（复制被引用文件进派生、
     * 引用改回本地名、清 derivedFrom），全部成功后才真删源。不做"删 A 实际替换成 B"的偷换。
     *
     * 补完失败时源保留、派生不动（[DeleteOutcome.CompletionFailed]）；取消是一等公民，原样抛。
     * 批量清（[clearAll]）不走这里——它没有"保留派生"意图，裸删即可。
     */
    suspend fun deleteSourceWithDerivative(sourceId: String): DeleteOutcome = withContext(Dispatchers.IO) {
        val src = dirOf(sourceId)
        if (!insideRoot(src) || !src.isDirectory) return@withContext DeleteOutcome.NotFound

        val children = installed().filter { it.derivedFrom == sourceId }
        val completedIds = mutableListOf<String>()
        for (child in children) {
            when (val r = completeDerivative(sourceId, child.id)) {
                is CompletionResult.Ok -> completedIds.add(r.id)
                is CompletionResult.Fail -> return@withContext DeleteOutcome.CompletionFailed(r.detail)
            }
        }
        src.deleteRecursively()
        DeleteOutcome.Deleted(completedIds.firstOrNull())
    }

    private sealed class CompletionResult {
        data class Ok(val id: String) : CompletionResult()
        data class Fail(val detail: String) : CompletionResult()
    }

    /**
     * 把一套派生补完为完整独立形象：先把源的全套文件 + 派生的补丁 moc3 落进临时目录，
     * 再原子换入。绝不原地 copyTree(src, childDir) —— 那会让源的 moc3 覆盖掉补丁版。
     */
    private suspend fun completeDerivative(sourceId: String, childId: String): CompletionResult {
        val src = dirOf(sourceId)
        val childDir = dirOf(childId)
        val stamp = System.currentTimeMillis()
        val tmp = File(root(), ".tmp-$stamp-complete-$childId")
        val backup = File(root(), ".bak-$stamp-complete-$childId")
        // 所有失败出口统一清 tmp（含 early return），不留半截目录。成功路径 tmp 已 rename 走、不调。
        fun fail(detail: String): CompletionResult {
            runCatching { tmp.deleteRecursively() }
            return CompletionResult.Fail(detail)
        }
        try {
            if (tmp.exists()) tmp.deleteRecursively()
            if (!tmp.mkdirs()) return fail("mkdir 失败：${tmp.path}")

            val modelFile = File(src, MODEL_JSON)
            if (!modelFile.isFile) return fail("源缺 $MODEL_JSON")
            val mocRel = runCatching {
                JSONObject(modelFile.readText()).getJSONObject("FileReferences").getString("Moc")
            }.getOrNull().orEmpty()
            if (mocRel.isBlank()) return fail("源 model3.json 缺 Moc")

            // 源的全套文件（含源 model3.json 的本地相对引用）复制进 tmp，排除 meta 与源 moc3。
            // 派生补丁 moc3 随后单独写入 —— 补丁版胜出，绝不被源版覆盖。
            copyTree(src, tmp, excludes = setOf(META, mocRel))
            val patchedMoc = File(childDir, mocRel)
            if (!patchedMoc.isFile) return fail("派生缺补丁 moc3：$mocRel")
            val dstMoc = File(tmp, mocRel)
            dstMoc.parentFile?.mkdirs()
            patchedMoc.inputStream().use { input -> dstMoc.outputStream().use { input.copyTo(it) } }

            // meta 删 derivedFrom（完全体 = 普通独立形象；源已删，不留悬空指针）。
            val meta = runCatching { JSONObject(File(childDir, META).readText()) }
                .getOrElse { return fail("派生 meta 解析失败") }
            meta.remove("derivedFrom")
            File(tmp, META).writeText(meta.toString())

            // 校验：model3.json 的所有相对引用都在 tmp 内可读；补丁 moc3 与源 moc3 不同字节。
            val bad = referencedFiles(File(tmp, MODEL_JSON).readText()).firstOrNull { !File(tmp, it).isFile }
            if (bad != null) return fail("补完后引用文件缺失：$bad")
            if (srcMocBytes(src, mocRel).contentEquals(dstMoc.readBytes())) {
                return fail("补完写入的是源 moc3 而非补丁版")
            }

            // 原子换入：child → backup，tmp → child；第二步失败则回滚 backup → child。
            if (backup.exists()) backup.deleteRecursively()
            if (!childDir.renameTo(backup)) return fail("备份派生目录失败")
            if (!tmp.renameTo(childDir)) {
                // 双 rename 皆败时 child 会滞留在 .bak-*（数据仍在，只是目录名变了）。
                // 回滚必须查返回值：若回滚也失败，明确报错（源不删、派生留 backup），不让调用方误以为已恢复。
                val rolledBack = backup.renameTo(childDir)
                return if (rolledBack) fail("补完目录换入失败（已回滚）")
                       else fail("补完目录换入失败且回滚失败：派生留在 ${backup.name}")
            }
            backup.deleteRecursively()
            return CompletionResult.Ok(childId)
        } catch (t: CancellationException) {
            runCatching { tmp.deleteRecursively() }
            throw t
        } catch (t: Throwable) {
            Log.e(TAG, "补完派生失败：$childId", t)
            return fail(describe(t))
        }
    }

    private fun srcMocBytes(src: File, mocRel: String): ByteArray = File(src, mocRel).readBytes()

    /**
     * 补完校验只列**运行时实读**的相对引用（见 `PetRenderBackend.parseAndLoad`）：
     * Moc / Textures / Physics / Motions.<组>[].File。
     * 不列 DisplayInfo(cdi3)/Pose/Expressions(exp3)——运行时不读它们，源里即使有缺失引用也不影响加载，
     * 收进校验只会让"含可选悬空引用的源"永远删不掉（审查 2026-12-13 修正）。
     * 注意：这些引用在补完后的 tmp 里是**本地相对名**（copyTree 复制的是源 model3.json 原文），不是 ../。
     */
    private fun referencedFiles(modelText: String): List<String> {
        val result = mutableListOf<String>()
        val refs = runCatching { JSONObject(modelText).optJSONObject("FileReferences") }.getOrNull() ?: return result
        refs.optString("Moc").takeIf { it.isNotBlank() }?.let { result.add(it) }
        refs.optJSONArray("Textures")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { result.add(it) }
        }
        refs.optString("Physics").takeIf { it.isNotBlank() }?.let { result.add(it) }
        refs.optJSONObject("Motions")?.let { groups ->
            for (name in groups.keys()) {
                val arr = groups.optJSONArray(name) ?: continue
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.optString("File")?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                }
            }
        }
        return result
    }

    /**
     * 数据管理用（data-category-clear）：删掉全部已导入形象。@return 实际删掉的套数。
     *
     * 只认 [installed] 认得的目录（缺 meta 的一律不动——不是"目录都删掉"，
     * 是"已导入的清掉"，半成品的处置不归这里）。选中键的回落与重载旗由调用侧负责
     * （与逐条删除同口径：删掉选中的那套必须让它回落内置，否则立绘挂在一个已不存在的目录上）。
     */
    fun clearAll(): Int = installed().count { delete(it.id) }

    /**
     * 把一套已导入的 Live2D 形象**另存成"去水印"派生形象**（人裁 2026-12-13）。
     *
     * 形状（2026-12-13 人裁改为**仅存差异**）：派生目录只放三样——打了补丁的 moc3（相对路径与源
     * `FileReferences.Moc` 一致）、改写过引用的 `mea.model3.json`、`meta.json`（记 `derivedFrom`）。
     * 贴图 / physics / motion 等未改文件**不复制**，model3.json 里对应引用改写成 `../<源id>/xxx`
     * 指回源目录；加载时 `parseAndLoad` 纯字符串拼路径 → `PetFiles.resolveInside` 用 canonicalFile
     * 消解 `..`，仍在 pet 根内即放行（前提正例见 `PetFilesTest.acceptsSiblingDirReferenceInsideRoot`）。
     * `Moc` 引用不动（补丁 moc3 就在派生目录内）。好处：平时省磁盘、备份包不再翻倍。
     * 配套义务：删源前须先把派生补完为完全体（[deleteSourceWithDerivative]），否则派生悬空。
     *
     * 为什么这样比"原地改写 + 记录原值"好（那两条实测）：
     * - 源形象永不被改写 ⇒ 反证 ② 那条坏掉的 `restore` 与 `writeBack()` 的 SAF 流重写都不需要存在；
     *   "还原"退化成删掉派生形象（[delete]，已有能力）。
     * - "修过没有"的答案变成"有没有对应的派生形象"，由 `meta.json` 的 `derivedFrom` 承载；
     *   扫描判不出来（反证 ⑦：修后 主犯 0 / 候选 0 / 已隐藏 1），名字带「（去水印）」也只是显示层猜测。
     *
     * **幂等**（人裁 2026-12-13 禁止同母多派生）：同一源第二次调用不再新建，直接返回第一次的派生
     * （[WashedReport.reused] = true）；理由=脚本跑几次没区别。对派生自身再派生仍判 [WashOutcome.NothingToWash]。
     *
     * 只走普通清除（主犯 + 连带）：派生出来的东西是要当立绘显示的，候选那一档的误伤代价
     * 在这里比在"给个文件就修"的扩展页更实在。深度清除仍只在扩展页对单个文件提供。
     *
     * 原子性：补丁校验不过或落地失败就删掉临时目录，源形象与已导入列表都不动。
     */
    suspend fun washMark(sourceId: String, derivedName: String): WashOutcome =
        withContext(Dispatchers.IO) {
            val src = dirOf(sourceId)
            if (!insideRoot(src) || !src.isDirectory) {
                return@withContext WashOutcome.Failed(WashFailure.SOURCE_MISSING)
            }

            // 幂等门（人裁 2026-12-13 禁止同母多派生）：该源此前已有派生就直接返回那一份，
            // 不新建、不再跑 analyze（脚本跑几次没区别）。installed() 已按 id 降序，重复行取最新。
            val existing = installed().firstOrNull { it.derivedFrom == sourceId }
            if (existing != null) {
                val existingDir = dirOf(existing.id)
                val bytes = existingDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                Log.i(TAG, "派生幂等复用：$sourceId → ${existing.id}（已存在，不新建）")
                return@withContext WashOutcome.Done(
                    WashedReport(
                        id = existing.id,
                        displayName = existing.displayName,
                        sourceId = sourceId,
                        hiddenMeshes = 0,
                        changedSlots = 0,
                        bytes = bytes,
                        reused = true,
                    )
                )
            }

            val srcMeta = runCatching { JSONObject(File(src, META).readText()) }.getOrNull()
                ?: return@withContext WashOutcome.Failed(WashFailure.SOURCE_MISSING)
            if (srcMeta.optString("type").ifBlank { "live2d" } != "live2d") {
                return@withContext WashOutcome.Failed(WashFailure.NOT_LIVE2D)
            }

            // 落地约定：导入时统一改名 mea.model3.json（importOneModel），派生沿用同一条
            val modelFile = File(src, MODEL_JSON)
            if (!modelFile.isFile) {
                return@withContext WashOutcome.Failed(WashFailure.MODEL_JSON_MISSING)
            }
            val mocRel = runCatching {
                JSONObject(modelFile.readText()).getJSONObject("FileReferences").getString("Moc")
            }.getOrNull().orEmpty()
            val srcMoc = if (mocRel.isNotBlank()) File(src, mocRel) else null
            if (srcMoc == null || !srcMoc.isFile) {
                return@withContext WashOutcome.Failed(WashFailure.MOC_MISSING, mocRel)
            }

            val report = try {
                Moc3Analyzer.analyze(srcMoc.readBytes())
            } catch (e: Moc3Format.Error) {
                return@withContext WashOutcome.Failed(WashFailure.PARSE, e.message.orEmpty())
            } catch (t: Throwable) {
                Log.e(TAG, "派生前分析失败", t)
                return@withContext WashOutcome.Failed(WashFailure.PARSE, describe(t))
            }
            val targets = report.normalTargets
            if (targets.isEmpty()) return@withContext WashOutcome.NothingToWash
            when (val gate = Moc3FixGate.decide(targets.size)) {
                is Moc3FixGate.Decision.Refused -> return@withContext WashOutcome.Refused(gate.targets)
                is Moc3FixGate.Decision.Allowed -> Unit
            }

            val stamp = System.currentTimeMillis()
            val tmp = File(root(), ".tmp-$stamp-wash")
            try {
                if (tmp.exists()) tmp.deleteRecursively()
                if (!tmp.mkdirs()) throw WashStepException(WashFailure.MKDIR, "mkdir 失败：${tmp.path}")

                // 仅存差异：补丁 moc3 从【源】直接写到 tmp（源永不改写），不整棵复制贴图/motion 等。
                // hide 内部会为 output 建父目录，所以 moc3 在子目录（mocRel 含 /）也安全。
                val patched = Moc3Patcher.hide(srcMoc, File(tmp, mocRel), targets.map { it.index })
                if (!patched.verified || !patched.sameSize) {
                    Log.w(TAG, "派生补丁校验未通过，不落地：verified=${patched.verified} sameSize=${patched.sameSize}")
                    throw WashStepException(
                        WashFailure.VERIFY,
                        "回读校验未通过（verified=${patched.verified} sameSize=${patched.sameSize}）",
                    )
                }

                // 贴图/physics/motion/displayInfo 等未改文件不复制，引用改写成 ../<源id>/xxx 指回源。
                File(tmp, MODEL_JSON).writeText(rewriteReferencesToSource(modelFile.readText(), sourceId))

                val id = "live2d-$stamp"
                val sourceName = srcMeta.optString("name").orEmpty().ifBlank { sourceId }
                File(tmp, META).writeText(
                    metaJson(
                        name = derivedName,
                        type = "live2d",
                        edge = srcMeta.optInt("edge", DEFAULT_MAX_EDGE),
                        original = srcMeta.optBoolean("original", false),
                        derivedFrom = sourceId,
                    )
                )

                val target = dirOf(id)
                if (tmp.exists() && !tmp.renameTo(target)) {
                    throw WashStepException(WashFailure.LANDING, "rename 失败：${tmp.name} → ${target.name}（目标已存在？）")
                }
                val bytes = target.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                Log.i(TAG, "派生去水印形象：$sourceName($sourceId) → $id，隐藏 ${targets.size} 个网格，改动 ${patched.changedSlots} 处，落地 ${bytes / 1024 / 1024}MB")
                WashOutcome.Done(
                    WashedReport(
                        id = id,
                        displayName = derivedName,
                        sourceId = sourceId,
                        hiddenMeshes = targets.size,
                        changedSlots = patched.changedSlots,
                        bytes = bytes,
                    )
                )
            } catch (t: Throwable) {
                // 取消是一等公民：不吞成 Failed，也不让调用侧看见"另存失败"这种用户可读到的假结论
                // （与 Moc3ToolController.applyFix 同一口径）。临时目录仍要清掉。
                if (t is CancellationException) {
                    runCatching { tmp.deleteRecursively() }
                    throw t
                }
                Log.e(TAG, "派生去水印失败", t)
                runCatching { tmp.deleteRecursively() }
                val kind = (t as? WashStepException)?.failure ?: WashFailure.INTERNAL
                WashOutcome.Failed(kind, describe(t))
            }
        }

    /** 目录整棵复制（跳过一组指定相对名）。删源补完时用它把源的全套文件搬进派生的临时完全体。 */
    private fun copyTree(from: File, to: File, excludes: Set<String> = emptySet()) {
        val limit = MAX_UNCOMPRESSED_BYTES
        var copied = 0L
        from.walkTopDown().forEach { f ->
            if (!f.isFile) return@forEach
            val rel = f.relativeTo(from).path.replace(File.separatorChar, '/')
            if (rel in excludes) return@forEach
            val dst = File(to, rel)
            dst.parentFile?.mkdirs()
            f.inputStream().use { input ->
                dst.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        copied += n
                        if (copied > limit) throw IOException("复制超过 ${limit} 字节上限")
                        out.write(buf, 0, n)
                    }
                }
            }
        }
    }

    /**
     * 把 model3.json 里指向【派生目录内未落地文件】的相对引用改写成 `../<源id>/xxx`，
     * 让它们指回源形象目录。`Moc` 不动——补丁 moc3 就在派生目录内、名字与源一致。
     *
     * 权威字段参照 vendored ayagami `meta.rs` 的 FileReferences（moc/textures/physics/display_info），
     * 再加本仓运行时实际读的 `Motions.*[].File`（`PetRenderBackend.parseAndLoad`）与常见 `Pose`/`Expressions`。
     * 用 org.json 逐字段改而非字符串替换：字符串替换会踩空白/转义/贴图名里含 `moc3` 等情形。
     * 加载端只 getJSONObject/getJSONArray，不比对字节，故重序列化的空白/键序变化无碍。
     *
     * @param sourceId 必须是 pet 根下的目录名（来自 installed()/dir.name，不含 `/`）；防御性校验一次。
     */
    private fun rewriteReferencesToSource(modelText: String, sourceId: String): String {
        require(!sourceId.contains('/') && sourceId != ".." && sourceId.isNotBlank()) {
            "非法 sourceId（不能含路径分隔符）：$sourceId"
        }
        val json = JSONObject(modelText)
        val refs = json.optJSONObject("FileReferences") ?: return json.toString()
        val prefix = "../$sourceId/"

        fun rewrite(v: String?): String? = when {
            v.isNullOrBlank() -> v
            v.startsWith("/") || v.startsWith("..") -> v // 已是绝对路径/上层引用，不二次加前缀
            else -> prefix + v
        }

        // Textures[]：贴图全部指回源
        refs.optJSONArray("Textures")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.isNotBlank() }?.let { arr.put(i, rewrite(it)) }
            }
        }
        // 单字符串引用字段
        for (key in arrayOf("Physics", "DisplayInfo", "Pose")) {
            refs.optString(key).takeIf { it.isNotBlank() }?.let { refs.put(key, rewrite(it)) }
        }
        // Motions / Expressions：Map<组名, Array<{File:...}>>
        for (groupKey in arrayOf("Motions", "Expressions")) {
            val groups = refs.optJSONObject(groupKey) ?: continue
            for (name in groups.keys()) {
                val arr = groups.optJSONArray(name) ?: continue
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    item.optString("File").takeIf { it.isNotBlank() }?.let { item.put("File", rewrite(it)) }
                }
            }
        }
        return json.toString()
    }

    private fun describe(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName

    /**
     * 导入一个 Live2D 模型 zip：**包里有几套就导成几套形象**。
     *
     * 判据从"恰好一个 `*.model3.json`"放宽成"每个 model3 各自一套"——
     * 公益包/新旧双版本包（实测：狐坂那套 102MB 包里 `Wakamo_New/新版…` 与 `Wakamo_Old/旧版…`
     * 各一套）撞的就是旧约定，当时直接抛"无法确定用哪个"。
     * 不存在"官方格式"以外的额外命名要求——VTS 那种带 `待机动画/`、`按键/` 子目录的包照原样落地
     * （动作由 Live2dModel 扫目录回收）。
     *
     * 原子性：任何一套失败就回滚本次已落地的全部目录，不留半套导入。
     */
    suspend fun importLive2dZip(uri: Uri, requestedMaxEdge: Int): Result<List<ImportReport>> =
        withContext(Dispatchers.IO) {
            val stamp = System.currentTimeMillis()
            val tmps = mutableListOf<File>()
            val landed = mutableListOf<File>()
            try {
                if (!root().exists() && !root().mkdirs()) throw IOException(context.getString(R.string.petform_error_mkdir))

                val entries = openEntries(uri)
                val models = modelsInZip(entries)
                if (models.isEmpty()) {
                    throw IOException(context.getString(R.string.petform_error_no_model_json))
                }

                val zipName = displayNameOf(uri)
                val reports = models.mapIndexed { i, m ->
                    val tmp = File(root(), ".tmp-$stamp-$i")
                    if (tmp.exists()) tmp.deleteRecursively()
                    if (!tmp.mkdirs()) throw IOException(context.getString(R.string.petform_error_mkdir_tmp))
                    tmps += tmp
                    val id = if (models.size == 1) "live2d-$stamp" else "live2d-$stamp-$i"
                    val report = importOneModel(
                        uri, tmp, m, requestedMaxEdge, id, zipName, single = models.size == 1
                    )
                    val target = dirOf(id)
                    if (!tmp.renameTo(target)) {
                        throw IOException(context.getString(R.string.petform_error_rename_landing))
                    }
                    landed += target
                    report
                }
                Result.success(reports)
            } catch (t: Throwable) {
                Log.e(TAG, "导入失败", t)
                // 半套导入比整套失败更糟：列表里多出一套没有 meta 配套的目录，用户无从判断导进了什么
                runCatching { landed.forEach { it.deleteRecursively() } }
                runCatching { tmps.forEach { it.deleteRecursively() } }
                Result.failure(t)
            }
        }

    /** 一套模型：切子树 → 校验 → 按自己的张数推档 → 改名 → 写 meta → 交给调用方 rename 落地。 */
    private suspend fun importOneModel(
        uri: Uri,
        tmp: File,
        m: ModelInZip,
        requestedMaxEdge: Int,
        id: String,
        zipName: String,
        single: Boolean,
    ): ImportReport {
        extract(uri, tmp, m.prefix, m.excludedPrefixes)

        val modelFile = File(tmp, m.modelFileName)
        if (!modelFile.isFile) {
            throw IOException(context.getString(R.string.petform_error_model_missing_after_extract, m.modelFileName))
        }

        val json = JSONObject(modelFile.readText())
        val refs = json.optJSONObject("FileReferences")
            ?: throw IOException(context.getString(R.string.petform_error_missing_file_references))
        val moc = refs.optString("Moc")
        if (moc.isBlank() || !File(tmp, moc).isFile) {
            throw IOException(context.getString(R.string.petform_error_missing_moc, moc))
        }

        val textures = buildList {
            val arr = refs.optJSONArray("Textures") ?: return@buildList
            for (i in 0 until arr.length()) {
                val name = arr.optString(i)
                if (name.isNotBlank()) add(name)
            }
        }.filter { File(tmp, it).isFile }
        if (textures.isEmpty()) throw IOException(context.getString(R.string.petform_error_no_textures))

        // Live2D 走 mipmap + 默认 REPEAT ⇒ 需要 2 的幂地板
        val edge = effectiveEdge(
            requestedMaxEdge, textures.size, PetGlLimits.maxTextureSize, pow2Floor = true
        )
        downscaleTextures(tmp, textures, edge)

        // 统一重命名：加载端只认 mea.model3.json（内部引用都是相对路径，改名安全）
        if (modelFile.name != "mea.model3.json") {
            val renamed = File(tmp, "mea.model3.json")
            if (!modelFile.renameTo(renamed)) {
                throw IOException(context.getString(R.string.petform_error_rename_model_json))
            }
        }

        // 名字要能区分：单套沿用 model3 的文件名（与改判前逐字节一致）；
        // 多套时文件名常常是没意义的 "mark"，父目录名才是"新版/旧版"这一层信息。
        val stem = m.modelFileName.removeSuffix(".model3.json")
        val name = if (single || m.dirHint.isBlank()) stem.ifBlank { zipName } else m.dirHint
        File(tmp, META).writeText(
            metaJson(
                name = name,
                type = "live2d",
                edge = edge,
                original = requestedMaxEdge == ORIGINAL_EDGE
            )
        )

        val bytes = tmp.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        Log.i(TAG, "导入 Live2D：$name → $id，纹理 ${textures.size} 张/单边 $edge，落地 ${bytes / 1024 / 1024}MB")
        return ImportReport(
            id = id,
            displayName = name,
            textureEdge = edge,
            textureCount = textures.size,
            estimatedVramBytes = estimatedVramBytes(textures.size, edge),
        )
    }

    /**
     * 导入一张静态立绘（PNG）。
     *
     * 与 Live2D 包同一套目录约定：`pet/<id>/image.png` + `meta.json`，
     * 这样清点、删除、切形象、以后的备份 bundle 都只有一条代码路径。
     * 导入时按画质档把长边缩到上限（再大的图手机上只吃显存）。
     */
    suspend fun importPng(uri: Uri, requestedMaxEdge: Int): Result<ImportReport> =
        withContext(Dispatchers.IO) {
            val tmp = File(root(), ".tmp-${System.currentTimeMillis()}")
            try {
                if (!root().exists() && !root().mkdirs()) throw IOException(context.getString(R.string.petform_error_mkdir))
                if (!tmp.mkdirs()) throw IOException(context.getString(R.string.petform_error_mkdir_tmp))

                val name = displayNameOf(uri)
                val bytes = context.contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() } ?: throw IOException(context.getString(R.string.petform_error_read_image))
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    throw IOException(context.getString(R.string.petform_error_not_decodable))
                }

                // 单张图走同一条推档：count=1 时预算那一侧永远不 binding（byBudget≈4743），
                // 结果就是 min(档位, 设备上限)，原画质档因此也能正确处理
                // 立绘的采样器是 GL_LINEAR + CLAMP_TO_EDGE，NPOT 合法 ⇒ 不付那道地板的面积损失
                val edge = effectiveEdge(
                    requestedMaxEdge, 1, PetGlLimits.maxTextureSize, pow2Floor = false
                )
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                val decoded = if (longest <= edge) {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
                        ?: throw IOException(context.getString(R.string.petform_error_decode))
                } else {
                    var sample = 1
                    while (longest / (sample * 2) >= edge) sample *= 2
                    val sampled = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }) ?: throw IOException(context.getString(R.string.petform_error_decode))
                    val ratio = edge.toFloat() / maxOf(sampled.width, sampled.height)
                    Bitmap.createScaledBitmap(
                        sampled,
                        (sampled.width * ratio).toInt().coerceAtLeast(1),
                        (sampled.height * ratio).toInt().coerceAtLeast(1),
                        true,
                    ).also { if (it !== sampled) sampled.recycle() }
                }

                File(tmp, IMAGE).outputStream().use { out ->
                    decoded.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                val w = decoded.width
                val h = decoded.height
                decoded.recycle()

                File(tmp, META).writeText(
                    metaJson(
                        name = name,
                        type = "png",
                        edge = edge,
                        original = requestedMaxEdge == ORIGINAL_EDGE
                    )
                )

                val id = "png-${System.currentTimeMillis()}"
                val target = dirOf(id)
                if (!tmp.renameTo(target)) {
                    throw IOException(context.getString(R.string.petform_error_rename_landing))
                }

                Log.i(TAG, "导入立绘：$name ${w}x$h → ${target.name}")
                Result.success(
                    ImportReport(
                        id = id,
                        displayName = name,
                        textureEdge = edge,
                        textureCount = 1,
                        // 立绘不是正方图，按真实像素算（edge 只是最长边的上限）
                        estimatedVramBytes = estimatedVramForPixels(w.toLong() * h),
                    )
                )
            } catch (t: Throwable) {
                Log.e(TAG, "导入立绘失败", t)
                runCatching { tmp.deleteRecursively() }
                Result.failure(t)
            }
        }

    /** 从 content Uri 取显示名（去掉扩展名）；取不到就给个时间戳名。 */
    private fun displayNameOf(uri: Uri): String {
        val raw = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        val base = raw?.substringBeforeLast('.')?.trim().orEmpty()
        return base.ifBlank {
            context.getString(R.string.petform_default_name, System.currentTimeMillis() % 100000)
        }
    }

    // ── zip 读取 ──────────────────────────────────────

    private fun openEntries(uri: Uri): List<String> {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.getString(R.string.petform_error_read_file))
        return openZipStream(stream).use { zis ->
            buildList {
                while (true) {
                    val e = zis.nextEntry ?: break
                    if (!e.isDirectory) add(sanitizeEntry(e.name))
                    zis.closeEntry()
                }
            }
        }
    }

    /** 条目名安全化：反斜杠归一、拒绝绝对路径/`..`/空段（zip-slip）。 */
    private fun sanitizeEntry(raw: String): String {
        val name = raw.replace('\\', '/')
        require(!name.startsWith("/")) { context.getString(R.string.petform_error_entry_absolute, raw) }
        val parts = name.split('/')
        require(parts.none { it == ".." || it.isEmpty() }) {
            context.getString(R.string.petform_error_entry_escape, raw)
        }
        return name
    }

    private fun extract(uri: Uri, outDir: File, prefix: String, excludedPrefixes: List<String> = emptyList()) {
        val outRoot = outDir.canonicalFile
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.getString(R.string.petform_error_read_file))
        openZipStream(stream).use { zis ->
            val buf = ByteArray(64 * 1024)
            var totalOut = 0L
            while (true) {
                val e = zis.nextEntry ?: break
                if (e.isDirectory) { zis.closeEntry(); continue }
                val name = sanitizeEntry(e.name)
                if (!name.startsWith(prefix)) { zis.closeEntry(); continue }
                // 子树里嵌着别人的模型目录 ⇒ 整支跳过（那套会由它自己的 model3 单独导成一个形象）
                if (excludedPrefixes.any { name.startsWith(it) }) { zis.closeEntry(); continue }
                val rel = name.removePrefix(prefix)
                if (rel.isEmpty()) { zis.closeEntry(); continue }
                val target = File(outDir, rel)
                require(target.canonicalPath.startsWith(outRoot.path + File.separator)) {
                    context.getString(R.string.petform_error_entry_escape, e.name)
                }
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        totalOut += n
                        if (totalOut > MAX_UNCOMPRESSED_BYTES) {
                            throw IOException(context.getString(R.string.petform_error_zip_too_large))
                        }
                        out.write(buf, 0, n)
                    }
                }
                zis.closeEntry()
            }
        }
    }

    // ── 纹理降采样 ──────────────────────────────────────

    private fun downscaleTextures(dir: File, textures: List<String>, edge: Int) {
        for (rel in textures) {
            val file = File(dir, rel)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            if (longest <= edge) continue

            var sample = 1
            while (longest / (sample * 2) >= edge) sample *= 2
            val decoded = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: continue
            val ratio = edge.toFloat() / maxOf(decoded.width, decoded.height)
            val w = (decoded.width * ratio).toInt().coerceAtLeast(1)
            val h = (decoded.height * ratio).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(decoded, w, h, true)
            if (scaled !== decoded) decoded.recycle()
            file.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
            scaled.recycle()
            Log.d(TAG, "纹理降采样：$rel → ${w}x$h（上限 $edge）")
        }
    }
}
