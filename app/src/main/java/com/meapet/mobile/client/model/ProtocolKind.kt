package com.meapet.mobile.client.model

/**
 * 协议种类（中间层第四键的取值，声明驱动适配的单一真值）。
 *
 * wire 值与 dsh/pi-ai 的 api id 一致；新增协议只加一个枚举项 + 一个 [ProtocolAdapter]。
 */
enum class ProtocolKind(val wire: String, val label: String) {
    OPENAI_COMPLETIONS("openai-completions", "OpenAI Chat Completions"),
    OPENAI_RESPONSES("openai-responses", "OpenAI Responses"),
    ANTHROPIC_MESSAGES("anthropic-messages", "Anthropic Messages"),
    GOOGLE_GENERATIVE_AI("google-generative-ai", "Google Generative AI");

    companion object {
        /** 未知/空值回落 openai-completions（老配置迁移铁定值）。 */
        fun from(wire: String?): ProtocolKind =
            entries.firstOrNull { it.wire.equals(wire, ignoreCase = true) } ?: OPENAI_COMPLETIONS
    }
}
