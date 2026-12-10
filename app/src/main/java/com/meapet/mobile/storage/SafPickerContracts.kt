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
class OpenDocumentOpenable : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).apply { addCategory(Intent.CATEGORY_OPENABLE) }
}

/** [OpenDocumentOpenable] 的写侧对应（`CreateDocument` 同样缺 category）。 */
class CreateDocumentOpenable(mimeType: String) : ActivityResultContracts.CreateDocument(mimeType) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).apply { addCategory(Intent.CATEGORY_OPENABLE) }
}
