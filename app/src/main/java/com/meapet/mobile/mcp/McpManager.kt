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

package com.meapet.mobile.mcp

import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.chat.tools.ToolEnvelope
import com.meapet.mobile.security.CompromisedCaTrustManager
import com.meapet.mobile.settings.SettingsManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.header
import io.modelcontextprotocol.kotlin.sdk.ExperimentalMcpApi
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.types.AudioContent
import io.modelcontextprotocol.kotlin.sdk.types.BlobResourceContents
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.EmbeddedResource
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ListToolsRequest
import io.modelcontextprotocol.kotlin.sdk.types.PaginatedRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.ResourceLink
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import io.modelcontextprotocol.kotlin.sdk.types.Tool as SdkTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import javax.net.ssl.SSLContext

/**
 * MCP 服务器连接与工具快照管理器（**基于官方 Kotlin SDK**）。
 *
 * 协议握手、JSON-RPC、SSE、会话头、分页、错误解析都交给
 * `io.modelcontextprotocol:kotlin-sdk-client`；本类只做四件事：
 * 1. 按用户配置建/关 SDK `Client`（`StreamableHttpClientTransport`）；
 * 2. 把 SDK 的 `Tool` 映射成我们 `ToolRegistry` 能用的 [Tool]；
 * 3. 管理刷新/快照/状态（设置页读 [state]）；
 * 4. 工具结果截断后转成 `ToolEnvelope`。
 *
 * 用 0.10.0 而不是最新 0.16.0：后者元数据是 Kotlin 2.4，本项目编译器是 2.2.10；
 * 0.10.0 是仍用 Kotlin 2.2 元数据的最新线（Ktor 3.2.3 / coroutines 1.10.2 由它带上来）。
 *
 * @param httpClient 共享 Ktor 客户端（已装 SSE 插件）；单测可注入 MockEngine 版
 * @param clientVersion initialize 的 clientInfo.version
 */
