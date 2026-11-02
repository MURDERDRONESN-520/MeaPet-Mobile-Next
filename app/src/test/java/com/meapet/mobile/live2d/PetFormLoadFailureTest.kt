package com.meapet.mobile.live2d

import java.io.IOException
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PetFormLoadFailure] 是**给用户看**的一句话，所以这里钉三件事：
 * 不把绝对路径甩到界面上、异常没带 message 时也要有话说、以及它必须能被清掉
 * （清了之后设置页那行红字要跟着消失，不然一次失败会赖一辈子）。
 */
class PetFormLoadFailureTest {

    @After
    fun tearDown() {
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
        assertTrue(PetFormLoadFailure.reason.value!!.contains("内置模型"))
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
