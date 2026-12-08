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

package com.meapet.mobile.security

import java.io.File

/** 库级形态转换接缝：真实现走 SQLCipher（db 包 SqlCipherDbRekeyConverter），JVM 测试注入假档。 */
interface DbRekeyConverter {
    /**
     * 单库双向转换：启用方向 blob 先 get-or-create（钥在场才开工），还原方向读既有 blob。
     * 返回时盘上 dbFile 已是目标形态、blob 已按方向落档/清除；失败如实抛（tmp 清理、旧库原样）。
     */
    fun convert(dbFile: File, keyFile: File, toCipher: Boolean)
}

/**
 * 库连接排空接缝：转换独占窗口。实现方拿住该库所属 store 的互斥、关连接、跑 [quiesced]
 * 的 block，期间该库的一切读写被挡在锁外——文件手术没有并发观察者。
 * 块固定返回 Unit：转换器与作废前置都不产出值（Kotlin 的 fun interface 不收泛型方法）。
 */
fun interface DbRekeyGate {
    suspend fun quiesced(dbFile: File, block: suspend () -> Unit)
}
