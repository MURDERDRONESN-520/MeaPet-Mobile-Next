package com.meapet.mobile.chat.pipeline

/**
 * ReasoningValidator 默认实现（ResultHandler 小模块 2）。
 *
 * 职责单一：声明档位 vs 响应 reasoning 互校（对齐提案"UI 不谎报已开"）。
 * - 档位非空但响应无 reasoning → declaredButAbsent=true（提示思考未生效）
 * - 档位 off 但响应有 reasoning → hasReasoning=true（照实展示，不隐藏网关行为）
 */
class DefaultReasoningValidator : ReasoningValidator {
    override fun validate(effort: String, reasoning: String?, content: String?): ReasonVerdict {
        val has = !reasoning.isNullOrBlank()
        val declared = effort.isNotBlank() && !effort.equals("off", ignoreCase = true)
        return ReasonVerdict(
            hasReasoning = has,
            declaredButAbsent = declared && !has,
        )
    }
}
