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

package com.meapet.mobile.opening

import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 注册表的核心承诺（daily-opening-story）：保序、单源失败/超时折叠成空分组、
 * 一路挂了不拖垮整批素材。这三条都在这一处兑现，生成器和触发链不重复兜。
 */
class OpeningSourceRegistryTest {

    private val date = LocalDate.of(2026, 12, 3)
    private val zone = ZoneId.of("UTC")

    private class FakeSource(
        override val id: String,
        private val produce: suspend (LocalDate) -> List<OpeningSnippet>,
    ) : OpeningContextSource {
        override suspend fun contribute(date: LocalDate, zone: ZoneId): List<OpeningSnippet> = produce(date)
    }

    private fun source(id: String, vararg texts: String) = FakeSource(id) {
        texts.map { OpeningSnippet(label = id, text = it) }
    }

    @Test
    fun collectsGroupsInRegistrationOrder() = runTest {
        val registry = OpeningSourceRegistry(
            listOf(source("todo", "买牛奶", "交房租"), source("diary", "昨天去了海边")),
            zone = zone,
        )
        val material = registry.collect(date)

        assertEquals("sections 按注册顺序分组", 2, material.sections.size)
        assertEquals("todo", material.sections[0].first().label)
        assertEquals(listOf("买牛奶", "交房租"), material.sections[0].map { it.text })
        assertEquals("昨天去了海边", material.sections[1].single().text)
        assertEquals(date, material.date)
        assertEquals(listOf("todo", "diary"), registry.sourceIds())
    }

    @Test
    fun failingSourceCollapsesToEmptyGroupWithoutBreakingOthers() = runTest {
        val registry = OpeningSourceRegistry(
            listOf(
                source("todo", "买牛奶"),
                FakeSource("broken") { throw IllegalStateException("库炸了") },
                source("rss", "今天的新闻"),
            ),
            zone = zone,
        )
        val material = registry.collect(date)

        assertEquals(3, material.sections.size)
        assertTrue("坏源折叠为空分组", material.sections[1].isEmpty())
        assertEquals("todo", material.sections[0].single().label)
        assertEquals("今天的新闻", material.sections[2].single().text)
    }

    @Test
    fun slowSourceIsFoldedByPerSourceTimeout() = runTest {
        val registry = OpeningSourceRegistry(
            listOf(
                source("todo", "买牛奶"),
                FakeSource("slow") { delay(10_000); listOf(OpeningSnippet("slow", "迟到的素材")) },
            ),
            zone = zone,
            perSourceTimeoutMillis = 100L,
        )
        val material = registry.collect(date)

        assertTrue("超时源折叠为空分组，不拖住整批", material.sections[1].isEmpty())
        assertEquals("买牛奶", material.sections[0].single().text)
    }

    @Test
    fun allSourcesEmptyGivesEmptyMaterial() = runTest {
        val registry = OpeningSourceRegistry(
            listOf(FakeSource("a") { emptyList() }, FakeSource("b") { emptyList() }),
            zone = zone,
        )
        assertTrue(registry.collect(date).isEmpty)
    }
}
