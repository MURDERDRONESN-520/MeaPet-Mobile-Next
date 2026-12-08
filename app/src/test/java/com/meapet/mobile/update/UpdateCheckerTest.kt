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

import kotlinx.serialization.SerializationException
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class UpdateCheckerTest {

    @Test
    fun `compareVersions treats v prefix as equal`() {
        assertEquals(0, UpdateChecker.compareVersions("v1.0.2", "1.0.2"))
        assertEquals(0, UpdateChecker.compareVersions("1.0.0", "v1.0.0"))
    }

    @Test
    fun `isNewer detects patch and minor bumps`() {
        assertTrue(UpdateChecker.isNewer("1.0.3", "1.0.2"))
        assertTrue(UpdateChecker.isNewer("v1.1.0", "1.0.9"))
        assertFalse(UpdateChecker.isNewer("1.0.2", "1.0.2"))
        assertFalse(UpdateChecker.isNewer("1.0.1", "1.0.2"))
    }

    @Test
    fun `compareVersions handles uneven segment counts`() {
        assertTrue(UpdateChecker.compareVersions("1.0.0.1", "1.0.0") > 0)
        assertTrue(UpdateChecker.compareVersions("1.0", "1.0.1") < 0)
    }

    // ── 平台形状 ────────────────────────────────────────
    // 夹具取自 gitee.com/api/v5/repos/oschina/gitee-cli/releases 的真实响应：
    // 顶层是数组，字段只有 id / tag_name / target_commitish / prerelease / name / body /
    // author / created_at / assets —— **没有 html_url**。

    private val giteeApi = "https://gitee.com/api/v5/repos/flexiatom/mea-pet-mobile-fork-fo-pr/releases"

    private fun giteeArray(vararg tags: Pair<String, Boolean>) =
        "[" + tags.joinToString(",") { (tag, pre) ->
            """{"id":1,"tag_name":"$tag","prerelease":$pre,"name":"$tag 说明","body":"正文","assets":[]}"""
        } + "]"

    @Test
    fun `gitee 数组没有 html_url 时给实测存在的列表页而不是编造的发行版页`() {
        val r = UpdateChecker.readReleases(giteeArray("v1.8.0" to false), giteeApi).single()
        assertEquals("1.8.0", r.versionName)
        // /releases/tag/{tag} 与 /releases/{id} 实测都被 302 到 repository/archive（不存在的 tag 也照样 302），
        // 那不是我能在应用里打开的页面；只有列表页实测 200。
        assertEquals("https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr/releases", r.htmlUrl)
    }

    @Test
    fun `gitee 数组按版本取最大者而不是按位置取首尾`() {
        // 真实接口是升序，这里故意给降序：按位置取会拿到 0.9.0，按版本取才是 0.10.0。
        val body = giteeArray("v0.10.0" to false, "v0.9.0" to false)
        val picked = UpdateChecker.readReleases(body, giteeApi).maxWith { a, b ->
            UpdateChecker.compareVersions(a.versionName, b.versionName)
        }
        assertEquals("0.10.0", picked.versionName)
    }

    @Test
    fun `预发布与草稿都不算正式版`() {
        val withPre = UpdateChecker.readReleases(giteeArray("v2.0.0-rc" to true, "v1.8.0" to false), giteeApi)
        assertEquals(listOf("1.8.0"), withPre.map { it.versionName })

        val draft = """[{"tag_name":"v9.9.9","draft":true,"html_url":"https://x/9"}]"""
        assertTrue(UpdateChecker.readReleases(draft, giteeApi).isEmpty())
    }

    @Test
    fun `空数组是还没发版而不是解析失败`() {
        // 实测：仓库建好但没发版时 Gitee 回 200 + []
        assertTrue(UpdateChecker.readReleases("[]", giteeApi).isEmpty())
    }

    @Test
    fun `github 单对象形状仍按原样吃`() {
        val gh = """{"tag_name":"v1.8.0","html_url":"https://github.com/o/r/releases/tag/v1.8.0","name":"1.8.0"}"""
        val r = UpdateChecker.readReleases(gh, "https://api.github.com/repos/o/r/releases/latest").single()
        assertEquals("https://github.com/o/r/releases/tag/v1.8.0", r.htmlUrl)
    }

    @Test
    fun `解不出 JSON 时抛出而不是静默给出空清单`() {
        // check() 把异常收成「解析版本信息失败」，把空收成「尚未发布正式版本」——
        // 这里钉住 readReleases 自己不吞异常。
        assertFailsWith<SerializationException> { UpdateChecker.readReleases("不是 json", giteeApi) }
    }

    @Test
    fun `github 的 API 版本头不发给别的平台`() {
        val gh = UpdateChecker.apiHeaders("https://api.github.com/repos/o/r/releases/latest")
        assertEquals("2022-11-28", gh["X-GitHub-Api-Version"])
        assertEquals("application/vnd.github+json", gh["Accept"])

        val gitee = UpdateChecker.apiHeaders(giteeApi)
        assertFalse(gitee.containsKey("X-GitHub-Api-Version"))
        assertEquals("application/json", gitee["Accept"])
    }
}
