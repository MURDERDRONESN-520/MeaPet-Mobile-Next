/*
 * Copyright (c) 2026 llz121517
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

package com.meapet.mobile.core

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.util.Log

/**
 * 应用级生命周期管理器。
 */
class LifecycleManager(
    /** 注意：参数名不能叫 onTrimMemory，会和 override 方法冲突导致无限递归！ */
    private val trimMemoryCallback: (level: Int) -> Unit = {}
) : ComponentCallbacks2 {

    companion object {
        private const val TAG = "LifecycleManager"
    }

    override fun onTrimMemory(level: Int) {
        try {
            Log.d(TAG, "onTrimMemory level=$level")
            trimMemoryCallback(level)
        } catch (e: Exception) {
            Log.e(TAG, "onTrimMemory error: ${e.message}")
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {}

    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        try {
            Log.w(TAG, "系统低内存通知")
            trimMemoryCallback(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        } catch (e: Exception) {
            Log.e(TAG, "onLowMemory error: ${e.message}")
        }
    }
}
