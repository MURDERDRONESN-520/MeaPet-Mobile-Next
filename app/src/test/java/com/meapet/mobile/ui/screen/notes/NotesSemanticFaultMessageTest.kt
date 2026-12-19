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

package com.meapet.mobile.ui.screen.notes

import com.meapet.mobile.R
import com.meapet.mobile.knowledge.SemanticSearchFault
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * notes 页语义路故障判语（sweep-http-status-kind，人裁 2026-12-19「notes 页呈现、复用现成判语」）。
 *
 * 钉的是**组句形状**：status 非空走状态码映射（429 → api_error_429）、空走 kind 判语，
 * 有详情拼 api_error_exception_fmt。判据用资源 id 而不是硬写中文（换语言不假红）。
 */
class NotesSemanticFaultMessageTest {

    private val text = { res: Int, args: Array<out Any?> ->
        if (args.isEmpty()) "«R$res»" else "«R$res»:" + args.joinToString(";")
    }

    @Test
    fun `429判语按状态码说准且带因`() {
        val msg = semanticFaultMessage(
            SemanticSearchFault(SemanticSearchFault.Kind.NETWORK, detail = "quota exceeded", status = 429),
            text,
        )
        val base = "«R${R.string.api_error_429}»"
        assertEquals(
            "429 必须说 api_error_429，且带原因行；不得说笼统的出网失败",
            "«R${R.string.api_error_exception_fmt}»:$base;quota exceeded",
            msg,
        )
    }

    @Test
    fun `传输层断走kind判语`() {
        val msg = semanticFaultMessage(
            SemanticSearchFault(SemanticSearchFault.Kind.NETWORK, detail = "connection reset"),
            text,
        )
        val base = "«R${R.string.knowledge_search_failed_network}»"
        assertEquals(
            "«R${R.string.api_error_exception_fmt}»:$base;connection reset",
            msg,
        )
    }

    @Test
    fun `详情缺席不编原因行`() {
        val msg = semanticFaultMessage(
            SemanticSearchFault(SemanticSearchFault.Kind.CONTRACT),
            text,
        )
        assertEquals("«R${R.string.knowledge_search_failed_contract}»", msg)
    }
}
