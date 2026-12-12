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

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * MOC3 二进制格式定义与只读解析（源自 Cubism CMocMemoryMapperV1 的段布局）。
 *
 * 本文件是 `moc3tool.py`（VERSION 1.0）`Moc` 类的 Kotlin 对照实现，逐段对齐：
 * 段落顺序必须与 SOT（Start Of Table）严格一致，否则整张表读错位。
 */
internal object Moc3Format {

    const val HEADER_SIZE = 64
    const val SOT_COUNT = 160
    const val COUNT_MAX = 23
    const val BODY_OFFSET = 1984

    /** 段元素类型。`RUNTIME` 段不读数据，只占位（SOT 里的洞）。 */
    enum class Elem(val size: Int) {
        I32(4), F32(4), I16(2), U8(1), BOOL(4), STR64(64), RUNTIME(0),
    }

    /** 一段的定义：名字、元素类型、counts[] 下标（-1 = 无计数）。 */
    data class Section(val name: String, val elem: Elem, val countIndex: Int)

    /**
     * 全表。顺序即 SOT 顺序，任何插入/删除都会让后续偏移整体错位——
     * 与 `moc3tool.py` 的 LAYOUT 必须逐行一致。
     */
    val LAYOUT: List<Section> = listOf(
        Section("part.runtime_space", Elem.RUNTIME, 0),
        Section("part.ids", Elem.STR64, 0),
        Section("part.keyform_binding_band_indices", Elem.I32, 0),
        Section("part.keyform_begin_indices", Elem.I32, 0),
        Section("part.keyform_counts", Elem.I32, 0),
        Section("part.visibles", Elem.BOOL, 0),
        Section("part.enables", Elem.BOOL, 0),
        Section("part.parent_part_indices", Elem.I32, 0),
        Section("deformer.runtime_space", Elem.RUNTIME, 1),
        Section("deformer.ids", Elem.STR64, 1),
        Section("deformer.keyform_binding_band_indices", Elem.I32, 1),
        Section("deformer.visibles", Elem.BOOL, 1),
        Section("deformer.enables", Elem.BOOL, 1),
        Section("deformer.parent_part_indices", Elem.I32, 1),
        Section("deformer.parent_deformer_indices", Elem.I32, 1),
        Section("deformer.types", Elem.I32, 1),
        Section("deformer.specific_indices", Elem.I32, 1),
        Section("warp_deformer.keyform_binding_band_indices", Elem.I32, 2),
        Section("warp_deformer.keyform_begin_indices", Elem.I32, 2),
        Section("warp_deformer.keyform_counts", Elem.I32, 2),
        Section("warp_deformer.vertex_counts", Elem.I32, 2),
        Section("warp_deformer.rows", Elem.I32, 2),
        Section("warp_deformer.cols", Elem.I32, 2),
        Section("rotation_deformer.keyform_binding_band_indices", Elem.I32, 3),
        Section("rotation_deformer.keyform_begin_indices", Elem.I32, 3),
        Section("rotation_deformer.keyform_counts", Elem.I32, 3),
        Section("rotation_deformer.base_angles", Elem.F32, 3),
        Section("art_mesh.runtime_space_0", Elem.RUNTIME, 4),
        Section("art_mesh.runtime_space_1", Elem.RUNTIME, 4),
        Section("art_mesh.runtime_space_2", Elem.RUNTIME, 4),
        Section("art_mesh.runtime_space_3", Elem.RUNTIME, 4),
        Section("art_mesh.ids", Elem.STR64, 4),
        Section("art_mesh.keyform_binding_band_indices", Elem.I32, 4),
        Section("art_mesh.keyform_begin_indices", Elem.I32, 4),
        Section("art_mesh.keyform_counts", Elem.I32, 4),
        Section("art_mesh.visibles", Elem.BOOL, 4),
        Section("art_mesh.enables", Elem.BOOL, 4),
        Section("art_mesh.parent_part_indices", Elem.I32, 4),
        Section("art_mesh.parent_deformer_indices", Elem.I32, 4),
        Section("art_mesh.texture_indices", Elem.I32, 4),
        Section("art_mesh.drawable_flags", Elem.U8, 4),
        Section("art_mesh.position_index_counts", Elem.I32, 4),
        Section("art_mesh.uv_begin_indices", Elem.I32, 4),
        Section("art_mesh.position_index_begin_indices", Elem.I32, 4),
        Section("art_mesh.vertex_counts", Elem.I32, 4),
        Section("art_mesh.mask_begin_indices", Elem.I32, 4),
        Section("art_mesh.mask_counts", Elem.I32, 4),
        Section("parameter.runtime_space", Elem.RUNTIME, 5),
        Section("parameter.ids", Elem.STR64, 5),
        Section("parameter.max_values", Elem.F32, 5),
        Section("parameter.min_values", Elem.F32, 5),
        Section("parameter.default_values", Elem.F32, 5),
        Section("parameter.repeats", Elem.BOOL, 5),
        Section("parameter.decimal_places", Elem.I32, 5),
        Section("parameter.keyform_binding_begin_indices", Elem.I32, 5),
        Section("parameter.keyform_binding_counts", Elem.I32, 5),
        Section("part_keyform.draw_orders", Elem.F32, 6),
        Section("warp_deformer_keyform.opacities", Elem.F32, 7),
        Section("warp_deformer_keyform.keyform_position_begin_indices", Elem.I32, 7),
        Section("rotation_deformer_keyform.opacities", Elem.F32, 8),
        Section("rotation_deformer_keyform.angles", Elem.F32, 8),
        Section("rotation_deformer_keyform.origin_xs", Elem.F32, 8),
        Section("rotation_deformer_keyform.origin_ys", Elem.F32, 8),
        Section("rotation_deformer_keyform.scales", Elem.F32, 8),
        Section("rotation_deformer_keyform.reflect_xs", Elem.BOOL, 8),
        Section("rotation_deformer_keyform.reflect_ys", Elem.BOOL, 8),
        Section("art_mesh_keyform.opacities", Elem.F32, 9),
        Section("art_mesh_keyform.draw_orders", Elem.F32, 9),
        Section("art_mesh_keyform.keyform_position_begin_indices", Elem.I32, 9),
        Section("keyform_position.xys", Elem.F32, 10),
        Section("keyform_binding_index.indices", Elem.I32, 11),
        Section("keyform_binding_band.begin_indices", Elem.I32, 12),
        Section("keyform_binding_band.counts", Elem.I32, 12),
        Section("keyform_binding.keys_begin_indices", Elem.I32, 13),
        Section("keyform_binding.keys_counts", Elem.I32, 13),
        Section("keys.values", Elem.F32, 14),
        Section("uv.xys", Elem.F32, 15),
        Section("position_index.indices", Elem.I16, 16),
        Section("drawable_mask.art_mesh_indices", Elem.I32, 17),
        Section("draw_order_group.object_begin_indices", Elem.I32, 18),
        Section("draw_order_group.object_counts", Elem.I32, 18),
        Section("draw_order_group.object_total_counts", Elem.I32, 18),
        Section("draw_order_group.min_draw_orders", Elem.I32, 18),
        Section("draw_order_group.max_draw_orders", Elem.I32, 18),
        Section("draw_order_group_object.types", Elem.I32, 19),
        Section("draw_order_group_object.indices", Elem.I32, 19),
        Section("draw_order_group_object.group_indices", Elem.I32, 19),
        Section("glue.runtime_space", Elem.RUNTIME, 20),
        Section("glue.ids", Elem.STR64, 20),
        Section("glue.keyform_binding_band_indices", Elem.I32, 20),
        Section("glue.keyform_begin_indices", Elem.I32, 20),
        Section("glue.keyform_counts", Elem.I32, 20),
        Section("glue.art_mesh_index_as", Elem.I32, 20),
        Section("glue.art_mesh_index_bs", Elem.I32, 20),
        Section("glue.info_begin_indices", Elem.I32, 20),
        Section("glue.info_counts", Elem.I32, 20),
        Section("glue_info.weights", Elem.F32, 21),
        Section("glue_info.position_indices", Elem.I16, 21),
        Section("glue_keyform.intensities", Elem.F32, 22),
    )

