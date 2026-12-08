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

import android.opengl.GLES20
import android.util.Log

/**
 * 设备侧的 GL 能力读数。只在**有 GL 上下文的那条线程**上取一次，之后当只读值用。
 *
 * 存在的理由：导入降采样要知道"这台机器的单张纹理上限"，而导入发生在非 GL 线程，
 * 拿不到上下文。所以由渲染器建上下文时读出来放这儿，导入侧只读缓存。
 *
 * 读不到时保持 [UNKNOWN]（0），调用方自己决定保守值——**不要**在这里编一个"通用上限"当默认，
 * 那等于把猜测伪装成设备自述。
 */
object PetGlLimits {
    const val UNKNOWN = 0
    private const val TAG = "PetGlLimits"

    @Volatile
    var maxTextureSize: Int = UNKNOWN
        private set

    /** 在 GL 线程调用。重复调用无副作用（同值幂等）。 */
    fun readFromContext() {
        val buf = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, buf, 0)
        if (buf[0] > 0) {
            maxTextureSize = buf[0]
            Log.i(TAG, "设备单张纹理上限 = ${buf[0]}px")
        } else {
            Log.w(TAG, "GL_MAX_TEXTURE_SIZE 读到 ${buf[0]}，导入侧将退回保守天花板")
        }
    }
}
