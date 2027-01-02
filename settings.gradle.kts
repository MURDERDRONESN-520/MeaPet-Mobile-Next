/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

import java.io.File

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Maven Central 的公共镜像（兜底）：GitHub runner 的出口 IP 常被 Central 限流
        // （2026-12-26 拉 org.tukaani:xz 吃 429，整轮 Build 挂）。Central 命中不了的
        // 模块才会问到这儿；制品与 Central 同源，校验和一致。
        maven("https://maven.aliyun.com/repository/public")
        // sherpa-onnx Android AAR（含 JNI + libonnxruntime.so），仅这些 group 走 JitPack，避免拖慢其它依赖解析。
        // v1.13.0 group 是 com.github.k2-fsa（ORT 1.24.3，与 onnxruntime-android 对齐）；
        // v2.x group 是 com.github.k2-fsa.sherpa-onnx（ORT 1.28.2）。
        // Stellar-API（Shizuku 平替特权框架）也走 JitPack：聚合 POM 的 group 是
        // com.github.roro2239，其四个子模块（api/aidl/provider/shared）的 group 是
        // com.github.roro2239.Stellar-API——两个都要列，缺一个就解析不到。
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.k2-fsa.sherpa-onnx")
                includeGroup("com.github.k2-fsa")
                includeGroup("com.github.roro2239")
                includeGroup("com.github.roro2239.Stellar-API")
            }
        }
    }
}

rootProject.name = "MeaPet"
include(":app")

// 收口 Room 编译器（KSP 处理器）的 sqlite-jdbc native 提取目录。
// 泄漏链实测（2026-12-13）：room-compiler 2.8.5 → org.xerial:sqlite-jdbc 3.41.2.2（runtime），
// 它把 native 提取成 /tmp/sqlite-<ver>-<uuid>-libsqlitejdbc.so + .lck，清理只挂 deleteOnExit；
// Gradle daemon 常驻不退，系统 /tmp 只增不减（仅 :app:kspDebugUnitTestKotlin --rerun-tasks 即 +4 对，
// lsof 证实 .so 映射在 daemon JVM 内——本 settings 求值与 KSP 同进程，下面的 System.setProperty 可达）。
// 该属性目录必须预先存在：sqlite-jdbc 不自建目录，缺失则 native 加载直接失败（探针实测）。
// 提取件收进 build/tmp/ 后随 ./gradlew clean 回收，不再散落系统 /tmp。
val sqliteTmpDir = File(settingsDir, "build/tmp/sqlite-jdbc")
sqliteTmpDir.mkdirs()
System.setProperty("org.sqlite.tmpdir", sqliteTmpDir.absolutePath)
