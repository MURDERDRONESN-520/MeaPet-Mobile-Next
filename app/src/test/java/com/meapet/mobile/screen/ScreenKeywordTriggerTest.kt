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

package com.meapet.mobile.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 关键词触发 K2「你看*屏幕上」的规则形状测试。
 *
 * 语料与期望逐字取自提案 §2 正证 16 的探针（`evidence/screen-recognition/KeywordTriggerProbe.java`，
 * 26 条自编语料）。K2 实测精确 53% / 召回 75%——这里锁的是**实现与提案口径一致**，
 * 不是断言它无误报/漏报（物理屏义与内容屏义表层同构，规则层分不开，是已知边界）。
 */
class ScreenKeywordTriggerTest {

    /** 该触发的正例（探针里的 P 行）。 */
    private val positives = listOf(
        "你看这个屏幕上写的啥",
        "你看屏幕上是什么",
        "你看下屏幕上那行字说什么",
        "你看这个屏幕上的血条是什么意思",
        "你看屏幕上那个按钮写的什么",
        "你看，屏幕上这一串英文是什么",
        "你看游戏里屏幕上跳的这个数字是啥",
        "你看任务描述，屏幕上写的什么条件",
        "你看屏幕上通知是谁发的",
    )

    /** K2 会漏掉的"该触发"句（顺序反转 / 无「你看」/ 无「屏幕上」）。 */
    private val knownFalseNegatives = listOf(
        "这个屏幕上写的是什么，你看一下",
        "屏幕上这行小字念什么",
        "你看下这个界面写的啥",
    )

    /** 不该触发、但表层同构会被 K2 误报的句（探针里的 N 行，命中即 FP）。 */
    private val knownFalsePositives = listOf(
        "你看屏幕上是不是脏了",
        "你看我屏幕上贴的膜是不是花了",
        "你看屏幕上这个黑点是什么",
        "你看屏幕上为什么这么暗",
        "你看屏幕上那个裂纹严重吗",
        "满屏都是广告，你看屏幕上多乱",
        "你看这个截图，屏幕上显示不全",
        "你看到了吗，屏幕上那个红点是我标的",
    )

    /** 不该触发、K2 也确实不命中的负例。 */
    private val trueNegatives = listOf(
        "你看昨天那事怎么办",
        "你看我这件衣服好看吗",
        "你看这个视频拍得怎么样",
        "你屏幕上有更新了吗",
        "你把你屏幕上的东西擦一擦",
        "刚才屏幕上闪过去的你看到没",
        "",
        "   ",
        "随便说点什么",
    )

    @Test
    fun `探针正例逐条命中`() {
        positives.forEach { assertTrue("应命中: $it", ScreenKeywordTrigger.isTrigger(it)) }
    }

    @Test
    fun `干净负例逐条不命中`() {
        trueNegatives.forEach { assertFalse("不应命中: $it", ScreenKeywordTrigger.isTrigger(it)) }
    }

    @Test
    fun `规则形状与提案一致-9正12负里召回75`() {
        val allPositives = positives + knownFalseNegatives // 12 条 P
        val hits = allPositives.count { ScreenKeywordTrigger.isTrigger(it) }
        // 探针 K2：TP=9 / FN=3 → 召回 9/12 = 75%
        assertTrue("召回应为 9/12，实际 $hits/12", hits == 9)
    }

    @Test
    fun `已知误报-物理屏义同构句仍命中`() {
        // 这些是 K2 的固有 FP，用例把它们钉成"当前口径确实会命中"，
        // 一旦将来收紧规则（如加意图尾闸 K4）此用例应红，提醒口径变了。
        knownFalsePositives.forEach {
            assertTrue("K2 口径下应命中(FP已知): $it", ScreenKeywordTrigger.isTrigger(it))
        }
    }
}
