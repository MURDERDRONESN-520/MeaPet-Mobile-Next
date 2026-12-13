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

package com.meapet.mobile.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.mcp.McpServerConfig
import com.meapet.mobile.mcp.McpState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * MCP 设置页 ViewModel。
 *
 * 状态真值分两处：
 * - 配置表在 DataStore（经 [com.meapet.mobile.settings.SettingsManager.mcpServersFlow] 自动重连）；
 * - 运行时状态（连接中/已连/失败/工具数）在 [com.meapet.mobile.mcp.McpManager.state]。
 *
 * 本类只做"改配置 + 触发刷新"的薄编排，不另存一份状态，避免与管理器双真值。
 */
class McpViewModel(application: Application) : AndroidViewModel(application) {

    private val container = MeaPetApplication.from(application)
    private val settings = container.settingsManager
    private val manager = container.mcpManager

    /** 直接透出管理器的快照：服务器状态、总工具数、是否刷新中。 */
    val state: StateFlow<McpState> = manager.state

    init {
        // 配置流订阅通常由 AppContainer.warmUp 起；这里兜底一次（幂等），保证页面打开时
        // 改配置一定触发重连。
        manager.start()
    }

    /** 新增或编辑一台服务器。 */
    fun saveServer(config: McpServerConfig, token: String?) {
        viewModelScope.launch {
            val current = settings.getMcpServers()
            val next = current.filterNot { it.id == config.id } + config
            settings.setMcpServers(next)
            if (token != null) {
                settings.setMcpToken(config.id, token)
                // 配置变化由 mcpServersFlow 触发重连；token 不在配置 JSON 里，单独补一次。
                manager.requestRefresh()
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            val current = settings.getMcpServers()
            // 只改配置：mcpServersFlow 会触发重连，不在这里重复请求。
            settings.setMcpServers(current.map { if (it.id == id) it.copy(enabled = enabled) else it })
        }
    }

    fun deleteServer(id: String) {
        viewModelScope.launch {
            // 配置变化触发重连；token 随服务器一起删，不必再刷一次。
            settings.setMcpServers(settings.getMcpServers().filterNot { it.id == id })
            settings.setMcpToken(id, "")
        }
    }

    fun clearToken(id: String) {
        viewModelScope.launch {
            settings.setMcpToken(id, "")
            manager.requestRefresh()
        }
    }

    fun refresh() {
        manager.requestRefresh()
    }

    /**
     * 生成一个稳定、可拼进 `mcp_token_<id>` 的 id。
     *
     * 用时间戳 36 进制 + 随机后缀；与现有 id 撞了就重来一次。id 不可改——
     * 改它会抽空已存的 token。
     */
    fun newServerId(): String {
        val used = settings.getMcpServers().mapTo(mutableSetOf()) { it.id }
        while (true) {
            val candidate = "mcp-" + System.currentTimeMillis().toString(36) +
                "-" + (1000..9999).random().toString(36)
            if (candidate !in used) return candidate
        }
    }
}
