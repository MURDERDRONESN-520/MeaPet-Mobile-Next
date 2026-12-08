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

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 记事本工具定义（notes-todo「AI 也能记」的写入通道）。
 *
 * schema 字节级稳定（属请求前缀，改动使缓存失效一次）：固定顺序 buildJsonObject、描述无动态内容。
 */
object NoteToolSchemas {
    const val CREATE_NOTE = "create_note"
    const val UPDATE_NOTE = "update_note"
    const val SEARCH_NOTES = "search_notes"

    const val HINT: String =
        "【记事本工具】用户让你记一件事、列个待办、设个提醒时用 create_note；" +
            "要改/完成一条已知 id 的记事用 update_note；不确定是否记过时先 search_notes。" +
            "kind 二选一：boolean（勾选做没做）或 fill（事后填一段'做了什么'）。"

    val ALL: JsonArray = buildJsonArray {
        add(create())
        add(update())
        add(search())
    }

    private fun arr(vararg values: String): JsonArray = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }

    private fun function(name: String, description: String, params: JsonObject): JsonObject = buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", name)
            put("description", description)
            put("parameters", params)
        }
    }

    private fun create() = function(
        CREATE_NOTE, "新建一条记事/待办。内容必填；kind 二选一 boolean（done 勾选）或 fill（事后回填 filled）。",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("content") { put("type", "string"); put("description", "记了什么（必填）") }
                putJsonObject("kind") { put("type", "string"); put("enum", arr("boolean", "fill")) }
                putJsonObject("remindAt") { put("type", "string"); put("description", "提醒时间，格式 yyyy-MM-dd HH:mm（本地时区）；不提醒省略。不要给 Unix 时间戳") }
                putJsonObject("category") { put("type", "string"); put("description", "分类，选填") }
            }
            put("required", arr("content", "kind"))
        }
    )

    private fun update() = function(
        UPDATE_NOTE, "按 id 更新已有记事（id 必填，不存在会报错）。可改内容、勾选完成、回填、提醒时间。",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("id") { put("type", "string"); put("description", "要更新的记事 id（必填）") }
                putJsonObject("content") { put("type", "string") }
                putJsonObject("done") { put("type", "boolean") }
                putJsonObject("filled") { put("type", "string"); put("description", "fill 型的事后回填内容") }
                putJsonObject("remindAt") { put("type", "string"); put("description", "提醒时间，格式 yyyy-MM-dd HH:mm（本地时区）") }
            }
            put("required", arr("id"))
        }
    )

    private fun search() = function(
        SEARCH_NOTES, "检索已记的事（按词项 OR + IDF，与日记搜索同口径）。",
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") { put("type", "string"); put("description", "检索词") }
            }
            put("required", arr("query"))
        }
    )
}
