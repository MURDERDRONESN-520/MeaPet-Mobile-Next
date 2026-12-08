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

package com.meapet.mobile.update

import android.util.Log
import com.meapet.mobile.R
import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.core.runCatchingLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.meapet.mobile.client.HttpMethod
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.KtorHttpClientEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 从代码托管平台的 Releases 接口检测应用更新。
 *
 * 地址由用户在关于页自填（完整 releases API URL），**空 = 不检查**——
 * 这里不再有出厂默认值：上一版由 BuildConfig.GIT_REPO_URL 派生并回落到上游作者的仓库，
 * 于是这个 fork 的更新请求默认发去了别人的仓库（用户 2026-11-04 裁「让用户自己填」）。
 *
 * 两种平台形状都吃（本社区版的发布线在 Gitee，而解析原先只认 GitHub 那一种）：
 * GitHub 的 `/releases/latest` 返回**单个对象**、带 `html_url`；
 * Gitee 的 `/releases` 返回**数组**、**没有 `html_url`**、且实测按版本**升序**排
 * （oschina/gitee-cli 实测 v0.1.0 在首、v0.3.3 在末）。所以数组不能取首项，取版本最大者。
 */
class UpdateChecker(
    private val currentVersionProvider: () -> String,
    private val text: (res: Int, args: Array<out Any?>) -> String,
    private val engine: HttpClientEngine = KtorHttpClientEngine(),
) {

    /**
     * 查询最新正式版并与本地 [currentVersionProvider] 比较。
     * 网络/解析失败时返回 [UpdateCheckResult.Failed]，不抛异常。
     */
    suspend fun check(releasesUrl: String): UpdateCheckResult {
        val current = currentVersionProvider().ifBlank { "0.0.0" }
        return try {
            val response = engine.execute(
                HttpRequest(
                    method = HttpMethod.GET,
                    url = releasesUrl,
                    headers = apiHeaders(releasesUrl)
                )
            )
            if (response.statusCode == 404) {
                return UpdateCheckResult.Failed(text(R.string.update_no_releases_yet, emptyArray()))
            }
            if (response.statusCode !in 200..299) {
                return UpdateCheckResult.Failed(text(R.string.update_check_http_failed_fmt, arrayOf(response.statusCode)))
            }
            // JSON 解析（首次还含 JsonElement 等类初始化）挪到后台：check() 的调用方
            // 常在 Dispatchers.Main 上（启动时静默检测），别让解析占用主线程。
            val parsed = withContext(Dispatchers.Default) {
                runCatchingLog(TAG) { readReleases(response.bodyAsText(), releasesUrl) }
            } ?: return UpdateCheckResult.Failed(text(R.string.update_parse_failed, emptyArray()))
            if (parsed.isEmpty()) {
                // 空清单与解不出来是两回事：Gitee 上仓库建好但还没发版时返回 200 + []（实测）。
                // 报「解析失败」会让人以为地址填错了，而实际只是还没发版。
                return UpdateCheckResult.Failed(text(R.string.update_no_releases_yet, emptyArray()))
            }
            val release = parsed.maxWith { a, b -> compareVersions(a.versionName, b.versionName) }
            if (isNewer(release.versionName, current)) {
                UpdateCheckResult.UpdateAvailable(release = release, currentVersion = current)
            } else {
                UpdateCheckResult.UpToDate(currentVersion = current)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "update check failed: ${e.message}")
            UpdateCheckResult.Failed(e.message ?: text(R.string.update_network_failed, emptyArray()))
        }
    }

    fun close() {
        engine.close()
    }

    companion object {
        private const val TAG = "UpdateChecker"

        private val json = Json { ignoreUnknownKeys = true }

        /**
         * GitHub 要求带 API 版本头，Gitee 不需要（带了也不认）。
         * 这里按主机给：非 GitHub 的地址只声明要 JSON，不把 GitHub 的头发给别人。
         */
        internal fun apiHeaders(url: String): Map<String, String> {
            val github = url.contains("github.")
            return buildList {
                add("Accept" to if (github) "application/vnd.github+json" else "application/json")
                add("User-Agent" to "MeaPet-Android")
                if (github) add("X-GitHub-Api-Version" to "2022-11-28")
            }.toMap()
        }

        /**
         * 把返回体读成候选正式版列表：单对象（GitHub `/releases/latest`）与数组
         * （Gitee `/releases`、GitHub `/releases`）都吃。
         *
         * 数组为空时返回空列表——那不是解析失败，是还没发版。
         * 预发布（prerelease）与草稿（draft）都不算正式版；缺这俩字段按非预发布处理，
         * 因为平台会给它们默认值，而老接口曾返回过不带该字段的对象。
         */
        internal fun readReleases(body: String, requestUrl: String): List<AppRelease> {
            val root = json.parseToJsonElement(body)
            val elements = if (root is kotlinx.serialization.json.JsonArray) root.toList() else listOf(root)
            return elements.mapNotNull { el ->
                val obj = el.jsonObject
                if (obj["prerelease"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() == true) return@mapNotNull null
                if (obj["draft"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() == true) return@mapNotNull null
                val tagName = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (tagName.isEmpty()) return@mapNotNull null
                val htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    .ifBlank { releasesPageUrl(requestUrl) ?: return@mapNotNull null }
                AppRelease(
                    tagName = tagName,
                    versionName = tagName.removePrefix("v").removePrefix("V"),
                    htmlUrl = htmlUrl,
                    name = obj["name"]?.jsonPrimitive?.contentOrNull,
                    body = obj["body"]?.jsonPrimitive?.contentOrNull
                )
            }
        }

        /**
         * Gitee 的 release 对象里没有 `html_url`（实测字段清单：assets / author / body /
         * created_at / id / name / prerelease / tag_name / target_commitish）。
         *
         * 试过拼单个发行版的页面：`/releases/tag/{tag}` 与 `/releases/{id}` 都会被 302 到
         * `repository/archive/…`（**且不存在的 tag 也一样 302**，那根本不是发行版页面），
         * `/repository/release/{tag}` 直接 404。所以这里只给**实测 200** 的发行版列表页，
         * 不编一个看起来对的地址。
         */
        private fun releasesPageUrl(apiUrl: String): String? {
            val m = Regex("^(https?://[^/]+)/api/v\\d+/repos/([^/]+)/([^/]+)(?:/.*)?$").find(apiUrl.trim())
                ?: return null
            return "${m.groupValues[1]}/${m.groupValues[2]}/${m.groupValues[3]}/releases"
        }

        /** 去掉前缀 `v`/`V` 后的语义化版本比较；remote > local 时为 true。 */
        fun isNewer(remoteVersion: String, localVersion: String): Boolean =
            compareVersions(remoteVersion, localVersion) > 0

        fun compareVersions(a: String, b: String): Int {
            val pa = versionParts(a)
            val pb = versionParts(b)
            val n = maxOf(pa.size, pb.size)
            for (i in 0 until n) {
                val da = pa.getOrElse(i) { 0 }
                val db = pb.getOrElse(i) { 0 }
                if (da != db) return da.compareTo(db)
            }
            return 0
        }

        private fun versionParts(version: String): List<Int> =
            version.trim()
                .removePrefix("v")
                .removePrefix("V")
                .split('.', '-', '_')
                .map { segment ->
                    segment.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
                }
                .ifEmpty { listOf(0) }
    }
}

/** 代码托管平台上的一个正式版发布信息。 */
data class AppRelease(
    val tagName: String,
    val versionName: String,
    /** 发行版页面地址。Gitee 的接口不给这个字段，由 releases 列表页推导（见 [UpdateChecker]）。 */
    val htmlUrl: String,
    val name: String? = null,
    val body: String? = null
)

/** 检测更新结果。 */
sealed interface UpdateCheckResult {
    data class UpdateAvailable(
        val release: AppRelease,
        val currentVersion: String
    ) : UpdateCheckResult

    data class UpToDate(val currentVersion: String) : UpdateCheckResult

    data class Failed(val message: String) : UpdateCheckResult
}
