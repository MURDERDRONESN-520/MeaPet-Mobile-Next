# ─────────────────────────────────────────────────────────
#  MeaPet Release 混淆规则（R8）
#  保留反射 / 序列化 / native 依赖，防止 Release 构建运行时崩溃
# ─────────────────────────────────────────────────────────

# ── Live2D Cubism SDK ──────────────────────────────────
# 模型 JSON / moc 解析、native 方法加载依赖反射与类名，禁止混淆移除
-keep class com.live2d.sdk.cubism.** { *; }
-dontwarn com.live2d.sdk.cubism.**

# ── ONNX Runtime ───────────────────────────────────────
# 开源应用，宽保留省心：整个 ONNX Runtime Java 层（被 JNI native 回调）不混淆不裁剪，
# 避免 R8 干掉反射/JNI 入口导致语音合成崩溃
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# ── TTS 语音包 ─────────────────────────────────────────
# 自有 TTS 代码宽保留：G2P / ONNX 引擎 / 播放器 / 模型管理，与 native 层和文件路径交互多，
# 保留全量避免混淆引入隐性问题
-keep class com.meapet.mobile.tts.** { *; }
-dontwarn com.meapet.mobile.tts.**

# native 方法一律保留（ONNX / Live2D 等含 native 声明的类）
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# ── kotlinx.serialization ──────────────────────────────
# @Serializable 数据类的字段名即序列化名（JSON key），禁止改名；
# 生成的 serializer 伴生类需保留
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepclassmembers @kotlinx.serialization.Serializable class * { *; }
-keep class *$serializer { *; }

# ── 通用反射 / 调试信息 ────────────────────────────────
# 保留行号便于崩溃栈还原；保留运行时注解（序列化依赖）
-keepattributes SourceFile, LineNumberTable
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
