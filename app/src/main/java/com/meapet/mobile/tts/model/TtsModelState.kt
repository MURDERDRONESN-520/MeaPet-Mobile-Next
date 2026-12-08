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

package com.meapet.mobile.tts.model

/**
 * TTS 模型（及日语词典）的下载状态机。
 *
 * - [NotDownloaded] 未下载：语音开关置灰，仅显示「下载」入口
 * - [Downloading] 下载中：[progress] 为 0f~1f 总进度
 * - [Importing] 从本地 zip 导入中（解压无逐文件进度，显示等待态）
 * - [Ready] 就绪：语音功能开放
 * - [Error] 失败：展示原因，可重试
 */
sealed interface TtsModelState {
    data object NotDownloaded : TtsModelState
    data class Downloading(val progress: Float, val currentFile: String) : TtsModelState
    data object Importing : TtsModelState
    data object Ready : TtsModelState
    data class Error(val message: String) : TtsModelState
}
