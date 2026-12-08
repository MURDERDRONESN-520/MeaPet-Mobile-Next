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

package com.meapet.mobile.screen.vision

/**
 * SmolVLM2 的固定提示词——**token id 全部在开发期用 HF tokenizer 离线算好**，运行期不做 BPE 编码。
 *
 * 依据 `chat_template` + `SmolVLMProcessor._prompt_split_image`：
 * ```
 * <|im_start|>User:
 *   每块: <fake_token_around_image><row_R_col_C> + 64×<image>
 *   每行后一个换行
 * 换行 <fake_token_around_image><global> + 64×<image> <fake_token_around_image>
 * 描述这张截图的主要内容。<end_of_utterance>\nAssistant:
 * ```
 * 64 = `processor_config.json` 的 `image_seq_len`（每块视觉特征正好 64 个 token）。
 *
 * 固定指令意味着**词表只需解码、不需编码**；要换指令就重跑一次离线脚本换 [TAIL]。
 */
object SmolVlmPrompt {

    const val IMAGE_TOKEN = 49190L
    const val FAKE_TOKEN = 49189L
    const val GLOBAL_IMAGE_TOKEN = 0L
    const val PER_IMAGE_TOKENS = 64

    private const val NEWLINE = 198L

    /** `<|im_start|>User:` */
    private val HEAD = longArrayOf(1, 11126, 42)

    /** `描述这张截图的主要内容。<end_of_utterance>\nAssistant:` */
    private val TAIL = longArrayOf(
        46980, 233, 18276, 125, 48287, 26602, 250, 19805, 120, 46309,
        11567, 7906, 136, 41128, 33031, 223, 18310, 134, 19076,
        49279, 198, 9519, 9531, 42,
    )

    /** `<row_{r}_col_{c}>` 的 id：49153 起，每行 +6、行内 +1（1-based）。 */
    fun rowTokenId(row: Int, col: Int): Long = 49153L + (row - 1) * 6 + (col - 1)

    /**
     * 组装完整 input_ids。[rows]/[cols] 为 0 表示不做切块（只有整图一帧）。
     */
    fun build(rows: Int, cols: Int): LongArray {
        val out = ArrayList<Long>(64 + if (rows > 0) rows * cols * (PER_IMAGE_TOKENS + 2) + 80 else 80)
        HEAD.forEach { out.add(it) }
        if (rows > 0 && cols > 0) {
            for (r in 1..rows) {
                for (c in 1..cols) {
                    out.add(FAKE_TOKEN)
                    out.add(rowTokenId(r, c))
                    repeat(PER_IMAGE_TOKENS) { out.add(IMAGE_TOKEN) }
                }
                out.add(NEWLINE)
            }
            out.add(NEWLINE)
        }
        out.add(FAKE_TOKEN)
        out.add(GLOBAL_IMAGE_TOKEN)
        repeat(PER_IMAGE_TOKENS) { out.add(IMAGE_TOKEN) }
        out.add(FAKE_TOKEN)
        TAIL.forEach { out.add(it) }
        return out.toLongArray()
    }
}
