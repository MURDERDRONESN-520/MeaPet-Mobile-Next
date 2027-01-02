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

package com.meapet.mobile.live2d.core

import android.opengl.GLES20
import com.meapet.mobile.live2d.Live2dSprite
import com.meapet.mobile.live2d.Live2dSpriteShader
import com.meapet.mobile.live2d.PetPlacement
import com.meapet.mobile.live2d.PortraitFit
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 后端帧的 GL 呈现器（每个 GL 上下文一份，主界面与悬浮窗各持有一个）。
 *
 * 后端 [PetRenderBackend] 只吐 RGBA 像素；这里把它上传成当前上下文的纹理，
 * 再按各前端的布局画一个 quad。纹理/shader/sprite 都是 EGL 上下文内资源，
 * 上下文销毁即作废，所以必须 per-context，不能跨窗口共享。
 *
 * 纹理空间 = 后端离屏视口：x,y∈[-1,1]，行 0 对应物理顶（JNI 返回 Y 向下的像素，
 * 与 PortraitRenderer 的 UV_BITMAP 口径同向——用翻转 UV 会把角色画成倒置）。
 */
class PetTexturePresenter {

    private var textureId = 0
    private var shader: Live2dSpriteShader? = null
    private var sprite: Live2dSprite? = null

    /** 复用的上传缓冲（FRAME_EDGE²×4），避免每帧分配堆外内存。 */
    private val pixelsBuf: ByteBuffer = ByteBuffer.allocateDirect(PetRenderBackend.FRAME_EDGE * PetRenderBackend.FRAME_EDGE * 4)
            .order(ByteOrder.nativeOrder())

