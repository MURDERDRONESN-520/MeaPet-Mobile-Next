/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 * Copyright (c) 2026 白喵喵喵喵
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

import java.util.Properties
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Date
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.OutputDirectory

/** 构建可追溯：取 git 短哈希；无 git/无 .git 时兜底 "nogit"（CI、源码包也能构建）。 */
fun gitCommitShort(): String = try {
    // 直接读 .git/HEAD 与 ref 文件，不在配置阶段启动外部进程（Gradle 配置缓存要求）。
    val head = rootProject.file(".git/HEAD").takeIf { it.exists() }
        ?.readText()?.trim() ?: return "nogit"
    val refPath = head.removePrefix("ref:").trim()
    val hash = if (refPath.isEmpty()) head // detached HEAD：HEAD 本身就是哈希
    else rootProject.file(".git/$refPath").takeIf { it.exists() }
        ?.readText()?.trim() ?: return "nogit"
    hash.take(7).ifBlank { "nogit" }
} catch (_: Exception) {
    "nogit"
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.detekt)
}

// 从 local.properties 读取独特性标识信息，与代码隔离。
// 必须按 UTF-8 读取：Properties.load(InputStream) 固定按 ISO-8859-1 解码，
// 文件中含中文（如证书路径）时会被解成乱码，导致 key 读不到（本地构建曾因此静默跳过 release 签名）。
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.reader(Charsets.UTF_8).use { load(it) }
    }
}
// 开发者标识 / 仓库地址 / 交流群链接（开源分叉时按需替换）
val devName: String = localProperties.getProperty("app.devName", "") ?: ""
val gitRepoUrl: String = localProperties.getProperty("app.gitRepoUrl", "") ?: ""
val qqGroupUrl: String = localProperties.getProperty("app.qqGroupUrl", "") ?: ""
val contactEmail: String = localProperties.getProperty("app.contactEmail", "") ?: ""
val authorPhone: String = localProperties.getProperty("app.authorPhone", "") ?: ""
val authorBilibiliUrl: String = localProperties.getProperty("app.authorBilibiliUrl", "") ?: ""
// TTS 模型下载地址（开源分叉时按需替换；缺省为空表示未配置，设置里下载入口将提示）
val ttsModelBaseUrl: String = localProperties.getProperty("app.ttsModelBaseUrl", "") ?: ""

// 打包的原生库 ABI 过滤：gradle -PappAbi=v7a|v8a|both（缺省 both = v8a + v7a）。
// 供 tools/build-release.* 依次产出分 ABI 的 release APK；v7a/v8a 各自只带对应 so。
val appAbi: String = (project.findProperty("appAbi") as String?) ?: "both"

// ── Release 签名 ──
// 证书信息优先读环境变量，其次读根目录 keystore.properties（gitignored，模板见 keystore.properties.example）。
// 四者齐备且 keystore 文件存在时才给 release 配置签名；否则保持未签名（无证书也能 assembleRelease）。
// 同 local.properties：必须按 UTF-8 读取，否则证书路径中的中文会乱码 → 误判为未配置 → 静默产出 unsigned。
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        file.reader(Charsets.UTF_8).use { load(it) }
    }
}
fun signingValue(envKey: String, propKey: String): String? =
    System.getenv(envKey) ?: keystoreProperties.getProperty(propKey)
val releaseStoreFile: File? = signingValue("KEYSTORE_STORE_FILE", "storeFile")?.let { path ->
    File(path).let { if (it.isAbsolute) it else rootProject.file(path) }
}
val releaseStorePassword: String? = signingValue("KEYSTORE_STORE_PASSWORD", "storePassword")
val releaseKeyAlias: String? = signingValue("KEYSTORE_KEY_ALIAS", "keyAlias")
val releaseKeyPassword: String? = signingValue("KEYSTORE_KEY_PASSWORD", "keyPassword")
val canSignRelease: Boolean =
    releaseStoreFile != null && releaseStoreFile!!.isFile &&
        !releaseStorePassword.isNullOrEmpty() &&
        !releaseKeyAlias.isNullOrEmpty() &&
        !releaseKeyPassword.isNullOrEmpty()

