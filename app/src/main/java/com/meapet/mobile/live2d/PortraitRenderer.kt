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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.Log

/**
 * 静态立绘（PNG）渲染：把一张图按 **contain** 铺进当前 GL 表面，底部对齐、水平居中。
 *
 * 与 Live2D 共用 [Live2dSprite] + [Live2dSpriteShader]（壁纸那条通路同款），
 * 所以没有新依赖、也不碰 Cubism。图片纹理保留 alpha，主界面/悬浮窗的 blend 都是开着的。
 *
 * 线程口径与壁纸一致：主线程写 [desiredPath]，其余方法只在 GL 线程调用。
 */
class PortraitRenderer {

    /** 主线程写：要显示的图片路径；null = 不画。 */
    @Volatile
    var desiredPath: String? = null

    private var loadedPath: String? = null
    private var textureId = 0
    private var shader: Live2dSpriteShader? = null
    private var sprite: Live2dSprite? = null

    /** 图片宽高比（w/h），供悬浮窗定窗口形状；未加载时为 null。 */
    var imageAspect: Float? = null
        private set

    /**
     * 悬浮窗绝对立绘高（px）；>0 = 立绘按这个高画、中心钉表面中心、越窗被裁
     * （overlay-form-switch-and-png-path，与 Live2D fixedScale 同语义）。
     * 0 = 按 contain 随窗（主界面默认，也是悬浮窗没定过立绘高时的兜底）。GL 线程读，服务投。
     */
    @Volatile
    var overlayFixedHeightPx: Float = 0f

    /** 是否套用户摆位。悬浮窗置 false——摆位不管悬浮窗（2026-11-02 裁），悬浮窗定位靠拖窗。 */
    @Volatile
    var applyPlacement: Boolean = true

    /** 纹理上传前的最长边上限：再大的图在手机上也没意义，只吃显存。 */
    private val maxEdge = 2048

    /** GL 上下文重建 / 切走形象时调用（GL 线程）。 */
    fun reset() {
        if (textureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            textureId = 0
        }
        sprite = null
        shader?.close()
        shader = null
        loadedPath = null
        imageAspect = null
    }

    /** 每帧调用（GL 线程）。[w]/[h] 是当前表面尺寸。 */
    fun onFrame(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val path = desiredPath ?: return
        if (path != loadedPath) {
            loadedPath = path
            if (textureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                textureId = 0
            }
            load(path)
        }
        if (textureId == 0) return
        drawContain(w, h)
    }

    private fun load(path: String) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            Log.e(TAG, "立绘解码失败：$path")
            return
        }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val bmp = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: run { Log.e(TAG, "立绘读不出像素：$path"); return }

        val decoded = if (maxOf(bmp.width, bmp.height) > maxEdge) {
            val ratio = maxEdge.toFloat() / maxOf(bmp.width, bmp.height)
            Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
                .also { if (it !== bmp) bmp.recycle() }
        } else bmp

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, decoded, 0)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        textureId = ids[0]
        imageAspect = decoded.width.toFloat() / decoded.height.toFloat()
        Log.i(TAG, "立绘已上纹理：${decoded.width}x${decoded.height}（$path）")
        decoded.recycle()
    }

    private fun drawContain(w: Int, h: Int) {
        val a = imageAspect ?: return
        val sh = shader ?: Live2dSpriteShader().also { shader = it }
        // 必须显式绑定：Shader 只在创建时 useProgram 一次，之后 GL 当前程序可能是 Cubism 的
        GLES20.glUseProgram(sh.programId)
        val sp = sprite ?: Live2dSprite(0f, 0f, 0f, 0f, 0, sh.programId).also { sprite = it }

        // 悬浮窗固定高路（overlayFixedHeightPx > 0，overlay-form-switch-and-png-path）：
        // 绝对高 + 中心钉表面中心，矩形可越窗、越出部分被 GL 裁（与 Live2D fixedScale 同语义）。
        // 这一路不经过 containRect、也不套摆位——摆位不管悬浮窗（2026-11-02 裁），窗定位靠拖。
        if (overlayFixedHeightPx > 0f) {
            val r = PortraitFit.overlayRect(w, h, a, overlayFixedHeightPx)
            sp.resize(
                (r.left + r.right) * 0.5f,
                h - (r.top + r.bottom) * 0.5f,
                r.right - r.left,
                r.bottom - r.top,
            )
            sp.setColor(1f, 1f, 1f, 1f)
            sp.setWindowSize(w, h)
            sp.renderImmediate(textureId, UV_BITMAP)
            return
        }
        // 随窗路（主界面，以及悬浮窗没定过立绘高时的兜底）：与命中判定共用同一份几何——
        // 先 contain 出基准框，再套用户摆位（PortraitFit）。两边必须同进同退，
        // 否则一进调位态就变成"点得到、画不动"。
        //
        // 唯一的例外是每形象基准校准（pet-hitbox-debt）：它**只加在命中侧**
        // （`Live2dDelegate.baseRect()` 套 `PortraitFit.calibrate`），这里故意不套——
        // 校准的定义是"把可点区域挪去贴角色"，画面里这张图该居中还是居中。
        // 所以这张图与命中框的相对位置会随校准改变，而绝对位置只由全局摆位管。
        // applyPlacement 在悬浮窗恒 false，它守的是开窗头几帧：服务的首个 pushDrawTarget
        // 还没投到、pngArtPx 仍 0 时，PNG 会短暂落这条 contain 路——不许把主界面摆位闪进悬浮窗。
        val base = PortraitFit.containRect(w, h, a)
        val placed = if (applyPlacement) PortraitFit.place(base, w, h, PetPlacement.placement()) else base
        val targetW = placed.right - placed.left
        val targetH = placed.bottom - placed.top
        // sprite 的 y 轴向上为正、y=0 是屏幕底，所以这里要给的是"矩形中心离屏幕底多远"。
        // 不写死 targetH*0.5f：摆位之后矩形底边不一定还在屏幕底上。
        val cx = (placed.left + placed.right) * 0.5f
        val cy = h - (placed.top + placed.bottom) * 0.5f
        sp.resize(cx, cy, targetW, targetH)
        sp.setColor(1f, 1f, 1f, 1f)
        sp.setWindowSize(w, h)
        sp.renderImmediate(textureId, UV_BITMAP)
    }

    private companion object {
        const val TAG = "PortraitRenderer"

        /** Bitmap 纹理：顶行 v=0、底行 v=1（与壁纸同一套约定）。 */
        val UV_BITMAP = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 1f, 1f)
    }
}
