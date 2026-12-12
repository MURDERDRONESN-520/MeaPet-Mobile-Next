# Ayagami Android JNI 桥（live2d-ayagmi-migration）

Rust cdylib：ayagami + ayagami-render + wgpu 29，替代 Live2D 官方 SDK。B 方案：wgpu 离屏渲染 → CPU RGBA → GLES 纹理上传。

## 依赖
- ayagami / ayagami-render 源码已 vendor 在 `vendor/`（MIT OR Apache-2.0，保留双许可证文件），不依赖 /tmp 或网络。
- NDK 29 + rustup targets `aarch64-linux-android` / `armv7-linux-androideabi`。
- linker 配置在 `.cargo/config.toml`。

## 重建 .so
```bash
cd tools/ayagami-android
cargo build --release --target aarch64-linux-android
cargo build --release --target armv7-linux-androideabi
cp target/aarch64-linux-android/release/libayagami_android.so ../../app/src/main/jniLibs/arm64-v8a/
cp target/armv7-linux-androideabi/release/libayagami_android.so ../../app/src/main/jniLibs/armeabi-v7a/
```
`target/` 由 .gitignore 排除，不提交构建中间产物。

## JNI 接口（AyagamiBridge）
- `smokeTest()`：wgpu device 冒烟，返回 adapter/backend。
- `loadModel(moc3, textures)`：加载模型 + 贴图。返回串含 `params=N`（模型真实参数个数）。
- `loadMotion(json)`：加载 motion3 的 Curves。
- `loadPhysics(json)`：加载 physics3 配置（衣服 / 头发 / 裙摆摆动）；必须在 `loadModel` 之后调用。
- `setParam(id, value)`：外部参数覆盖（点击/拖拽）。**模型没有该参数时返回 0**（旧实现一律返回 1，
  Kotlin 侧的"参数被拒"诊断因此永远是死的）。
- `renderFrame(timeSec, w, h) -> ByteArray`：按时间求值 pose → 物理 → 离屏渲染 → RGBA 像素。

**关键**：渲染用 `set_pose` + 不手动 drive（`prepare` 内部唯一 drive），避「双重 drive 清 updated → 帧间像素零差异」坑。

## 验证状态（2026-12-09，真机 23124RN87C / API 35 / Mali-G57 MC2）
- 交叉编译：arm64 9.1M / v7a 6.3M，JNI 符号全导出。
- smokeTest：`OK: adapter=Mali-G57 MC2 backend=Vulkan`。
- 完整链路：loadModel OK（148 ArtMesh/2 贴图）、loadMotion OK（91 曲线）、renderFrame 128×128 RGBA 65536 字节，opaque=2482/16384、帧间 diff=2188。