// 「关于 → 开源许可」要在应用里读到许可证与 NOTICE 全文。文本只有一份真值——仓库里那几个文件；
// 打包时原样复制进一个生成的 assets 目录，而不是往 src/main/assets 里手抄一份副本：
// 手抄的那份改了根文件不会跟着改，用户在应用里读到的许可条款就成了过期文本（比没有更难堪）。
// 双许可证：根目录 LICENSE 是 Apache-2.0 全文（给工具识别用），仓库里还有 192 个 MIT 文件编进 APK，
// MIT 要求许可声明随副本分发——所以 LICENSES/ 两份全文都必须进包，不能只打根 LICENSE。
val copyLegalDocs = tasks.register<LegalDocsTask>("copyLegalDocs") {
    description = "把仓库根的 LICENSE / LICENSES/ / NOTICE.md 原样打进 assets/legal/"
    outputDir.set(layout.buildDirectory.dir("generated/legalAssets"))
    into(outputDir)
    from(rootProject.file("LICENSE")) { into("legal") }
    from(rootProject.file("LICENSES")) { into("legal/LICENSES") }
    from(rootProject.file("NOTICE.md")) { into("legal") }
    duplicatesStrategy = DuplicatesStrategy.FAIL
}

androidComponents {
    onVariants(selector().all()) { variant ->
        // AGP 9 的写法：生成的 assets 目录必须走 Sources 接口注册，
        // 直接 assets.srcDir(Provider) 会被拒（它无法替你带上任务依赖，构建会静默少文件）。
        // 这条调用同时把 copyLegalDocs 挂成 mergeAssets 的前置，所以不需要再手写 dependsOn。
        variant.sources.assets?.addGeneratedSourceDirectory(copyLegalDocs, LegalDocsTask::outputDir)
    }
}

