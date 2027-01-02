# 第三方声明 / Third-Party Notices

本应用（MeaPet）包含以下第三方开源组件。

## Stellar（无线调试框架，内嵌）

- 项目：https://github.com/roro2239/Stellar （Shizuku 的深度定制分支）
- 许可：Mozilla Public License 2.0（另见其仓库 LICENSES/Apache-2.0.txt）
- 形式：**源码内嵌**（非依赖库）。管理器「无线调试框架」的协议层原样收录于
  `app/src/main/java/roro/stellar/manager/`（adb/AdbClient、AdbPairingClient、AdbKey、
  AdbMdns 等，未做修改；包名保留以匹配 libadb.so 的 JNI 注册），会话编排为本站原创
  （`com.meapet.mobile.stellar.StellarLocal`）。
- 原生库：`libadb.so`（SPAKE2 配对，BoringSSL 静态链接）取自官方发布包
  `stellar-v1.1-release.apk`（tag `v1.1(101000)`），随应用分发；对应源码即上述仓库同 tag。
- 用途：应用内直接完成 ADB 无线调试配对并取得 shell（权限页「Stellar」）。
- MPL-2.0 源码义务：被收录文件保持原样、未改动，源码即本仓库内上述目录及上游仓库同 tag。

## Shizuku（可选通道）

- 项目：https://github.com/RikkaApps/Shizuku
- 许可：Apache License 2.0
- 形式：Maven 依赖（`dev.rikka.shizuku:api` / `:provider` 13.1.2）。

## BouncyCastle

- 项目：https://www.bouncycastle.org/
- 许可：MIT Family（bcpkix-jdk18on 1.80，Maven 依赖；Stellar 内嵌代码的 X.509 证书构建用）。

## rikka hidden-api stub

- 项目：https://github.com/RikkaApps/hidden-api
- 许可：Apache License 2.0
- 形式：编译期桩（`dev.rikka.hidden:stub` 4.4.0，compileOnly，不随 APK 分发）。