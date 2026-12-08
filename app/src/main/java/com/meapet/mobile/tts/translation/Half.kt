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

package com.meapet.mobile.tts.translation

/**
 * IEEE-754 half（float16）与 float 的位级转换（纯 Kotlin，无依赖）。
 * ORT Java API 用 Short 位模式表示 float16 tensor。
 */
internal object Half {
    fun toHalf(value: Float): Short {
        val bits = java.lang.Float.floatToIntBits(value)
        val sign = (bits ushr 16) and 0x8000
        var exp = ((bits ushr 23) and 0xFF) - 127 + 15
        var mant = bits and 0x7FFFFF
        if (exp <= 0) {
            if (exp < -10) return sign.toShort()
            mant = mant or 0x800000
            var shift = 14 - exp
            mant = (mant ushr shift)
            // round-to-nearest-even（简化：加半 ULP）
            val rounding = (0x800000 ushr (shift - 1)) and mant
            if (rounding != 0) mant++
            return (sign or (mant ushr 13)).toShort()
        }
        if (exp >= 31) return (sign or 0x7C00).toShort()
        // round-to-nearest-even
        val rounding = 0x1000 + ((mant ushr 13) and 1)
        mant += rounding
        if ((mant and 0x800000) != 0) { mant = 0; exp++ }
        return (sign or (exp shl 10) or (mant ushr 13)).toShort()
    }

    fun fromHalf(h: Short): Float {
        val bits = h.toInt() and 0xFFFF
        val sign = (bits and 0x8000) shl 16
        val exp = (bits ushr 10) and 0x1F
        val mant = bits and 0x3FF
        if (exp == 0) {
            if (mant == 0) return java.lang.Float.intBitsToFloat(sign)
            var m = mant
            var e = -14
            while ((m and 0x400) == 0) { m = m shl 1; e-- }
            m = m and 0x3FF
            return java.lang.Float.intBitsToFloat(sign or ((e + 127) shl 23) or (m shl 13))
        }
        if (exp == 31) return java.lang.Float.intBitsToFloat(sign or 0x7F800000 or (mant shl 13))
        return java.lang.Float.intBitsToFloat(sign or ((exp - 15 + 127) shl 23) or (mant shl 13))
    }
}
