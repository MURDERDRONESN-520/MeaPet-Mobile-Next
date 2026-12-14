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

package com.meapet.mobile.ui.screen.settings

import com.meapet.mobile.R
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「启用端侧语音识别」开关行的可读文案钉子（dlc-as-plain-import 步 3）。
 *
 * 钉的是分支映射，同识屏的 `ScreenRecognitionNoticeTest`：文案本体在三语
 * strings.xml，这里判「哪一态给哪条资源」。
 *
 * 立钉的理由与 `settings_asr_main_desc` 旧值有关：它写死「已开启：…」，
 * 只按「模型在不在」选支——用户把功能开关拨回去之后，那一行仍说「已开启」，
 * 而按了麦克风只得到「语音识别已关闭」回执，两句打脸。要素①判死后，
 * 这一行照识屏样板给现值：未就绪 / 开 / 关 三档各说各的话。
 */
class AsrNoticeTest {

    /** 模型不在：指本页导入，不提开关档位。 */
    @Test
    fun missingModelPointsAtThisPageNotAtTheSwitch() {
        assertEquals(R.string.settings_asr_need_model, asrMainNoticeRes(modelReady = false, enabled = false))
        assertEquals(R.string.settings_asr_need_model, asrMainNoticeRes(modelReady = false, enabled = true))
    }

    /** 开态说开态的后果。 */
    @Test
    fun onBranchStatesOnConsequence() {
        assertEquals(R.string.settings_asr_main_on, asrMainNoticeRes(modelReady = true, enabled = true))
    }

    /** 关掉不得还写「已开启」——这一格正是旧写法出错的那一态。 */
    @Test
    fun offBranchDoesNotClaimOn() {
        assertEquals(R.string.settings_asr_main_off, asrMainNoticeRes(modelReady = true, enabled = false))
    }

    /**
     * 整屏翻译同形状（dlc-as-plain-import 步 4）：这一区此前只在 DLC 页有一行「装载端侧翻译包」，
     * 没有开关行的可读文案可钉。搬回语音页后它与 ASR 同型，三档各说各的话。
     */
    @Test
    fun translationNoticeFollowsTheSameThreeBranchShape() {
        assertEquals(R.string.settings_translation_need_model, translationMainNoticeRes(false, false))
        assertEquals(R.string.settings_translation_need_model, translationMainNoticeRes(false, true))
        assertEquals(R.string.settings_translation_main_on, translationMainNoticeRes(true, true))
        assertEquals(R.string.settings_translation_main_off, translationMainNoticeRes(true, false))
    }

    /**
     * 语义嵌入同形状（步 5，新做）。钉住的是**措辞口径**：端侧 dense 腿关掉不等于「检索关闭」——
     * 字面/标签路常驻、云端语义回退是另一条腿。写「检索已关闭」会让用户以为日记翻不出来，
     * 而实际上翻得出来、只是不走端侧向量。
     */
    @Test
    fun embeddingOffDoesNotClaimRetrievalIsGone() {
        assertEquals(R.string.settings_embedding_need_model, embeddingMainNoticeRes(false, false))
        assertEquals(R.string.settings_embedding_need_model, embeddingMainNoticeRes(false, true))
        assertEquals(R.string.settings_embedding_main_on, embeddingMainNoticeRes(true, true))
        assertEquals(R.string.settings_embedding_main_off, embeddingMainNoticeRes(true, false))
    }
}