    /** 全帧 UV（不裁剪）。 */
    private val fullUv = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 1f, 1f)

    /** GL 上下文就绪时调用（onSurfaceCreated）。旧上下文的纹理/program 已随之作废。 */
    fun onContextCreated() {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        textureId = ids[0]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        // GL_LINEAR 单级过滤：本纹理的 mipmap 三线性实测反而更糊（Laplacian 3.31→1.57）。
        // FRAME_EDGE=1664 后离屏内容≈上屏 1:1（见 PetRenderBackend.FRAME_EDGE），不需要 mip 选择。
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        shader = null
        sprite = null
    }

    /**
     * 主界面：取后端一帧 → 上传 → contain 进窗口 → 套用户摆位画 quad。
     * 布局口径与 PortraitRenderer / 命中判定同源（旧 AyagamiRenderer.onFrame 原样）。
     * @return 本帧是否画了模型（后端未就绪时 false）
     */
    fun drawMainWindow(winW: Int, winH: Int): Boolean {
        if (winW <= 0 || winH <= 0) return false
        val pixels = PetRenderBackend.renderFrame() ?: return false
        // 主界面 fullUv 恰 [0,1]、永不触发 clamp，像素逐像素保持原样
        upload(pixels, 0)
        // 离屏是正方形纹理（等比 contain 后内容占中间 aspect 宽、满高），整张贴进正方形
        // contain 框才不变形；命中框（Live2dDelegate.baseRect）用 contentAspect 从同一
        // 正方形框内缩出内容子矩形，逐像素同源（pet-hitbox-debt 收口）。
        val base = PortraitFit.containRect(winW, winH, 1f)
        val r = PortraitFit.place(base, winW, winH, PetPlacement.placement())
        drawQuad(winW, winH, fullUv,
            (r.left + r.right) * 0.5f, winH - (r.top + r.bottom) * 0.5f,
            r.right - r.left, r.bottom - r.top)
        return true
    }

    /**
     * 悬浮窗：取后端一帧 → 上传（外圈清零，overlay-stray-line，见 [upload]）→
     * 铺满窗口的 quad，UV 裁出窗口覆盖的画布区域（UV 数学见 OverlayContentFit.windowUv）。
     * @return 本帧是否画了模型（后端未就绪时 false）
     */
    fun renderToWindow(winW: Int, winH: Int, uv: FloatArray): Boolean {
        if (winW <= 0 || winH <= 0) return false
        val pixels = PetRenderBackend.renderFrame() ?: return false
        upload(pixels, OVERLAY_EDGE_TRANSPARENT_MARGIN)
        drawQuad(winW, winH, uv, winW * 0.5f, winH * 0.5f, winW.toFloat(), winH.toFloat())
        return true
    }

    /**
     * 设置页表情预览：取后端一帧 → 上传 → 正方形 contain 铺进窗口（不套主界面摆位）。
     * @return 本帧是否画了模型（后端未就绪时 false）
     */
    fun drawPreview(winW: Int, winH: Int): Boolean {
        if (winW <= 0 || winH <= 0) return false
        val pixels = PetRenderBackend.renderFrame() ?: return false
        upload(pixels, 0)
        // 纹理是正方形、内容按 contentAspect 等比 contain 在其中（长边贴满、短边透明）。
        // 按内容比例反推 quad 边长，让内容在预览窗里尽量大（只按 min(w,h) 会受窄边限制偏小）。
        val aspect = PetRenderBackend.contentAspect?.takeIf { it > 0f } ?: 1f
        val side = if (aspect <= 1f) minOf(winH.toFloat(), winW / aspect)
        else minOf(winW.toFloat(), winH * aspect)
        drawQuad(winW, winH, fullUv, winW * 0.5f, winH * 0.5f, side, side)
        return true
    }

    /**
     * 画一个 quad：中心 (cx,cy) 与尺寸以窗口像素给出（GL 原点左下、y 向上），
     * uv 为四顶点（顺序与 [Live2dSprite.renderImmediate] 一致：右上、左上、左下、右下）。
     * 悬浮窗用它做「内容框裁剪 + 投影布局」，数学由调用方（Overlay 前端）算。
     */
    fun drawQuad(winW: Int, winH: Int, uv: FloatArray, cx: Float, cy: Float, quadW: Float, quadH: Float) {
        if (winW <= 0 || winH <= 0 || quadW <= 0f || quadH <= 0f) return
        val sh = shader ?: Live2dSpriteShader().also { shader = it }
        GLES20.glUseProgram(sh.programId)
        val sp = sprite ?: Live2dSprite(0f, 0f, 0f, 0f, 0, sh.programId).also { sprite = it }
        sp.resize(cx, cy, quadW, quadH)
        sp.setColor(1f, 1f, 1f, 1f)
        sp.setWindowSize(winW, winH)
        sp.renderImmediate(textureId, uv)
    }

    private fun upload(pixels: ByteArray, edgeMargin: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        pixelsBuf.clear(); pixelsBuf.put(pixels); pixelsBuf.position(0)
        if (edgeMargin > 0) {
            // overlay-stray-line：悬浮窗的 windowUv 会把窗口透明带（fit 的 letterbox /
            // fixedScale 的留白）沿 v 反解到纹理 [0,1] 之外，纹理 WRAP 是 CLAMP_TO_EDGE，
            // 贴边行（头顶动画峰值贴顶，实测纹理 row0 列 622..635 不透明）的颜色会被
            // 钉满整条带 → 窗里一条不属于立绘的垂直亮线。主界面 fullUv 恰 [0,1]
            // 永不越界，看不到这条带——两前端对同一纹理的唯一差异（evidence 2026-12-11）。
            // 外圈恒透明后 clamp 只会拉伸透明：letterbox 回归「应当是空的」本意。
            //
            // perf: buffer-reuse——清零改在 [pixelsBuf] 这份拷贝上做、不动源数组：
            // 源数组是共享帧缓冲（同帧去重时两窗拿同一块），就地清零会与主界面
            // 并发上传竞态（主界面可能上传到已清外圈的版本，边缘留透明边）。
            zeroTransparentEdgeBuf(pixelsBuf, PetRenderBackend.frameWidth, PetRenderBackend.frameHeight, edgeMargin)
        }
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
            PetRenderBackend.frameWidth, PetRenderBackend.frameHeight, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixelsBuf,
        )
    }

    internal companion object {
        /** 悬浮窗上传前清零的外圈宽度（px）。覆盖动画贴边，使 CLAMP_TO_EDGE 只拉伸透明。 */
        const val OVERLAY_EDGE_TRANSPARENT_MARGIN = 4

        /**
         * 把 RGBA 缓冲四边各 [margin] 行/列原地清零（overlay-stray-line）。
         * 语义 = 「离屏内容四周恒有一圈透明安全边」：悬浮窗 windowUv 落在纹理 [0,1] 之外的
         * 越界带因此永远 clamp 到透明，而不是把贴边行的颜色钉满整条带。
         * 内部测试用（验证「边缘清零、中心不动」的不变量）。
         */
        internal fun zeroTransparentEdge(pixels: ByteArray, w: Int, h: Int, margin: Int) {
            require(pixels.size == w * h * 4) { "frame size ${pixels.size} != ${w * h * 4}" }
            val m = margin.coerceAtMost((minOf(w, h) - 1) / 2) // 至少留 1 行/列中心不被清
            // 上、下 m 行整行清零
            for (y in 0 until m) {
                java.util.Arrays.fill(pixels, y * w * 4, (y + 1) * w * 4, 0.toByte())
                java.util.Arrays.fill(pixels, (h - 1 - y) * w * 4, (h - y) * w * 4, 0.toByte())
            }
            // 左、右 m 列逐行清零（上下行区已清，从 m 到 h-m）
            for (y in m until h - m) {
                val row = y * w * 4
                java.util.Arrays.fill(pixels, row, row + m * 4, 0.toByte())
                java.util.Arrays.fill(pixels, row + (w - m) * 4, row + w * 4, 0.toByte())
            }
        }

        /** [zeroTransparentEdgeBuf] 用的零块（只读，跨线程共享安全）。 */
        private val edgeZeroChunk = ByteArray(8192)

        /**
         * [zeroTransparentEdge] 的 ByteBuffer 版：在**已拷贝好**的缓冲里清外圈，
         * 不改源 ByteArray。perf: buffer-reuse——源数组是共享帧缓冲（同帧去重时
         * 两窗拿同一块），就地改会与另一窗的并发上传竞态。调用前缓冲须已
         * position(0) 且装好整帧；调用后恢复 position(0) 供 glTexImage2D 读取。
         */
        internal fun zeroTransparentEdgeBuf(buf: java.nio.ByteBuffer, w: Int, h: Int, margin: Int) {
            require(buf.remaining() >= w * h * 4) { "buffer too small for ${w}x${h}" }
            val m = margin.coerceAtMost((minOf(w, h) - 1) / 2) // 至少留 1 行/列中心不被清
            fun zeroSeg(offset: Int, len: Int) {
                buf.position(offset)
                var left = len
                while (left > 0) {
                    val n = minOf(left, edgeZeroChunk.size)
                    buf.put(edgeZeroChunk, 0, n)
                    left -= n
                }
            }
            // 上、下 m 行整行清零
            for (y in 0 until m) {
                zeroSeg(y * w * 4, w * 4)
                zeroSeg((h - 1 - y) * w * 4, w * 4)
            }
            // 左、右 m 列逐行清零（上下行区已清，从 m 到 h-m）
            for (y in m until h - m) {
                val row = y * w * 4
                zeroSeg(row, m * 4)
                zeroSeg(row + (w - m) * 4, m * 4)
            }
            buf.position(0)
        }
    }

    /** GL 线程：上下文销毁前释放纹理（经 queueEvent 入队）。 */
    fun release() {
        if (textureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            textureId = 0
        }
        sprite = null
        shader = null
    }
}
