package com.meapet.mobile.conversion

/**
 * tag → 转换步骤列表的**静态映射表**（独立模块，可单独测试）。
 *
 * 表从各 tag 的源码实证提取，顺序即依赖顺序（不用运行时拓扑排序）。
 * 程序：判断当前 tag → 查本表得列表 → 交执行层挨个跑。
 */
object TagStepMapping {

    /** 从 [tag] 到当前的转换步骤（按执行顺序）。 */
    fun stepsFrom(tag: ConversionTag): List<ConversionStepId> = when (tag) {
        ConversionTag.V1_7_2 -> listOf(
            ConversionStepId.CHAT_FILE_TO_ROOM,
            ConversionStepId.MEMORY_FILE_TO_ROOM,
            ConversionStepId.CHAT_ENVELOPE_V2,
            ConversionStepId.MEMORY_ENVELOPE_V2,
            ConversionStepId.KNOWLEDGE_CREATE,
            ConversionStepId.KNOWLEDGE_SCHEMA_5_6,
            ConversionStepId.CHAT_SCHEMA_1_6,
            ConversionStepId.TTS_MODEL_CLEANUP,
            ConversionStepId.TTS_NATIVE_LIB_CLEANUP,
            ConversionStepId.TTS_SWITCH_RESET,
            ConversionStepId.MEMORY_TO_DIARY,
        )
        ConversionTag.V1_8_0 -> listOf(
            ConversionStepId.CHAT_FILE_TO_ROOM,
            ConversionStepId.MEMORY_FILE_TO_ROOM,
            ConversionStepId.CHAT_ENVELOPE_V2,
            ConversionStepId.MEMORY_ENVELOPE_V2,
            ConversionStepId.KNOWLEDGE_CREATE,
            ConversionStepId.KNOWLEDGE_SCHEMA_5_6,
            ConversionStepId.CHAT_SCHEMA_1_6,
            ConversionStepId.TTS_MODEL_CLEANUP,
            ConversionStepId.TTS_NATIVE_LIB_CLEANUP,
            ConversionStepId.TTS_SWITCH_RESET,
            ConversionStepId.MEMORY_TO_DIARY,
        )
        ConversionTag.V1_8_1 -> listOf(
            ConversionStepId.KNOWLEDGE_SCHEMA_5_6,
            ConversionStepId.CHAT_SCHEMA_1_6,
            ConversionStepId.MEMORY_TO_DIARY,
        )
        ConversionTag.V1_8_2 -> listOf(
            ConversionStepId.CHAT_SCHEMA_1_6,
            ConversionStepId.MEMORY_TO_DIARY,
        )
        ConversionTag.V1_8_3 -> listOf(ConversionStepId.MEMORY_TO_DIARY)
        ConversionTag.CURRENT -> emptyList()
    }
}
