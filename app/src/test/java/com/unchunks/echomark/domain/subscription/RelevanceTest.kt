package com.unchunks.echomark.domain.subscription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 購読の新着の AI の関連度の計算。 */
class RelevanceTest {

    private val x = floatArrayOf(1f, 0f, 0f)
    private val y = floatArrayOf(0f, 1f, 0f)
    private val xy = floatArrayOf(1f, 1f, 0f)

    @Test
    fun コサイン類似度() {
        assertEquals(1.0, Relevance.cosine(x, floatArrayOf(3f, 0f, 0f)), 1e-9)
        assertEquals(0.0, Relevance.cosine(x, y), 1e-9)
        assertEquals(-1.0, Relevance.cosine(x, floatArrayOf(-1f, 0f, 0f)), 1e-9)
        assertEquals(0.0, Relevance.cosine(x, floatArrayOf(0f, 0f, 0f)), 1e-9)
        assertEquals(0.0, Relevance.cosine(x, floatArrayOf(1f, 0f)), 1e-9)
    }

    @Test
    fun テーマも残した記事も無ければ判定しない() {
        assertNull(Relevance.score(x, topic = null, kept = emptyList(), dismissed = listOf(x)))
    }

    @Test
    fun テーマと残した記事のうちいちばん近いもので決める() {
        assertEquals(1.0, Relevance.score(x, topic = y, kept = listOf(x), dismissed = emptyList())!!, 1e-9)
        assertEquals(0.0, Relevance.score(x, topic = y, kept = emptyList(), dismissed = emptyList())!!, 1e-9)
    }

    @Test
    fun 捨てた記事のほうが近ければその差だけ下げる() {
        val near = Relevance.cosine(xy, x)
        // テーマ x より、捨てた y のほうが同じくらい近い → 下げない
        assertEquals(near, Relevance.score(xy, topic = x, kept = emptyList(), dismissed = listOf(y))!!, 1e-9)
        // 捨てたものと同じ → テーマへの近さ 0 から 1 だけ下げる
        assertEquals(-1.0, Relevance.score(y, topic = x, kept = emptyList(), dismissed = listOf(y))!!, 1e-9)
    }

    @Test
    fun 記事どうしの近さは差し引いてからテーマとの近さと比べる() {
        // 残した記事とだけ比べるとき
        assertEquals(0.9, Relevance.score(x, null, listOf(x), emptyList(), documentOffset = 0.1)!!, 1e-9)
        // テーマとの近さからは引かない
        assertEquals(1.0, Relevance.score(x, x, listOf(x), emptyList(), documentOffset = 0.1)!!, 1e-9)
        // 捨てた記事との近さからも引く: 残した記事と同じ近さなら下げない
        assertEquals(0.9, Relevance.score(x, null, listOf(x), listOf(x), documentOffset = 0.1)!!, 1e-9)
    }

    @Test
    fun 強さごとの境目は基準からずらす() {
        assertEquals(0.5, Relevance.threshold(0.5, RelevanceLevel.STANDARD), 1e-9)
        assertTrue(Relevance.threshold(0.5, RelevanceLevel.LOOSE) < 0.5)
        assertTrue(Relevance.threshold(0.5, RelevanceLevel.STRICT) > 0.5)
        assertEquals(RelevanceLevel.OFF, RelevanceLevel.of("UNKNOWN"))
        assertEquals(RelevanceLevel.STRICT, RelevanceLevel.of("STRICT"))
    }
}