    /** MOC3 >= v2 才有的补段：不参与 counts（-1），只占 SOT 一位。 */
    val ADD_V303 = Section("additional.quad_transforms", Elem.BOOL, -1)

    /** 解析失败原因（给用户看的语义分类，便于 UI 分档提示）。 */
    sealed class Error(message: String) : Exception(message) {
        class TooSmall(size: Int) : Error("文件太小（$size 字节），不是有效的 .moc3")
        class BadMagic(head: String) : Error("文件头不是 MOC3：$head")
        class BigEndian(endian: Int) : Error("暂不支持大端文件（endian=$endian）")
        class Struct : Error("文件结构损坏，段表与数据对不上")
    }
}

/**
 * 只读 MOC3 容器：解析段表 + 按需读取段数据。
 *
 * 所有段数据都是"按 counts 取元素数、按 SOT 取偏移"得到的视图，不复制无关段；
 * [sectionOffset] 给原地补丁用（写 visibles / opacities 时要知道字节位置）。
 */
internal class Moc3File(private val data: ByteArray) {

    val size: Int get() = data.size
    val version: Int
    val endian: Int
    private val sot: IntArray
    private val counts: IntArray
    private val layout: List<Moc3Format.Section>
    private val sections = HashMap<String, SectionData>()

    init {
        if (data.size < Moc3Format.BODY_OFFSET) throw Moc3Format.Error.TooSmall(data.size)
        if (data.size < 4 || data[0] != 'M'.code.toByte() || data[1] != 'O'.code.toByte() ||
            data[2] != 'C'.code.toByte() || data[3] != '3'.code.toByte()
        ) {
            val head = data.take(4).map { (it.toInt() and 0xFF).toChar() }.joinToString("")
            throw Moc3Format.Error.BadMagic(head)
        }
        version = data[4].toInt() and 0xFF
        endian = data[5].toInt() and 0xFF
        if (endian != 0) throw Moc3Format.Error.BigEndian(endian)

        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        sot = IntArray(Moc3Format.SOT_COUNT) { buf.getInt(Moc3Format.HEADER_SIZE + it * 4) }
        counts = IntArray(Moc3Format.COUNT_MAX) { buf.getInt(Moc3Format.BODY_OFFSET + it * 4) }
        layout = if (version >= 2) Moc3Format.LAYOUT + Moc3Format.ADD_V303 else Moc3Format.LAYOUT
        parse()
    }

