/*
 * Copyright (c) 2026 llz121517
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

package com.meapet.mobile.live2d

/**
 * 递归收集 assets 目录下的所有文件相对路径（目录本身不会出现在结果里）。
 *
 * 「列子项」做成参数注入而不是直接吃 [android.content.res.AssetManager]：不同 ROM 的
 * `list()` 行为不一致（目录名带不带结尾 `/`），注入后可以在 JVM 单测里把这些差异都覆盖掉，
 * 见 `Live2dAssetListTest`。
 *
 * 目录判定**不能**看名字是否以 `/` 结尾（MIUI 等 ROM 不返回尾斜杠，会把目录当文件去
 * `open()` → FileNotFoundException，子目录里的贴图/动作全部预热不到），统一用「能否列出
 * 子项」判断；拼路径前先去掉尾斜杠，避免出现 `a//b`。
 *
 * @param path 相对 assets 根的目录路径（顶层传 `""`）
 * @param listChildren 列出某路径下的直接子项；文件/不存在返回空列表
 */
internal fun collectAssetFiles(
    path: String,
    listChildren: (String) -> List<String>
): List<String> {
    val result = ArrayList<String>()
    for (name in listChildren(path)) {
        val leaf = name.trimEnd('/')
        if (leaf.isEmpty()) continue
        val child = if (path.isEmpty()) leaf else "$path/$leaf"
        if (listChildren(child).isNotEmpty()) {
            result.addAll(collectAssetFiles(child, listChildren))
        } else {
            result.add(child)
        }
    }
    return result
}
