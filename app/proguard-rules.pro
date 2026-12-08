# Copyright (c) 2026 llz121517
# Copyright (c) 2026 FlexiAtom
#
# SPDX-License-Identifier: MIT
#
# Permission is hereby granted, free of charge, to any person obtaining a copy
# of this software and associated documentation files (the "Software"), to deal
# in the Software without restriction, including without limitation the rights
# to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
# copies of the Software, and to permit persons to whom the Software is
# furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all
# copies or substantial portions of the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
# IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
# FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
# LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
# OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
# SOFTWARE.

# ─────────────────────────────────────────────────────────
#  MeaPet Release 混淆规则（R8）
#  保留反射 / 序列化 / native 依赖，防止 Release 构建运行时崩溃
# ─────────────────────────────────────────────────────────

# 允许 R8 放宽被优化类的访问修饰符（配合 proguard-android-optimize.txt，
# 才能做跨包类合并 / 内联等优化；被 -keep 的类不受影响）
-allowaccessmodification

# ── Live2D Cubism SDK ──────────────────────────────────
# 模型 JSON / moc 解析、native 方法加载依赖反射与类名，禁止混淆移除
-keep class com.live2d.sdk.cubism.** { *; }
-dontwarn com.live2d.sdk.cubism.**

# ── sherpa-onnx（JNI 按注册名回调 Java/Kotlin 类，AAR 自带 proguard.txt 为空） ──
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# ── TTS 语音包 ─────────────────────────────────────────
# 自有 TTS 代码宽保留：sherpa 引擎 / 播放器 / 模型管理，与 native 层和文件路径交互多，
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
