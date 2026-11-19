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