    private fun parse() {
        layout.forEachIndexed { index, section ->
            if (section.elem == Moc3Format.Elem.RUNTIME || section.countIndex < 0) {
                sections[section.name] = SectionData.Empty
                return@forEachIndexed
            }
            val count = counts[section.countIndex]
            val sotIndex = index + 2
            val offset = if (sotIndex < sot.size) sot[sotIndex] else 0
            sections[section.name] = if (count <= 0 || offset <= 0) {
                SectionData.Empty
            } else {
                // 越界一律当空段：畸形文件不该让整个解析抛异常，交给上层按"无异常"处理
                runCatching { read(offset, section.elem, count) }.getOrElse { SectionData.Empty }
            }
        }
    }

    private fun read(offset: Int, elem: Moc3Format.Elem, count: Int): SectionData {
        val byteLen = elem.size.toLong() * count
        if (offset < 0 || offset.toLong() + byteLen > data.size) throw Moc3Format.Error.Struct()
        val buf = ByteBuffer.wrap(data, offset, byteLen.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        return when (elem) {
            Moc3Format.Elem.I32 -> SectionData.Ints(IntArray(count) { buf.getInt() })
            Moc3Format.Elem.BOOL -> SectionData.Ints(IntArray(count) { buf.getInt() })
            Moc3Format.Elem.F32 -> SectionData.Floats(FloatArray(count) { buf.getFloat() })
            Moc3Format.Elem.I16 -> SectionData.Shorts(ShortArray(count) { buf.getShort() })
            Moc3Format.Elem.U8 -> SectionData.Bytes(data.copyOfRange(offset, offset + count))
            Moc3Format.Elem.STR64 -> SectionData.Strings(Array(count) { i ->
                val start = offset + i * 64
                var end = start
                val limit = start + 64
                while (end < limit && data[end] != 0.toByte()) end++
                // 与 Python 的 decode("utf-8", "replace") 对等：非法字节替换为 U+FFFD，不抛异常
                String(data, start, end - start, Charsets.UTF_8)
            })
            Moc3Format.Elem.RUNTIME -> SectionData.Empty
        }
    }

    fun ints(name: String): IntArray = (sections[name] as? SectionData.Ints)?.values ?: IntArray(0)
    fun floats(name: String): FloatArray = (sections[name] as? SectionData.Floats)?.values ?: FloatArray(0)
    fun shorts(name: String): ShortArray = (sections[name] as? SectionData.Shorts)?.values ?: ShortArray(0)
    fun strings(name: String): Array<String> = (sections[name] as? SectionData.Strings)?.values ?: emptyArray()

    /** 段的文件字节偏移（原地补丁用）。 */
    fun sectionOffset(name: String): Int {
        layout.forEachIndexed { index, s ->
            if (s.name == name) return sot[index + 2]
        }
        throw NoSuchElementException("未知段：$name")
    }

    /** 拷贝一份可写的字节数组（补丁基于它工作，不碰原始数据）。 */
    fun copyBytes(): ByteArray = data.copyOf()

    private sealed class SectionData {
        object Empty : SectionData()
        class Ints(val values: IntArray) : SectionData()
        class Floats(val values: FloatArray) : SectionData()
        class Shorts(val values: ShortArray) : SectionData()
        class Bytes(val values: ByteArray) : SectionData()
        class Strings(val values: Array<String>) : SectionData()
    }
}
