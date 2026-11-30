package com.meapet.mobile.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 更新检查地址预填（2026-12-01 人裁）：出厂指向本 fork 自己的 Gitee 发布线，
 * 用户可清空=不检查。钉死常量，防回退到空串或指错仓库。
 */
class UpdateCheckUrlDefaultTest {

    @Test
    fun `预填地址指向本fork的Gitee releases API`() {
        val url = SettingsKeys.Defaults.UPDATE_CHECK_URL
        assertEquals(
            "https://gitee.com/api/v5/repos/flexiatom/mea-pet-mobile-fork-fo-pr/releases",
            url,
        )
        assertTrue(url.startsWith("https://gitee.com/api/v5/repos/"))
        assertTrue(url.endsWith("/releases"))
    }
}
