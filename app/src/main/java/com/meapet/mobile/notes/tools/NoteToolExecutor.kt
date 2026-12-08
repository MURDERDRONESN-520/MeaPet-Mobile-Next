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

package com.meapet.mobile.notes.tools

import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.chat.tools.ToolEnvelope
import com.meapet.mobile.notes.NoteItem
import com.meapet.mobile.notes.NoteStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 记事本工具执行器：一律返回字符串化 JSON 信封，不抛异常（让模型自己修正参数）。 */
class NoteToolExecutor(private val store: NoteStore) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun execute(name: String, argumentsJson: String): String = try {
        val args = runCatching { json.parseToJsonElement(argumentsJson).jsonObject }
            .getOrElse { return ToolEnvelope.error("bad_arguments", "参数不是合法 JSON 对象") }
        when (name) {
            NoteToolSchemas.CREATE_NOTE -> create(args)
            NoteToolSchemas.UPDATE_NOTE -> update(args)
            NoteToolSchemas.SEARCH_NOTES -> search(args)
            else -> ToolEnvelope.error("unknown_tool", "未知工具：$name")
        }
    } catch (e: IllegalArgumentException) {
        ToolEnvelope.error("invalid_argument", e.message ?: "参数不合法")
    } catch (e: Exception) {
        ToolEnvelope.error("note_failed", e.message ?: "记事操作失败")
    }

    /** 把模型给的 yyyy-MM-dd HH:mm 解析成本地时区 epochMilli；不暴露 Unix 时间戳给模型。 */
    private fun parseRemindAt(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return try {
            java.time.LocalDateTime.parse(raw.trim(), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        } catch (e: Exception) {
            throw IllegalArgumentException("提醒时间格式应为 yyyy-MM-dd HH:mm（如 2026-12-01 15:30），不要给 Unix 时间戳")
        }
    }

    private suspend fun create(args: JsonObject): String {
        val content = args["content"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: return ToolEnvelope.error("missing_content", "内容必填")
        val kind = when (args["kind"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
            "boolean" -> NoteItem.Kind.BOOLEAN
            "fill" -> NoteItem.Kind.FILL
            else -> return ToolEnvelope.error("invalid_kind", "kind 必须是 boolean 或 fill")
        }
        val note = NoteItem(
            id = "", content = content, kind = kind,
            remindAt = parseRemindAt(args["remindAt"]?.jsonPrimitive?.contentOrNull),
            category = args["category"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
        )
        val saved = store.write(note)
        return ToolEnvelope.ok("已记下：${saved.id} — ${saved.content}")
    }

    private suspend fun update(args: JsonObject): String {
        val id = args["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return ToolEnvelope.error("missing_id", "id 必填")
        val existing = store.get(id) ?: return ToolEnvelope.error("not_found", "没有 id 为 $id 的记事")
        val updated = existing.copy(
            content = args["content"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: existing.content,
            done = args["done"]?.jsonPrimitive?.booleanOrNull ?: existing.done,
            filled = args["filled"]?.jsonPrimitive?.contentOrNull ?: existing.filled,
            remindAt = if (args.containsKey("remindAt")) parseRemindAt(args["remindAt"]?.jsonPrimitive?.contentOrNull) else existing.remindAt,
        )
        store.write(updated)
        return ToolEnvelope.ok("已更新：${id}")
    }

    private suspend fun search(args: JsonObject): String {
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: return ToolEnvelope.error("missing_query", "query 必填")
        val hits = store.search(query)
        if (hits.isEmpty()) return ToolEnvelope.ok("没有找到相关记事")
        return ToolEnvelope.ok(hits.joinToString("\n") { "${it.id}: ${it.content}${if (it.isDone) "（已完成）" else ""}" })
    }

    fun asTools(): List<Tool> = NoteToolSchemas.ALL.map { element ->
        val schema = element.jsonObject
        val toolName = schema["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        object : Tool {
            override val name = toolName
            override val schema: JsonObject = schema
            override val hint: String? = if (toolName == NoteToolSchemas.CREATE_NOTE) NoteToolSchemas.HINT else null
            override suspend fun execute(argumentsJson: String): String = this@NoteToolExecutor.execute(toolName, argumentsJson)
        }
    }
}
