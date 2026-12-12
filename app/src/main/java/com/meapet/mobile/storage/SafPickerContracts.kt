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

package com.meapet.mobile.storage

import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts

/**
 * 带 `CATEGORY_OPENABLE` 的 SAF 契约（saf-picker-openable，人裁 2026-12-10）。
 *
 * 为什么要自己补这一格：androidx 的 `ActivityResultContracts.OpenDocument` /
 * `CreateDocument` 构造的 intent **不带** category（javap 反编译我方实际解析到的
 * activity-1.8.2 取证，见 evidence/built-in-file-picker/2026-12-10-openable-missing-static.md），
 * 而 AOSP DocumentsUI 的 `picker.PickActivity` 是按
 * `OPEN_DOCUMENT` + `DEFAULT`/`OPENABLE` + 通配 MIME 注册的。filter 声明的 category 是隐式解析的
 * 硬条件——我们的 intent 与上游 filter 不同形，于是在部分厂商 ROM 上被别的注册了同一 action 的
 * 组件接走（反馈用户机上落到了 COUI 的底部面板，而同一份 APK 在澎湃上正常落到 documentsui）。
 *
 * 补它不等于"每台厂商机都回到原生 picker"：厂商可以连 category 的形状一起改。
 * 那条路是内置选择器（built-in-file-picker），不是这里。
 */
open class OpenDocumentOpenable : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).apply { addCategory(Intent.CATEGORY_OPENABLE) }
}

/** [OpenDocumentOpenable] 的写侧对应（`CreateDocument` 同样缺 category）。 */
open class CreateDocumentOpenable(mimeType: String) : ActivityResultContracts.CreateDocument(mimeType) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).apply { addCategory(Intent.CATEGORY_OPENABLE) }
}

/**
 * AOSP 原生选择器（DocumentsUI）的包名。它是 AOSP 自己的包名，不是某家厂商的私有包名——
 * 逐厂商包名候选表那条口径仍然成立，这里只可能点这一个名。
 */
const val DOCUMENTS_UI_PACKAGE = "com.android.documentsui"

/**
 * 把读侧请求直接递交给 [DOCUMENTS_UI_PACKAGE]（人裁 2026-12-12，测试员给出的方法）。
 *
 * 与 [OpenDocumentOpenable] 的差别只有一条：`setPackage`。category 与 MIME 沿用同一条形状
 * （上游 `picker.PickActivity` 的 filter 就带 OPENABLE，点名之后 category 仍是匹配条件）。
 *
 * **这条已被测试员实测证伪过**（他原话：「仍然会调用到厂商选择器」）。点名只改了
 * 「怎么指定」，没有去掉「请求要经过那层可被厂商替换的组件」这个依赖：厂商可以保留同名包换实现，
 * 也可以把 `OPEN_DOCUMENT` 的解析整个接管走——两种情况下这里抛 `ActivityNotFoundException`，
 * 由宿主 FilePickerHost 退到不带点名的下一层。取入的理由是人裁，不是它被证明有效。
 */
class OpenDocumentInDocumentsUi : OpenDocumentOpenable() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).setPackage(DOCUMENTS_UI_PACKAGE)
}

/** 写侧对应（导出聊天 / 导出备份包那三处）。 */
class CreateDocumentInDocumentsUi(mimeType: String) : CreateDocumentOpenable(mimeType) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).setPackage(DOCUMENTS_UI_PACKAGE)
}