@OptIn(ExperimentalMcpApi::class)
class McpManager(
    private val settings: SettingsManager,
    private val scope: CoroutineScope,
    private val clientVersion: String,
    private val httpClient: HttpClient = defaultMcpHttpClient(),
) {

    companion object {
        /** 工具描述上限（模型上下文里 description 也占 token）。 */
        internal const val MAX_DESCRIPTION_CHARS_FOR_TOOL = 1_024

        /** 单次 `tools/list` 最多翻多少页（防坏游标死循环）。 */
        private const val MAX_TOOL_PAGES = 20

        /** 单台服务器最多收多少工具（模型上下文不是无限的）。 */
        private const val MAX_TOOLS = 500
    }

    private data class ServerConnection(
        val status: McpServerStatus,
        val client: Client?,
        val tools: List<McpToolInfo>,
    )

    /** 一件已就绪的 MCP 工具 + 它归属的 SDK 连接。 */
    private class McpToolBinding(
        val exposedName: String,
        val serverName: String,
        val info: McpToolInfo,
        val client: Client,
    ) {
        val tool: Tool = buildMcpTool(exposedName, serverName, info) { name, arguments ->
            val request = CallToolRequest(
                CallToolRequestParams(name = name, arguments = arguments)
            )
            client.callTool(request).toMcpCallResult()
        }
    }

    private val refreshMutex = Mutex()
    private val _state = MutableStateFlow(McpState())
    val state: StateFlow<McpState> = _state.asStateFlow()

    @Volatile
    private var bindings: List<McpToolBinding> = emptyList()

    /** 当前活跃的 SDK 连接（刷新成功后关掉旧的）。 */
    private var activeClients: List<Client> = emptyList()

    private var observeJob: Job? = null
    private var refreshJob: Job? = null

    /** 订阅配置变化并做首次连接。重复调用幂等。 */
    fun start() {
        if (observeJob != null) return
        observeJob = scope.launch {
            settings.mcpServersFlow.distinctUntilChanged().collect {
                refresh()
            }
        }
    }

    /** 设置页按钮/改 token 后调用：取消上一次刷新，重新连一轮。 */
    fun requestRefresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch { refresh() }
    }

    /** 当前工具快照（不可变列表；工具注册表每轮现取）。 */
    fun currentTools(): List<Tool> = bindings.map { it.tool }

    /** 进程退出/测试收尾：关掉所有 SDK 连接与共享 HTTP 客户端。 */
    suspend fun shutdown() {
        observeJob?.cancel()
        refreshJob?.cancel()
        val toClose = activeClients
        activeClients = emptyList()
        bindings = emptyList()
        toClose.forEach { runCatching { it.close() } }
        runCatching { httpClient.close() }
    }

    /**
     * 连一轮所有启用的服务器并替换快照。
     *
     * 并发连接；单台失败不影响其它台。刷新期间 `refreshing=true`，旧工具仍留在
     * [currentTools] 里（直到新快照落定）。
     */
    suspend fun refresh(): McpState = refreshMutex.withLock {
        val configs = settings.getMcpServers()
        val tokenById = configs.associate { it.id to settings.getMcpToken(it.id) }
        _state.value = _state.value.copy(
            servers = configs.map { cfg ->
                McpServerStatus(
                    config = cfg,
                    phase = if (cfg.enabled) McpPhase.CONNECTING else McpPhase.DISABLED,
                    hasToken = tokenById[cfg.id]?.isNotBlank() == true,
                )
            },
            refreshing = true,
        )
        try {
            val connections = coroutineScope {
                configs.map { cfg ->
                    async(Dispatchers.IO) { connectOne(cfg, tokenById[cfg.id].orEmpty()) }
                }.awaitAll()
            }
            val newBindings = bindBindings(connections)
            val oldClients = activeClients
            activeClients = connections.mapNotNull { it.client }
            bindings = newBindings
            // 新快照落定后再关旧连接，避免刷新失败时把手上的工具也弄断
            oldClients.forEach { runCatching { it.close() } }
            val state = McpState(
                servers = connections.map { it.status },
                totalTools = newBindings.size,
                refreshing = false,
                lastRefreshAt = System.currentTimeMillis(),
            )
            _state.value = state
            state
        } catch (e: CancellationException) {
            _state.value = _state.value.copy(refreshing = false)
            throw e
        } catch (e: Throwable) {
            val failed = McpState(
                servers = configs.map { cfg ->
                    McpServerStatus(
                        config = cfg,
                        phase = McpPhase.ERROR,
                        error = e.message ?: e.javaClass.simpleName,
                        hasToken = tokenById[cfg.id]?.isNotBlank() == true,
                    )
                },
                totalTools = bindings.size,
                refreshing = false,
                lastRefreshAt = System.currentTimeMillis(),
            )
            _state.value = failed
            failed
        }
    }

    private suspend fun connectOne(config: McpServerConfig, token: String): ServerConnection {
        val hasToken = token.isNotBlank()
        if (!config.enabled) {
            return ServerConnection(
                McpServerStatus(config, McpPhase.DISABLED, hasToken = hasToken),
                null,
                emptyList(),
            )
        }
        if (!McpServerCodec.isHttpUrl(config.url)) {
            return ServerConnection(
                McpServerStatus(config, McpPhase.ERROR, error = "URL 必须是 http:// 或 https://", hasToken = hasToken),
                null,
                emptyList(),
            )
        }
        val client = Client(Implementation(name = "MeaPet", version = clientVersion))
        return try {
            val transport = StreamableHttpClientTransport(
                client = httpClient,
                url = config.url,
                requestBuilder = {
                    if (token.isNotBlank() && config.authHeader.isNotBlank()) {
                        header(config.authHeader, token)
                    }
                },
            )
            // connect 内部完成 initialize + notifications/initialized
            client.connect(transport)
            val tools = listAllTools(client)
            ServerConnection(
                McpServerStatus(
                    config = config,
                    phase = McpPhase.READY,
                    toolCount = tools.size,
                    toolNames = tools.map { it.name },
                    hasToken = hasToken,
                ),
                client,
                tools,
            )
        } catch (e: CancellationException) {
            runCatching { client.close() }
            throw e
        } catch (e: Throwable) {
            runCatching { client.close() }
            ServerConnection(
                McpServerStatus(
                    config = config,
                    phase = McpPhase.ERROR,
                    error = e.message ?: e.javaClass.simpleName,
                    hasToken = hasToken,
                ),
                null,
                emptyList(),
            )
        }
    }

    /** SDK 的 `listTools` 一次只回一页；这里按 nextCursor 翻完。 */
    private suspend fun listAllTools(client: Client): List<McpToolInfo> {
        val out = mutableListOf<McpToolInfo>()
        var cursor: String? = null
        var pages = 0
        do {
            val params = cursor?.let { PaginatedRequestParams(cursor = it) }
            val page = client.listTools(ListToolsRequest(params))
            out += page.tools.map { it.toMcpToolInfo() }
            cursor = page.nextCursor?.takeIf { it.isNotBlank() }
            pages++
        } while (cursor != null && pages < MAX_TOOL_PAGES && out.size < MAX_TOOLS)
        return out.take(MAX_TOOLS)
    }

    /** 跨服务器去重工具名；MCP 原始名可能相同，模型工具名必须唯一。 */
    private fun bindBindings(connections: List<ServerConnection>): List<McpToolBinding> {
        val used = mutableSetOf<String>()
        val out = mutableListOf<McpToolBinding>()
        for (connection in connections) {
            val client = connection.client ?: continue
            for (info in connection.tools) {
                val base = McpToolNaming.exposeName(connection.status.config.name, info.name)
                val unique = McpToolNaming.unique(base, used)
                used += unique
                out += McpToolBinding(unique, connection.status.config.name, info, client)
            }
        }
        return out
    }
}

