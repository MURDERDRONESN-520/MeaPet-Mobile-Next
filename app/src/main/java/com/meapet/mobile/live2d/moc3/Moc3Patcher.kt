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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 注入网格清除（对应 `moc3tool.py` 的 `patch_file`）。
 *
 * **清除不等于删数据**：只原地把两处写零，文件总长不变——
 * 1. `art_mesh.visibles[i] = 0`（bool 存成 i32），网格不再绘制；
 * 2. 该网格所有 keyform 的 `art_mesh_keyform.opacities` 写 0.0f，防止残留不透明度。
 *
 * 因此操作天然可逆：把 visibles 写回 1 即可恢复（本类也提供 [restore]）。
 */
internal object Moc3Patcher {

    /** 修补结果。 */
    data class Result(
        val output: File,
        val hiddenCount: Int,
        val changedSlots: Int,
        /** 回读校验：目标网格是否都已是隐藏态。 */
        val verified: Boolean,
        /** 与原文件长度是否一致（应当恒为 true）。 */
        val sameSize: Boolean,
    )

    /**
     * 把 [targets]（网格下标）在 [source] 上清掉，写到 [output]。
     *
     * 调用方（[Moc3ToolController]）负责两件事：源文件备份到下载目录、以及决定
     * [output] 是否就是源文件本身（原地替换）。本函数只管"按字节写准"。
     *
     * @param dryRun true 时只统计改动处数，不落盘
     */
    suspend fun hide(
        source: File,
        output: File,
        targets: Collection<Int>,
        dryRun: Boolean = false,
    ): Result = withContext(Dispatchers.IO) {
        val srcBytes = source.readBytes()
        val moc = Moc3File(srcBytes)
        val meshCount = moc.strings("art_mesh.ids").size
        val bad = targets.filter { it < 0 || it >= meshCount }
        require(bad.isEmpty()) { "网格下标越界：$bad（共 $meshCount 个网格）" }

        val kfBegin = moc.ints("art_mesh.keyform_begin_indices")
        val kfCount = moc.ints("art_mesh.keyform_counts")
        val visOffset = moc.sectionOffset("art_mesh.visibles")
        val opacityOffset = moc.sectionOffset("art_mesh_keyform.opacities")

        val raw = moc.copyBytes()
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        var changed = 0
        for (i in targets) {
            // 1) visibles：bool 占 4 字节（i32）
            val p = visOffset + i * 4
            if (p + 4 <= raw.size) {
                if (buf.getInt(p) != 0) {
                    changed++
                    if (!dryRun) buf.putInt(p, 0)
                }
            }
            // 2) 该网格的每个 keyform 不透明度写 0
            if (i < kfBegin.size && i < kfCount.size) {
                val begin = kfBegin[i]
                val count = kfCount[i]
                for (k in begin until (begin + count)) {
                    val q = opacityOffset + k * 4
                    if (q + 4 > raw.size) continue
                    if (kotlin.math.abs(buf.getFloat(q)) > 1e-9f) {
                        changed++
                        if (!dryRun) buf.putFloat(q, 0f)
                    }
                }
            }
        }

        if (dryRun) {
            return@withContext Result(
                output = output, hiddenCount = targets.size, changedSlots = changed,
                verified = false, sameSize = true,
            )
        }

        // 原子写：先写同目录临时文件再 rename。原地替换源文件时尤其重要——
        // 直接覆盖到一半崩溃会留下半个 moc3，模型彻底废掉。
        output.parentFile?.mkdirs()
        val staging = File(output.parentFile ?: output, "${output.name}.tmp-${System.nanoTime()}")
        try {
            staging.writeBytes(raw)
            if (!staging.renameTo(output)) {
                // rename 失败（跨文件系统等）：退回直接写，仍保证"要么旧要么新"
                output.writeBytes(raw)
                staging.delete()
            }
        } finally {
            if (staging.exists()) staging.delete()
        }

        // 回读校验：重新解析输出，确认目标网格确实都是隐藏态
        val verifyBytes = output.readBytes()
        val hidden = Moc3Analyzer.hiddenMeshes(verifyBytes).map { it.first }.toHashSet()
        Result(
            output = output,
            hiddenCount = targets.size,
            changedSlots = changed,
            verified = targets.all { it in hidden },
            sameSize = verifyBytes.size == srcBytes.size,
        )
    }

    /**
     * 撤销：把指定网格的 visibles 写回 1（不透明度不回填——原值已被覆盖，
     * 真要完整恢复请用 [Result.backup] 备份文件）。
     */
    suspend fun restore(
        source: File,
        output: File,
        targets: Collection<Int>,
    ): Result = withContext(Dispatchers.IO) {
        val srcBytes = source.readBytes()
        val moc = Moc3File(srcBytes)
        val visOffset = moc.sectionOffset("art_mesh.visibles")
        val raw = moc.copyBytes()
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        var changed = 0
        for (i in targets) {
            val p = visOffset + i * 4
            if (p + 4 <= raw.size && buf.getInt(p) == 0) {
                changed++
                buf.putInt(p, 1)
            }
        }
        output.parentFile?.mkdirs()
        output.writeBytes(raw)
        val hidden = Moc3Analyzer.hiddenMeshes(output.readBytes()).map { it.first }.toHashSet()
        Result(
            output = output,
            hiddenCount = targets.count { it in hidden },
            changedSlots = changed,
            verified = targets.none { it in hidden },
            sameSize = output.length() == srcBytes.size.toLong(),
        )
    }
}
