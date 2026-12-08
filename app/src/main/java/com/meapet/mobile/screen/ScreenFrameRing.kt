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

package com.meapet.mobile.screen

/**
 * 「最近看到过的几屏」——**只在内存**的环形留存（片 7）。
 *
 * 用户裁：留存留在运存里、**不落盘**、应用被杀就丢是故意设计。因此这里：
 * - 不写任何文件（也就不用加密、不用 SAF、不进相册）；
 * - 存的是**降采样后的 JPEG 字节**（单帧几十 KB），不是 Bitmap——5 张位图会白占 20MB+；
 * - 只保留最近 [capacity] 张，超出按最旧淘汰。
 *
 * 线程安全：采集在 Default/IO 线程、读取可能在主线程，统一用一把锁。
 */
class ScreenFrameRing(val capacity: Int = DEFAULT_CAPACITY) {

    data class Frame(
        val packageName: String,
        val capturedAt: Long,
        val jpeg: ByteArray,
        val width: Int,
        val height: Int,
    )

    private val frames = ArrayDeque<Frame>(capacity)
    private val lock = Any()

    /** 记一帧，超出容量淘汰最旧的。 */
    fun push(frame: Frame) {
        synchronized(lock) {
            frames.addLast(frame)
            while (frames.size > capacity) frames.removeFirst()
        }
    }

    /** 按时间顺序（旧→新）快照。 */
    fun snapshot(): List<Frame> = synchronized(lock) { frames.toList() }

    fun size(): Int = synchronized(lock) { frames.size }

    fun clear() = synchronized(lock) { frames.clear() }

    companion object {
        const val DEFAULT_CAPACITY = 5
    }
}