android {

    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = releaseStoreFile!!
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    namespace = "com.meapet.mobile"
    // AGP 默认要 NDK 28.2.13676358，本机（及 Ayagami 的 .cargo/config.toml linker）装的是 29.0.14206865。
    // 不声明时 stripDebugDebugSymbols 找不到 strip 工具，.so 原样进包（apk-size-trim，人裁 2026-12-12）。
    ndkVersion = "29.0.14206865"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.meapet.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 27
        versionName = "1.10.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // 按 -PappAbi 过滤原生库（v7a / v8a / both），供分 ABI 构建；注释见文件顶 appAbi
            abiFilters += when (appAbi) {
                "v7a" -> listOf("armeabi-v7a")
                "v8a" -> listOf("arm64-v8a")
                else -> listOf("arm64-v8a", "armeabi-v7a")
            }
        }

        // 独特性标识信息通过 BuildConfig 注入，源码中不硬编码
        buildConfigField("String", "DEV_NAME", "\"$devName\"")
        buildConfigField("String", "GIT_REPO_URL", "\"$gitRepoUrl\"")
        buildConfigField("String", "QQ_GROUP_URL", "\"$qqGroupUrl\"")
        buildConfigField("String", "CONTACT_EMAIL", "\"$contactEmail\"")
        buildConfigField("String", "AUTHOR_PHONE", "\"$authorPhone\"")
        buildConfigField("String", "AUTHOR_BILIBILI_URL", "\"$authorBilibiliUrl\"")
        buildConfigField("String", "TTS_MODEL_BASE_URL", "\"$ttsModelBaseUrl\"")

        // 构建可追溯（llz 316a604）：版本号对应唯一提交 + release 构建时间。
        buildConfigField("String", "GIT_COMMIT_SHORT", "\"${gitCommitShort()}\"")
        // 真实构建时间只在 release 注入；debug/测试版固定 "dev"（llz 15233b0 口径）
        val isReleaseTask = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
        val buildTime = if (isReleaseTask) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date()) else "dev"
        buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
    }

    buildTypes {
        debug {
            // 人测装机与 release 同证书：免卸载直覆盖装，debug 与 release 可互换。
            // 证书不齐时缺省（debug keystore），不阻塞构建。
            if (canSignRelease) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            // 开启 R8（代码收缩/混淆 + 资源收缩）；keep 规则见 proguard-rules.pro
            optimization {
                enable = true
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 证书齐备（keystore.properties / 环境变量）时签名，否则保持未签名
            if (canSignRelease) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // ONNX Runtime 原生库（libonnxruntime.so）随 AAR 打包进 APK，由上方 abiFilters
    // 限制为仅 arm64-v8a / armeabi-v7a 两份；ONNX 模型仍走运行时下载 / 本地导入。
    // OpenJTalk 词典/触摸语音等 assets 需禁压缩（否则 aapt 压缩后某些读取路径会失败：
    // 词典走文件直读；voice/*.ogg 走 AssetManager.openFd，压缩过的 asset 不能 openFd）
    androidResources {
        // AGP 9 把 aaptOptions 升成编译错误级废弃，这里的 noCompress 是它的替代品
        noCompress("bin", "dic", "txt", "ogg")
    }
    // sherpa-onnx AAR 内嵌 4 个 .so（jni / c-api / cxx-api / onnxruntime），由上方 abiFilters
    // 限制为仅 arm64-v8a / armeabi-v7a 两个 ABI。
    //
    // 剔除 c-api / cxx-api 两个 .so：该 AAR 的 Kotlin API 只 System.loadLibrary("sherpa-onnx-jni")，
    // jni.so 已静态链接 C/C++ API（DT_NEEDED 仅 libonnxruntime/liblog/libm/libdl），
    // c-api 只被 cxx-api 依赖，二者在 App 里没有任何加载路径，v8a+v7a 合计省约 7.6MB。
    packaging {
        jniLibs {
            excludes += listOf(
                "**/libsherpa-onnx-c-api.so",
                "**/libsherpa-onnx-cxx-api.so",
            )
            // 本 AAR 与 sherpa AAR 各内嵌一份 libonnxruntime.so：前者供识屏 OCR/VLM 的
            // Java 推理 API，后者是 TTS JNI 的 DT_NEEDED。ORT C API 只增不删，两份任取其一
            // 都能同时喂饱两边；真机两路都要点一遍（待实测项，见池项 merge-llz-upstream）。
            pickFirsts += "**/libonnxruntime.so"
        }
    }
    lint {
        // 存量问题先快照，CI 只拦截新增问题；清理后删除对应 baseline 条目。
        baseline = file("lint-baseline.xml")
        abortOnError = true
    }
    testOptions {
        unitTests {
            // JVM 单测中 android.util.Log 等桩方法返回默认值而非抛异常
            isReturnDefaultValues = true
            // Compose UI 测试（createComposeRule）需要 Robolectric 读真 manifest 才能
            // launch ui-test-manifest 注入的 ComponentActivity；不开则报
            // "Unable to resolve activity … org.robolectric.default"（2026-12-17 实测）。
            isIncludeAndroidResources = true
        }
    }
}

// Kotlin JVM target 显式对齐 Java 11（与上方 compileOptions 保持一致，
// 防止依赖某侧默认值漂移导致 bytecode 版本不一致）
kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11
    }
}

detekt {
    source.setFrom(
        "src/main/java", "src/main/kotlin",
        "src/debug/java", "src/debug/kotlin",
        "src/test/java", "src/test/kotlin",
        "src/androidTest/java", "src/androidTest/kotlin",
    )
    config.setFrom(rootProject.files("config/detekt/detekt.yml"))
    baseline = rootProject.file("config/detekt/baseline.xml")
    buildUponDefaultConfig = false
    allRules = false
    parallel = true
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "11"
    reports {
        html.required.set(true)
        xml.required.set(true)
        sarif.required.set(true)
        md.required.set(true)
    }
}

