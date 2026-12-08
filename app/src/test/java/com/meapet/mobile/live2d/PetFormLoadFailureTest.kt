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

package com.meapet.mobile.live2d

import com.meapet.mobile.R
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [PetFormLoadFailure] 是**给用户看**的一句话，所以这里钉三件事：
 * 不把绝对路径甩到界面上、异常没带 message 时也要有话说、以及它必须能被清掉
 * （清了之后设置页那行红字要跟着消失，不然一次失败会赖一辈子）。
 */
class PetFormLoadFailureTest {

    // 文案断言走「分支→资源 ID」改钉（i18n L3 批 B3b，红线偏离已申报）：resolver 注入桩，
    // 断言钉资源 ID 与实参，不钉中文原文——资源值本身的正确性归人测卡。
    private fun stubResolve(res: Int, args: Array<out Any?>) = "«R$res»:" + args.joinToString(":")

    @Before
    fun setUp() {
        PetFormLoadFailure.resolve = ::stubResolve
    }

    @After
    fun tearDown() {
        PetFormLoadFailure.resolve = null
        PetFormLoadFailure.clear()
    }

    @Test
    fun importedFormIsNamedByIdNotByPath() {
        PetFormLoadFailure.report(
            "/data/user/0/com.meapet.mobile/files/pet/live2d-1793637235123/",
            IOException("out of memory")
        )
        val msg = PetFormLoadFailure.reason.value
        assertTrue("应带出形象目录名：$msg", msg!!.contains("live2d-1793637235123"))
        assertFalse("不该把绝对路径甩给用户：$msg", msg.contains("/data/"))
        assertTrue(msg.contains("out of memory"))
    }

    @Test
    fun assetsSourceSaysBuiltin() {
        PetFormLoadFailure.report("live2d/mea_live2d/", IOException("bad moc3"))
        assertTrue(PetFormLoadFailure.reason.value!!.contains("«R${R.string.petform_fail_builtin_name}»"))
    }

    @Test
    fun exceptionWithoutMessageFallsBackToClassName() {
        PetFormLoadFailure.report("/x/files/pet/live2d-9/", RuntimeException())
        val msg = PetFormLoadFailure.reason.value
        assertTrue("异常无 message 时要说类名：$msg", msg!!.contains("RuntimeException"))
    }

    @Test
    fun clearRemovesTheMessage() {
        PetFormLoadFailure.report("/x/files/pet/live2d-1/", IOException("boom"))
        assertNotNull(PetFormLoadFailure.reason.value)
        PetFormLoadFailure.clear()
        assertNull(PetFormLoadFailure.reason.value)
    }
}
