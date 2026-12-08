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

package com.meapet.mobile.knowledge.embedding

import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * BpeTokenizer 对 HF tokenizers 的对拍钉（dlc-path 反证第 1 行）。
 *
 * 参考 ids 由 host 侧 HF `tokenizers` 0.23.3 离线算好**硬编码**在下面（全量管线含 NFC、
 * 预切分、byte-level、BPE、模板补 EOS=151643）。语料覆盖：中文日记句、emoji（代理对）、
 * 日期数字（逐位切）、英文查询（instruct 前缀形）、换行/制表符、全半角混排、
 * 单字符、小数串、NFC 组合符归一（e+U+0301 → é）。
 *
 * 装置依赖：tokenizer.json 不进仓（永不出端纪律），本地默认取
 * `~/models/qwen3-emb-0.6b-onnx/tokenizer.json`（探针轮已下载），可用系统属性
 * `meapet.test.qwen3TokenizerPath` 覆盖。文件不在时**跳过不失败**——装置缺失是环境
 * 状态不是回归，CI 上显示 skipped。
 */
class BpeTokenizerTest {

    private val tokenizerPath: String =
        System.getProperty("meapet.test.qwen3TokenizerPath")
            ?: (System.getProperty("user.home") + "/models/qwen3-emb-0.6b-onnx/tokenizer.json")

    @Test
    fun encodeMatchesHfReferenceIds() {
        assumeTrue("本地无 tokenizer.json（$tokenizerPath）——对拍装置缺失，跳过", File(tokenizerPath).isFile)
        val tokenizer = BpeTokenizer.fromJson(File(tokenizerPath).readBytes())

        HF_REFERENCE.forEach { (text, expected) ->
            assertEquals("文本：${text.take(12)}…", expected, tokenizer.encode(text))
        }
    }

    private val HF_REFERENCE = mapOf(
        "今天陪主人整理了书桌，午后去了公园的海边步道散步。" to listOf(100644,100522,102543,104387,34187,90286,100299,3837,115686,102149,102077,9370,113146,64682,44793,111261,1773,151643),
        "傍晚喂食后玩了一会儿逗猫棒，跳上了窗台看楼下的鸟。" to listOf(112018,105711,99450,33447,99366,116668,107463,100472,102321,3837,100421,104157,100237,53938,50930,99432,101373,100462,1773,151643),
        "主人带我去看了海，风很大，浪花打湿了爪子。🐱" to listOf(102543,99278,107996,102336,55135,3837,99208,101235,3837,99964,99232,75437,100102,34187,108302,44729,1773,146110,151643),
        "2026年11月19日，星期四，天气晴。" to listOf(17,15,17,21,7948,16,16,9754,16,24,8903,3837,102600,63703,3837,104307,105212,1773,151643),
        "Instruct: Given a diary search query, retrieve relevant diary events that answer the query\nQuery: 昨天去了哪儿？" to listOf(641,1235,25,16246,264,46142,2711,3239,11,17179,9760,46142,4357,429,4226,279,3239,198,2859,25,38903,101,35727,102149,103379,11319,151643),
        "混合 mixed 中英 vocab123 与符号 ！？——…" to listOf(105063,9519,72858,82847,23820,16,17,18,220,57218,108872,220,6313,11319,8545,1940,151643),
        "多行\n文本：第二行\t带制表符" to listOf(42140,22243,198,108704,5122,99802,22243,197,99278,43316,20742,38304,151643),
        "a" to listOf(64,151643),
        "3.14159" to listOf(18,13,16,19,16,20,24,151643),
        "égal 等价 NFC" to listOf(963,16470,10236,255,231,50292,47205,151643),
    )
}
