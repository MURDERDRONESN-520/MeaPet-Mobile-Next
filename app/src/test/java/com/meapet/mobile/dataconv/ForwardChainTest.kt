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

package com.meapet.mobile.dataconv

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 全 app 唯一转换入口的原语行为（data-forward-conversion-module）。
 *
 * 反证行「链式模块兜住跳版」的原语部分在这里钉住：隔 ≥2 个格式版本的数据
 * 沿缺失步依次前进，中间步一个不少。
 */
class ForwardChainTest {

    /** 合成两条链：1→2 加字段，2→3 改字段值——足够把跳版与逐步走都逼出来。 */
    private val steps = listOf(
        ConversionStep(1, 2) { element -> JsonObject(element.jsonObject + mapOf("v" to JsonPrimitive(2))) },
        ConversionStep(2, 3) { element -> JsonObject(element.jsonObject + mapOf("v" to JsonPrimitive(3))) },
    )

    @Test
    fun jumpsMultipleVersionsRunningEveryMissingStep() {
        val v1 = JsonObject(mapOf("origin" to JsonPrimitive("x")))
        val out = DataConversion.forward("测试数据", steps, current = 3, version = 1, data = v1)
        assertEquals(3, out.jsonObject["v"]!!.jsonPrimitive.content.toInt(), "两步都要跑到，一步不能少")
        assertEquals("x", out.jsonObject["origin"]!!.jsonPrimitive.content, "老字段无损前进")
    }

    @Test
    fun currentVersionDataPassesThroughUntouched() {
        val v3 = JsonObject(mapOf("v" to JsonPrimitive(3)))
        assertEquals(v3, DataConversion.forward("测试数据", steps, current = 3, version = 3, data = v3))
    }

    @Test
    fun tooNewRefusesWithWhatItFound() {
        val ex = assertFailsWith<FormatTooNewException> {
            DataConversion.forward("测试数据", steps, current = 3, version = 9, data = JsonObject(emptyMap()))
        }
        assertEquals(9, ex.foundVersion)
        assertEquals(3, ex.supported)
    }

    @Test
    fun missingStepRefusesToGuess() {
        val v2 = JsonObject(mapOf("v" to JsonPrimitive(2)))
        // 链只登记到 2，current 声称 3：从 2 前进没有步可取
        assertFailsWith<MissingStepException> {
            DataConversion.forward("测试数据", steps.take(1), current = 3, version = 2, data = v2)
        }
    }

    @Test
    fun skippingNumberInTheChainIsARegistrationError() {
        val broken = listOf(ConversionStep(1, 3) { it })
        assertFailsWith<IllegalStateException> {
            DataConversion.forward("测试数据", broken, current = 3, version = 1, data = JsonObject(emptyMap()))
        }
    }

    @Test
    fun detectVersionReadsShapeNotContent() {
        assertEquals(1, DataConversion.detectVersion(JsonArray(emptyList()), "测试数据", legacyVersion = 1))
        assertEquals(
            7,
            DataConversion.detectVersion(JsonObject(mapOf("dataVersion" to JsonPrimitive(7))), "测试数据", legacyVersion = 1),
        )
        assertFailsWith<IllegalStateException> {
            DataConversion.detectVersion(JsonObject(emptyMap()), "测试数据", legacyVersion = 1)
        }
        assertTrue(
            runCatching { DataConversion.detectVersion(JsonPrimitive("str"), "测试数据", 1) }.isFailure,
            "既非数组也非对象的形状要拒",
        )
    }

    @Test
    fun envelopeWrapProducesVersionedObject() {
        val legacy = JsonArray(emptyList())
        val wrapped = DataConversion.forward(
            "测试数据",
            listOf(DataConversion.wrapIntoEnvelope("items", to = 2)),
            current = 2,
            version = 1,
            data = legacy,
        )
        assertEquals(2, wrapped.jsonObject["dataVersion"]!!.jsonPrimitive.content.toInt())
        assertEquals(legacy, wrapped.jsonObject["items"], "原数组整个进信封，不重排不丢项")
    }

    /** 弹窗判据（人裁「失败用户可见行为应是弹窗」）：家族异常认得全，包装层穿得透，普通失败不误报。 */
    @Test
    fun failurePredicateWalksTheCauseChain() {
        val direct: Throwable = FormatTooNewException("测试数据", foundVersion = 9, supported = 3)
        assertTrue(direct.isDataConversionFailure())
        val wrapped = IllegalStateException("导入包装", MissingStepException("测试数据", 2))
        assertTrue(wrapped.isDataConversionFailure(), "判据要穿包装层，否则弹窗漏")
        val unrelated = IllegalStateException("普通失败", java.io.IOException("disk"))
        assertTrue(
            !unrelated.isDataConversionFailure(),
            "口令错、解不动这类普通失败不得误报成转换失败",
        )
    }

    @Test
    fun causeMessageExtractorReturnsTheFamilyLink() {
        val wrapped = RuntimeException(
            "外",
            RuntimeException("中", UnrecognizedDataShapeException("测试数据缺少 dataVersion，无法判断该按哪条链升级")),
        )
        assertEquals(
            "测试数据缺少 dataVersion，无法判断该按哪条链升级",
            wrapped.dataConversionCauseMessage(),
            "弹窗的原因行取的是家族那层的 message",
        )
        assertEquals(null, RuntimeException("无家族").dataConversionCauseMessage())
    }
}
