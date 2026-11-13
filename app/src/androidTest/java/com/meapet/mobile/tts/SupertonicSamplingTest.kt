package com.meapet.mobile.tts

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.meapet.mobile.tts.model.TtsModelManager
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Supertonic 生产管线抽样测试（L5-G #179，替代一次性 bench 桩 #186）。
 *
 * 走**正式路径**：[TtsModelManager] 就绪判定 + [SupertonicEngine]（best-of-4 自适应选种、
 * 8 步去噪、44.1kHz 出波），对 12 句抽样文本逐句合成 WAV，落 `filesDir/st_sampling/`
 * 供 adb pull 后人工听觉复核（第三轮抽样）。
 *
 * 模型不经 APK 分发：测试前把官方七件放到 `filesDir/tts_model/supertonic/`
 * （run-as 拷贝或走应用内下载/zip 导入均可）；未就绪则整类跳过。
 */
@RunWith(AndroidJUnit4::class)
class SupertonicSamplingTest {

    companion object {
        private const val TAG = "SupertonicSampling"
        private val SAMPLES = listOf(
            "dollar" to "It costs $3.50 today.",
            "date" to "Today is 2026-11-13.",
            "doctor" to "Dr. Smith will see you now.",
            "mount" to "We climbed Mt. Fuji last year.",
            "ordinal" to "This is the 3rd time I told you.",
            "percent" to "Battery is at 85 percent.",
            "version" to "My app version is 1.8.0.",
            "wifi" to "Connect to the Wi-Fi network please.",
            "temp" to "It is 25 degrees outside.",
            "time" to "The meeting starts at 9:30 am.",
            "number" to "I have 2 cats and 10 fish.",
            "abbrev" to "e.g. this and i.e. that."
        )
    }

    @Test
    fun synthesizeSamples() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val modelManager = TtsModelManager(ctx)
        assumeTrue("supertonic 包未就绪，跳过抽样", modelManager.isEnglishModelReady())
        val engine = SupertonicEngine(modelManager)

        val dir = File(ctx.filesDir, "st_sampling").apply { mkdirs() }
        val report = StringBuilder()
        val pieces = ArrayList<FloatArray>()
        pieces.add(FloatArray((0.35 * SupertonicEngine.SAMPLE_RATE).toInt()))
        try {
            for ((name, text) in SAMPLES) {
                val t0 = SystemClock.elapsedRealtime()
                val audio = engine.synthesize(text)
                val ms = SystemClock.elapsedRealtime() - t0
                val sec = audio.size.toDouble() / SupertonicEngine.SAMPLE_RATE
                val line = "case=%s inferMs=%d audio=%.2fs rtf=%.2f".format(name, ms, sec, ms / 1000.0 / sec)
                Log.i(TAG, line)
                report.append(line).append('\n')
                if (audio.isEmpty()) continue
                pieces.add(audio.map { it.coerceIn(-1f, 1f) }.toFloatArray())
                pieces.add(FloatArray((0.35 * SupertonicEngine.SAMPLE_RATE).toInt()))
                writeWav(File(dir, "sample_$name.wav"), audio)
            }
            val total = pieces.sumOf { it.size }
            val all = FloatArray(total)
            var off = 0
            for (p in pieces) {
                p.copyInto(all, off)
                off += p.size
            }
            writeWav(File(dir, "ALL_samples.wav"), all)
        } finally {
            engine.close()
        }
        File(dir, "report.txt").writeText(report.toString())
        Log.i(TAG, "抽样完成 -> ${dir.absolutePath}")
    }

    private fun writeWav(f: File, audio: FloatArray) {
        val pcm = ShortArray(audio.size)
        for (i in audio.indices) pcm[i] = (audio[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        val rate = SupertonicEngine.SAMPLE_RATE
        val header = ByteArray(44)
        val dataLen = pcm.size * 2
        fun put(off: Int, s: String) = s.toByteArray(Charsets.US_ASCII).copyInto(header, off)
        fun putI(off: Int, v: Int) {
            header[off] = (v and 0xff).toByte()
            header[off + 1] = ((v shr 8) and 0xff).toByte()
            header[off + 2] = ((v shr 16) and 0xff).toByte()
            header[off + 3] = ((v shr 24) and 0xff).toByte()
        }
        put(0, "RIFF"); putI(4, 36 + dataLen); put(8, "WAVE")
        put(12, "fmt "); putI(16, 16); header[20] = 1; header[22] = 1
        putI(24, rate); putI(28, rate * 2); header[32] = 2; header[34] = 16
        put(36, "data"); putI(40, dataLen)
        f.outputStream().use { o ->
            o.write(header)
            for (v in pcm) {
                o.write(v.toInt() and 0xff)
                o.write((v.toInt() shr 8) and 0xff)
            }
        }
    }
}
