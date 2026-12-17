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

import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.runner.RunWith

/**
 * pet-form-cold-start-fix 的时序契约（JVM 钉，真机读数见 evidence）。
 *
 * 病根：`PetFiles.source` 的初值是内置，定源（applyInitialForm）过去在 Application.onCreate
 * 主线程抢跑——那时 DataStore 快照还没就绪，getPetForm() 落空快照的 ""，
 * resolve 定成内置，之后无重放路径，于是「选了非内置立绘、冷启动加载的却是内置」。
 *
 * 修法是「定源前 gate awaitLoaded + GL 排解析前 gate initialApplied」。这一格钉的是
 * **信号本身的契约**，它才是两条 GL 链（主界面 loadLoop / 悬浮窗建窗）不误读内置初值的依据：
 * ① 定源未完成时 await 挂起——GL 首帧会等，不会抢跑到内置；
 * ② 定源完成后 await 立即返回——不会把首帧永久拖住；
 * ③ 内置用户（form=""）定源照样完成信号——不选立绘的人冷启动不因新 gate 卡住。
 */
// application 显式裸 Application：isIncludeAndroidResources 开了之后 Robolectric 读真 manifest，
// 默认实例化 MeaPetApplication，其 warmUp 提前 complete initialApplied，
// 会让「定源未完成前首帧信号挂起」这条断言假红（2026-12-13 实测过同款）。
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PetFormApplierTimingTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() = PetFormApplier.resetForTest()

    @After
    fun tearDown() = PetFormApplier.resetForTest()

    /** 造一个可被 resolve 认作 Live2d 的导入形象目录（meta.json + mea.model3.json）。 */
    private fun materializeForm(id: String) {
        val dir = File(PetFiles.root(context), id)
        dir.mkdirs()
        File(dir, PetFormStore.META).writeText("{}")
        File(dir, "mea.model3.json").writeText("{}")
    }

    @Test
    fun 定源未完成前首帧信号挂起() = runTest {
        // 还没 applyInitialForm：PetFiles 停在内置初值，GL 若此刻排解析就会加载内置（症状本体）。
        assertFalse("定源前 PetFiles 是内置初值", PetFiles.hasOverride())
        var returned = false
        val waiter = launch {
            PetFormApplier.awaitInitialFormApplied()
            returned = true
        }
        // 跑空事件循环让 waiter 有机会前进；它不该前进（信号未完成）。
        testScheduler.advanceUntilIdle()
        assertFalse("定源未完成时 await 必须挂起——GL 首帧才不会抢跑到内置", returned)
        waiter.cancel()
    }

    @Test
    fun 定源完成后信号立即放行且来源为选中形象() = runTest {
        materializeForm("chosen")
        PetFormApplier.applyInitialForm(context, "live2d:chosen")
        val returned = AtomicBoolean(false)
        val waiter = launch {
            PetFormApplier.awaitInitialFormApplied()
            returned.set(true)
        }
        testScheduler.advanceUntilIdle()
        assertTrue("定源完成后 await 立即返回——首帧不永久拖住", returned.get())
        assertTrue("定源把来源从内置换成选中形象", PetFiles.hasOverride())
    }

    @Test
    fun 内置用户定源完成信号不挂起首帧() = runTest {
        // form=""（默认）：resolve 落内置，但信号照样 complete——
        // 不选立绘的用户不能因为新 gate 永远等下去。
        PetFormApplier.applyInitialForm(context, "")
        val returned = AtomicBoolean(false)
        val waiter = launch {
            PetFormApplier.awaitInitialFormApplied()
            returned.set(true)
        }
        testScheduler.advanceUntilIdle()
        assertTrue("内置用户定源后信号完成，首帧照常加载内置不卡住", returned.get())
        assertFalse("内置用户无 override", PetFiles.hasOverride())
    }

    @Test
    fun 定源失败也必须放行首帧信号() = runTest {
        // initialApplied 是两条 GL 链的硬闸：complete 在 applyInitialForm 的 finally 里，
        // 定源哪怕抛异常也放行——否则首帧永久等待、立绘干脆不加载，比原来「定成内置」更糟。
        // 这里用「不存在的形象 id」构造最接近失败的输入：resolve 回落内置、信号照样 complete。
        PetFormApplier.applyInitialForm(context, "live2d:does-not-exist")
        val returned = AtomicBoolean(false)
        val waiter = launch {
            PetFormApplier.awaitInitialFormApplied()
            returned.set(true)
        }
        testScheduler.advanceUntilIdle()
        assertTrue("定源失败时信号必须 complete，首帧不永久等待", returned.get())
        assertFalse("回落内置", PetFiles.hasOverride())
    }
}
