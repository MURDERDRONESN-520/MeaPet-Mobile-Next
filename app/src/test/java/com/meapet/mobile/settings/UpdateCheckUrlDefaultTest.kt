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