tasks.withType<io.gitlab.arturbosch.detekt.DetektCreateBaselineTask>().configureEach {
    jvmTarget = "11"
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    // MD3 expressive 花朵变形加载动画（fast-launch-splash）
    implementation(libs.androidx.graphics.shapes)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)


    // Markwon：AI 回复 Markdown 渲染（代码块/公式/表格/删除线/链接）
    implementation(libs.markwon.core)
    implementation(libs.markwon.ext.latex)
    implementation(libs.markwon.ext.strikethrough)
    implementation(libs.markwon.table)
    implementation(libs.markwon.linkify)
    implementation(libs.markwon.inline.parser)

    // Ktor Client (for OpenAI client)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    // OkHttp 引擎：内置 Happy Eyeballs，IPv6 不通时快速回退 IPv4（CIO 会卡在 IPv6 超时）
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.client.logging)
    // MCP 官方 Kotlin SDK（客户端 + Streamable HTTP transport；Ktor 引擎复用上面的 OkHttp）
    implementation(libs.mcp.kotlin.sdk.client)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // Kotlinx Serialization (for OpenAI client)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // zip4j：数据导出/导入整包 AES-256（父案 app-data-export 00:35 封形 A）
    implementation(libs.zip4j)

    // 多格式压缩包导入（rar/tar/gz/7z）：统一读口在 core/ArchiveStream.kt
    implementation(libs.commons.compress)
    implementation(libs.junrar)
    // xz：commons-compress 的 optional 依赖（Gradle 不传递解析），7z 默认 LZMA2 压缩、
    // 读写都要它——不显式声明则 7z 一碰就 NoClassDefFoundError（2026-12-26 真机+CI 双证）。
    // 纯 Java 无 native，arm 全系可用。
    implementation(libs.xz)

    // Room + SQLCipher：存储迁移底座（sqlite-storage-migration 第一刀，会话库）。
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.sqlcipher.android)
    kspAndroidTest(libs.androidx.room.compiler)

    // 待测 3：Robolectric 下 Room DAO 单测可行性（JVM 测试路径选型）
    testImplementation(libs.androidx.room.runtime)
    testImplementation(libs.androidx.room.ktx)
    kspTest(libs.androidx.room.compiler)
    testImplementation(libs.robolectric)

    // 识屏 OCR/VLM：ONNX Runtime Java 推理 API（libonnxruntime.so 与 sherpa AAR 内嵌副本
    // 重复，packaging.jniLibs.pickFirsts 收编为一份——llz 侧无识屏栈所以能整根删，我们删不得）
    implementation(libs.onnxruntime.android)

    // 本地 TTS：sherpa-onnx AAR（内含 JNI + libonnxruntime.so，仅 v8a/v7a 会被 abiFilters 打包进 APK；
    // 模型仍走运行时下载，见 TtsModelManager）。
    implementation(libs.sherpa.onnx)

    // rssparser（daily-opening-story RSS 输入源，人裁 2026-12-02 选型 prof18/RSS-Parser 6.1.1）：
    // 6.1.1 的 okhttp 4.12.0/coroutines 与现依赖树零冲突（探针实测）；最新 6.2.0 升 okhttp 5.x 冲突，锁 6.1.1。
    implementation(libs.rssparser)

    // Media3（music-player）：正证读数到手（2026-12-22）、提案已 promote，依赖从 debugImplementation 转正。
    // exoplayer = 播放内核；ui-compose-material3 = 下区接官方槽位（人裁 2026-12-21 15:16:43，不自己画控件）；
    // session = 锁屏/通知栏播控的 MediaSession（12-04 裁「并入现有前台服务」那条通知，不建 MediaSessionService）。
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui.compose.material3)
    implementation(libs.media3.session)

    testImplementation(libs.junit)
    // blocked-when-scroll-blackhole：灰区「滚得动 / 点不动」是 UI 交互契约，JVM 侧钉
    // （Robolectric + Compose UI test），不依赖真机；真机读数另见状态根 evidence。
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // 测试所需
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockito.kotlin)
}
/**
 * 带 `@OutputDirectory` 的 Copy 任务。
 *
 * AGP 的 `addGeneratedSourceDirectory` 只认返回 `DirectoryProperty` 的产物访问器
 * （签名实测自 gradle-api：`Function1<TASK, DirectoryProperty>`），
 * 内置 `Copy` 暴露的是 `destinationDir: File`，套不上，所以包一层。
 */
abstract class LegalDocsTask : Copy() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty
}

// Gradle 默认只在控制台打异常首行（连 message 都不带），cause 链全被吞——
// ArchiveStreamTest 排查时塞进 AssertionError 消息的 DIAG 就是这么丢的（2026-12-26）。
// FULL 格式把完整栈+消息打出来，测试失败一眼见根因。
tasks.withType<Test>().configureEach {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showCauses = true
    }
}
