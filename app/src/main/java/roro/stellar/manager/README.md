# roro.stellar.manager.*（vendor 目录，勿改包名）

本目录是 **Stellar**（https://github.com/roro2239/Stellar ，Shizuku 的深度定制分支，
MPL-2.0，另见其 LICENSES/Apache-2.0.txt）管理器里「无线调试框架」的**原样内嵌**
（用户指令 2027-01：Stellar 直接集成进应用，不依赖外部管理器 App）。

## 来源与版本
- 代码：Stellar 仓库 master 浅克隆（与 tag `v1.1(101000)` 对比：**JNI 耦合文件
  AdbPairingClient.kt / adb_pairing.cpp 两版零差异**，.so 与 Kotlin 完全匹配）。
- `libadb.so`（jniLibs/arm64-v8a、armeabi-v7a）：从官方 release `stellar-v1.1-release.apk`
  提取（SPAKE2 配对原生库，BoringSSL 已静态链接——NEEDED 仅 liblog/libm/libdl/libc，
  无需本地构建 crypto）。

## 为什么保留 `roro.stellar.manager` 包名（不改成 com.meapet.*）
1. **JNI 硬耦合**：libadb.so 的 `JNI_OnLoad` 里 `FindClass("roro/stellar/manager/adb/PairingContext")`
   + `RegisterNatives`——包名一改，FindClass 落空，`System.loadLibrary("adb")` 直接失败。
   重新编译 .so 需要 BoringSSL（NDK 不带），本地工具链走不通。
2. **零改动 vendor**：文件与上游逐字节一致，将来上游修 bug/协议变更可整目录直接覆盖升级。

## 收录与剔除
收录（协议层，自包含）：
- adb/AdbClient.kt —— ADB 客户端（CNXN/STLS/RSA 认证、shell:/root:/tcpip: 通道）
- adb/AdbMessage.kt、adb/AdbProtocol.kt —— 报文编解码与常量
- adb/AdbPairingClient.kt —— 无线调试配对（TLS + SPAKE2 + Conscrypt exportKeyingMaterial）
- adb/AdbKey.kt —— RSA 密钥对（AndroidKeyStore 加密存储 + 自签 X.509，BC 构建证书）
- adb/AdbMdns.kt —— mDNS 发现（_adb-tls-pairing._tcp / _adb-tls-connect._tcp）
- adb/AdbException.kt
- compat/BuildUtils.kt、compat/LocalNetwork.kt —— AdbClient/AdbMdns 的两个小依赖

剔除（管理器编排层，MeaPet 用不到）：
- adb/AdbPairingService.kt —— 配对前台服务 + 通知（MeaPet 用 StellarLocal 自管会话）
- adb/AdbWirelessHelper.kt —— tcpip 端口固定 / Stellar 服务端拉起编排

## 依赖（app/build.gradle.kts）
- `org.bouncycastle:bcpkix-jdk18on:1.80`（AdbKey 的 X.509 证书构建）
- `dev.rikka.hidden:stub:4.4.0`（compileOnly；AdbPairingClient 直接引用平台隐藏类
  `com.android.org.conscrypt.Conscrypt.exportKeyingMaterial`。上游管理器 targetSdk 37
  即如此直用，本应用 targetSdk 36 风险更低）

## 许可
MPL-2.0（文件级 copyleft）：原样未改动，源文件即符合「提供源码」义务；上游源码见
https://github.com/roro2239/Stellar （tag v1.1）。应用内署名见 assets/legal/NOTICE.md。