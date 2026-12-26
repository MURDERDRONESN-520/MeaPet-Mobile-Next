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

package com.meapet.mobile.screen

import android.graphics.Bitmap
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.vision.ocr.OcrPageResult
import com.meapet.mobile.vision.ocr.PpOcrEngine
import com.meapet.mobile.vision.readers.LocalVlmReader
import com.meapet.mobile.vision.readers.OcrReader
import com.meapet.mobile.vision.engine.SmolVlmEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 同源一帧（unified-vision-module 阶段 5，反证 R5 的收帧）的回归钉：
 *
 * 旧形状：`readScreen` 内 OCR 与本地识图各调一次 `captureScreenBitmap`（反证坐实共 4 处取帧调用）。
 * 新形状：一次 `readScreen` 只取**一帧**，OCR 与本地识图看的是同一块 Bitmap——
 * 两条像素通道同刻、少一次带超时的跨进程截屏。取帧失败两路各自如实降级、不整趟退出。
 *
 * 桩形：Robolectric 真 Context + 真 Service mock（桩 captureScreenBitmap 计数与返回位图），
 * reader 桩引擎（OCR 返回固定行、VLM 返回固定描述）。
 */
@RunWith(RobolectricTestRunner::class)
class ScreenFrameSharingTest {

    private fun settings(ocr: Boolean, vision: Boolean, local: Boolean): SettingsManager {
        val sm = mock<SettingsManager>()
        wheneverBlocking { sm.isScreenRecognitionEnabled() }.thenReturn(true)
        wheneverBlocking { sm.getScreenRecognitionBlacklist() }.thenReturn(emptySet())
        wheneverBlocking { sm.isScreenOcrEnabled() }.thenReturn(ocr)
        wheneverBlocking { sm.isScreenVisionEnabled() }.thenReturn(vision)
        wheneverBlocking { sm.isScreenLocalVisionEnabled() }.thenReturn(local)
        return sm
    }

    private fun ocrReader(lines: List<String>): Pair<OcrReader, MutableList<Bitmap>> {
        val engine = mock<PpOcrEngine>()
        // recognize(src, skipTopOverride)：Kotlin 默认参数在桩里也要按 arity 全给 matcher（skipTop 可为 null）
        wheneverBlocking { engine.recognize(any(), anyOrNull()) }.thenReturn(
            OcrPageResult(lines, emptyList(), true, 1, 1, 0, 0, 0, 0, 0, 120, 60)
        )
        val seen = mutableListOf<Bitmap>()
        return Pair(OcrReader { engine }, seen)
    }

    private fun controller(
        svc: ScreenRecognitionService,
        sm: SettingsManager,
        ocr: OcrReader,
        vlm: LocalVlmReader?,
    ): ScreenRecognitionController {
        val gate = ScreenRecognitionGate(sm)
        // precheck 的读取目标：root 桩是 null，靠 gate 快照兜底——先喂一个放行前台
        gate.evaluate("com.example.target")
        val controller = ScreenRecognitionController(
            RuntimeEnvironment.getApplication(),
            gate,
            sm,
            com.meapet.mobile.screen.whitelist.EntryHealth(),
            ocrReader = ocr,
            localVlmReader = vlm,
        )
        controller.attach(svc)
        return controller
    }

    /** 真 Bitmap（Robolectric 下可创建）——钉的是「同一对象」而不是「内容相同」。 */
    private fun frame(): Bitmap = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888)

    private fun stubService(frame: Bitmap?): Pair<ScreenRecognitionService, IntArray> {
        val svc = mock<ScreenRecognitionService>()
        val calls = IntArray(1)
        wheneverBlocking { svc.captureScreenBitmap() }.thenAnswer {
            calls[0]++
            frame
        }
        whenever(svc.rootInActiveWindow).thenReturn(null)
        return Pair(svc, calls)
    }

    @Test
    fun `OCR开+本地识图开_一次读取只取一帧`() = runBlocking {
        val bmp = frame()
        val (svc, calls) = stubService(bmp)
        val (ocr, seenOcr) = ocrReader(listOf("OCR行"))
        val vlmEngine = mock<SmolVlmEngine>()
        whenever(vlmEngine.describe(any(), anyInt())).thenReturn("看到一张图")
        val vlm = LocalVlmReader { vlmEngine }
        val ctrl = controller(svc, settings(ocr = true, vision = true, local = true), ocr, vlm)

        val read = ctrl.readScreen()

        assertEquals("一次 readScreen 只许取一帧（同源一帧）", 1, calls[0])
        assertTrue(read is ScreenRead.Ok)
        val text = (read as ScreenRead.Ok).text
        assertTrue("OCR 段应在：$text", text.contains("OCR行"))
        assertTrue("本地识图段应在：$text", text.contains("看到一张图"))
    }

    @Test
    fun `OCR与本地识图看到的是同一块位图`() = runBlocking {
        val bmp = frame()
        val (svc, _) = stubService(bmp)
        val seenByOcr = mutableListOf<Bitmap>()
        val engine = mock<PpOcrEngine>()
        wheneverBlocking { engine.recognize(any(), anyOrNull()) }.thenAnswer { inv ->
            seenByOcr.add(inv.getArgument(0))
            OcrPageResult(listOf("OCR行"), emptyList(), true, 1, 1, 0, 0, 0, 0, 0, 120, 60)
        }
        val seenByVlm = mutableListOf<Bitmap>()
        val vlmEngine = mock<SmolVlmEngine>()
        whenever(vlmEngine.describe(any(), anyInt())).thenAnswer { inv ->
            seenByVlm.add(inv.getArgument(0))
            "看到一张图"
        }
        val ctrl = controller(
            svc, settings(ocr = true, vision = true, local = true),
            OcrReader { engine }, LocalVlmReader { vlmEngine },
        )

        ctrl.readScreen()

        assertNotNull(seenByOcr.firstOrNull())
        assertNotNull(seenByVlm.firstOrNull())
        assertTrue(
            "OCR 与本地识图必须看同一帧（同源一帧），不是各取一次",
            seenByOcr.first() === bmp && seenByVlm.first() === bmp,
        )
    }

    @Test
    fun `取帧失败_两路各自如实降级不整趟退出`() = runBlocking {
        val (svc, calls) = stubService(null)
        val (ocr, _) = ocrReader(listOf("不该被用"))
        val vlmEngine = mock<SmolVlmEngine>()
        val ctrl = controller(svc, settings(ocr = true, vision = true, local = true), ocr, LocalVlmReader { vlmEngine })

        val read = ctrl.readScreen()

        assertEquals("取帧也只试一次", 1, calls[0])
        // 无无障碍文字 + OCR 无帧 + 本地识图如实说明取帧失败 → 合成里只剩本地识图那句降级话
        assertTrue(
            "本地识图必须明说没取到画面（不许无声降级）",
            read is ScreenRead.Ok && (read as ScreenRead.Ok).text.contains("这一屏没取到画面"),
        )
    }

    @Test
    fun `两路都不需要像素时不取帧`() = runBlocking {
        val (svc, calls) = stubService(frame())
        val (ocr, _) = ocrReader(listOf("OCR行"))
        val ctrl = controller(svc, settings(ocr = false, vision = false, local = false), ocr, null)

        val read = ctrl.readScreen()

        assertEquals("OCR 关 + 本地识图关：绝不截屏", 0, calls[0])
        assertTrue(read is ScreenRead.Empty)
    }
}
