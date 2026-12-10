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
        upload(pixels)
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
     * 悬浮窗：取后端一帧 → 上传 → 铺满窗口的 quad，UV 裁出窗口覆盖的画布区域
     * （UV 数学见 OverlayContentFit.windowUv）。
     * @return 本帧是否画了模型（后端未就绪时 false）
     */
    fun renderToWindow(winW: Int, winH: Int, uv: FloatArray): Boolean {
        if (winW <= 0 || winH <= 0) return false
        val pixels = PetRenderBackend.renderFrame() ?: return false
        upload(pixels)
        drawQuad(winW, winH, uv, winW * 0.5f, winH * 0.5f, winW.toFloat(), winH.toFloat())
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

    private fun upload(pixels: ByteArray) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        pixelsBuf.clear(); pixelsBuf.put(pixels); pixelsBuf.position(0)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
            PetRenderBackend.frameWidth, PetRenderBackend.frameHeight, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixelsBuf,
        )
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
