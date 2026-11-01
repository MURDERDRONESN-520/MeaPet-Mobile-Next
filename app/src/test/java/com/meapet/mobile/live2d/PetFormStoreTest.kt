package com.meapet.mobile.live2d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纹理降采样的两条铁律（用户 2026-10-31 裁）：
 * ① 用户可以把上限继续调低；② 永远不许高于默认上限。
 * 另外按 4K 模型的实际读数锁住"自动缩到机器扛得住"这条算术。
 */
class PetFormStoreTest {

    @Test
    fun userCannotRaiseAboveDefault() {
        assertEquals(PetFormStore.DEFAULT_MAX_EDGE, PetFormStore.clampMaxEdge(4096))
        assertEquals(PetFormStore.DEFAULT_MAX_EDGE, PetFormStore.clampMaxEdge(Int.MAX_VALUE))
        assertEquals(1024, PetFormStore.clampMaxEdge(1024))
        assertEquals(PetFormStore.MIN_MAX_EDGE, PetFormStore.clampMaxEdge(64))
        assertEquals(PetFormStore.MIN_MAX_EDGE, PetFormStore.clampMaxEdge(-1))
    }

    @Test
    fun effectiveEdgeRespectsBudgetAndIsPowerOfTwo() {
        // 5 张纹理：预算允许 2048，就用满
        assertEquals(2048, PetFormStore.effectiveEdge(2048, 5))
        // 11/13 张 4K（云吞/玳瑁）：预算把单边压到 1024
        assertEquals(1024, PetFormStore.effectiveEdge(2048, 11))
        assertEquals(1024, PetFormStore.effectiveEdge(2048, 13))
        // 用户调低：以用户值为准，且仍是 2 的幂
        assertEquals(512, PetFormStore.effectiveEdge(512, 5))
        assertEquals(1024, PetFormStore.effectiveEdge(1024, 5))
        // 极端张数也不会小于下限
        assertEquals(PetFormStore.MIN_MAX_EDGE, PetFormStore.effectiveEdge(2048, 400))
    }

    @Test
    fun budgetKeepsEstimatedVramUnderControl() {
        for (count in intArrayOf(1, 2, 5, 8, 11, 13, 20)) {
            val edge = PetFormStore.effectiveEdge(2048, count)
            val vram = count.toLong() * edge.toLong() * edge * 4L * 4L / 3L
            assertTrue("$count 张 / 单边 $edge 的估算显存 $vram 超出预算", vram <= 130L * 1024 * 1024)
        }
    }
}