/** 生产用 Ktor 客户端：OkHttp 引擎 + SSE 插件 + 与主 HTTP 链路一致的证书信任策略。 */
private fun defaultMcpHttpClient(): HttpClient = HttpClient(OkHttp) {
    expectSuccess = false
    install(SSE)
    install(HttpTimeout) {
        connectTimeoutMillis = 15_000
        requestTimeoutMillis = 60_000
        socketTimeoutMillis = 60_000
    }
    engine {
        config {
            val tm = CompromisedCaTrustManager.shared
            val sslCtx = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(tm), null)
            }
            sslSocketFactory(sslCtx.socketFactory, tm)
        }
    }
}

/**
 * MCP 的一件工具 → 模型可调用的 [Tool]。
 *
 * 拆成独立函数（而不是塞在私有内部类里）是为了让「schema 形状 / 参数坏掉 / 工具报错 /
 * 结果截断」这几条能在 JVM 单测直接钉，不必造一个假 SettingsManager 去驱动管理器。
 */
internal fun buildMcpTool(
    exposedName: String,
    serverName: String,
    info: McpToolInfo,
    call: suspend (String, JsonObject) -> McpCallResult,
): Tool = object : Tool {
    override val name: String = exposedName

    override val schema: JsonObject = buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", exposedName)
            put(
                "description",
                "[$serverName] ${info.description}".take(McpManager.MAX_DESCRIPTION_CHARS_FOR_TOOL)
            )
            put("parameters", info.inputSchema)
        }
    }

    override suspend fun execute(argumentsJson: String): String {
        val arguments = try {
            McpJson.parseToJsonElement(argumentsJson).jsonObject
        } catch (_: Exception) {
            return ToolEnvelope.error("mcp_bad_arguments", "工具参数不是合法 JSON 对象")
        }
        return try {
            val result = call(info.name, arguments)
            val text = truncateMcpResult(result.text)
            if (result.isError) ToolEnvelope.error("mcp_tool_error", text)
            else ToolEnvelope.ok(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ToolEnvelope.error("mcp_call_failed", e.message ?: e.javaClass.simpleName)
        }
    }
}

/**
 * SDK `Tool` → 本仓工具信息。
 *
 * SDK 的 `ToolSchema` 是简化模型（type 固定 object，只保留 properties/required/$defs），
 * 因此 `additionalProperties`、顶层 `anyOf` 这类字段不会带过来；对绝大多数 MCP 工具足够。
 */
internal fun SdkTool.toMcpToolInfo(): McpToolInfo {
    val schema = buildJsonObject {
        put("type", "object")
        inputSchema.properties?.let { put("properties", it) } ?: putJsonObject("properties") {}
        inputSchema.required?.let { required ->
            put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
        }
        inputSchema.defs?.let { put("\$defs", it) }
    }
    return McpToolInfo(
        name = name,
        description = description.orEmpty(),
        inputSchema = schema,
    )
}

/** SDK 工具结果 → 本仓的纯文本结果（图片/音频/资源只留占位，不把 base64 塞进上下文）。 */
internal fun CallToolResult.toMcpCallResult(): McpCallResult {
    val text = content.joinToString("\n") { block ->
        when (block) {
            is TextContent -> block.text
            is ImageContent -> "[图片 ${block.mimeType}]"
            is AudioContent -> "[音频 ${block.mimeType}]"
            is EmbeddedResource -> when (val resource = block.resource) {
                is TextResourceContents -> resource.text
                is BlobResourceContents -> "[资源 ${resource.uri}]"
                else -> "[资源]"
            }
            is ResourceLink -> "[资源 ${block.uri}]"
            else -> "[${block.type.value}]"
        }
    }.ifBlank { structuredContent?.toString().orEmpty() }
    return McpCallResult(isError = isError == true, text = text)
}

/** 单次工具结果进上下文的上限（字符）。MCP server 可能回整页文档，不能原样塞。 */
private const val MCP_MAX_RESULT_CHARS = 24_000

private fun truncateMcpResult(text: String): String =
    if (text.length <= MCP_MAX_RESULT_CHARS) text
    else text.take(MCP_MAX_RESULT_CHARS) + "\n…（结果过长，已截断）"
