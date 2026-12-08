/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

package com.meapet.mobile.config

/**
 * 全局应用配置。
 *
 * 所有子系统依赖此配置决定行为，不各自定义硬编码默认值。
 * 修改此文件即可变更应用全局行为，无需逐个翻查各模块。
 *
 * @property defaultApiUrl 默认 API 基础 URL
 * @property defaultModel 默认模型名
 *
 * 这里**不再有**"历史送多少条 / 一次裁几条"两格：那是旧的 `maxHistoryMessages` +
 * `historyTrimBatch`，它们把"发给模型多少"和"给用户留多少"绑成同一个数，
 * 超预算就就地删历史。分层之后预算是 token 阈值、按轮次前进、且没有删历史的权力，
 * 口径在 `ContextBudget` 与 `ConversationManager`，默认值在 `SettingsKeys.Defaults`。
 *
 * @property memorySummaryModel 用于记忆总结的模型名（null = 使用 defaultModel）
 * @property maxMemoryItems 记忆库最多保留条目数
 * @property maxContextMemories 注入上下文时最多取几条记忆
 * @property maxPersonaFacts 每轮注入 system prompt 的事实/特质条数上限。这两类永不自动
 *   淘汰又全量注入，不封顶的话用久了会无限撑大每次请求（只影响注入，不影响存储与展示）
 * @property minSummaryItems 触发摘要所需的最少短期记忆条数（不足则跳过本次，攒着下次再合）
 * @property memoryOpsEchoTurns 组装请求时，最近多少条助手消息要把记忆协议块贴回正文当格式范例
 * @property enableMemory 是否启用记忆系统
 * @property enableAutoSummary 是否自动摘要对话为长期记忆
 * @property appVersion 应用版本名
 * @property ttsModelBaseUrl TTS 模型下载基础地址（BuildConfig 注入）
 */
data class AppConfig(
    val defaultApiUrl: String = "https://api.deepseek.com",
    val defaultModel: String = "deepseek-flash",
    val memorySummaryModel: String? = null,
    val maxMemoryItems: Int = 500,
    val maxContextMemories: Int = 5,
    val maxPersonaFacts: Int = 30,
    val minSummaryItems: Int = 3,
    val memoryOpsEchoTurns: Int = 3,
    val enableMemory: Boolean = true,
    val enableAutoSummary: Boolean = true,
    val appVersion: String = "1.0.0",
    /**
     * TTS 模型包（6 个文件）的下载基础地址，尾部不带文件名；远端以平铺文件名上传
     * （`model.onnx` / `tokens.txt` / `lexicon.txt` / `phone.fst` / `date.fst` / `number.fst`）。
     * 经 BuildConfig 从 local.properties 注入；空 = 未配置，下载入口提示。
     */
    val ttsModelBaseUrl: String = ""
) {
    companion object {
        /** 合理的生产默认值。各模块可通过 AppContainer 的 config 属性访问。 */
        val DEFAULT = AppConfig()

        /**
         * 从 BuildConfig 注入的地址构建配置（在 AppContainer 初始化时调用）。
         * local.properties 缺失时对应字段为空字符串，下载入口据此提示未配置。
         */
        fun fromBuildConfig(
            ttsModelBaseUrl: String,
            appVersion: String
        ): AppConfig = DEFAULT.copy(
            ttsModelBaseUrl = ttsModelBaseUrl,
            appVersion = appVersion
        )
    }
}
