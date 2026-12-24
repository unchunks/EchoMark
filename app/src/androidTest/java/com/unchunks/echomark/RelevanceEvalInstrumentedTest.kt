package com.unchunks.echomark

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.unchunks.components.core.DefaultDispatcherProvider
import com.unchunks.components.embedding.EmbeddingUnavailableException
import com.unchunks.components.embedding.OnDeviceEmbeddingProvider
import com.unchunks.echomark.data.ai.model.EmbeddingModelManager
import com.unchunks.echomark.domain.provider.EmbeddingModels
import com.unchunks.echomark.domain.subscription.Relevance
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 購読のテーマと新着の近さ([Relevance])を、いま有効な埋め込みモデルで測る。境目(minRagSimilarity と RelevanceLevel)を決めるため。
 * 評価データは app/src/test/resources/eval/subscription_relevance.json。関連あり・近いが求めていないもの(near)・別のテーマの記事に分けて、
 * 近さの分布と、境目ごとに「関連が低い」へ分ける割合を Logcat(タグ RelevanceEval)に出す。モデルが無ければ skip。手順は docs/embedding-evaluation.md
 */
@RunWith(AndroidJUnit4::class)
class RelevanceEvalInstrumentedTest {

    @Test
    fun テーマとの近さの分布を測る() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val dispatchers = DefaultDispatcherProvider()
        val modelManager = EmbeddingModelManager(target, WorkManager.getInstance(target), dispatchers)
        val provider = OnDeviceEmbeddingProvider(target, modelManager, dispatchers, bundledAssetPath = EmbeddingModels.BUNDLED_ASSET_PATH)
        val json = instrumentation.context.assets.open(FIXTURE_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
        val topics = JSONObject(json).getJSONArray("topics").objects()
        val general = JSONObject(json).getJSONArray("general").objects()

        val relevant = mutableListOf<Double>()
        val near = mutableListOf<Double>()
        val far = mutableListOf<Double>()
        // 記事のベクトル(テーマごと)。残した・捨てた記事と比べたときの近さを測るのに使う
        val relevantVectors = topics.map { mutableListOf<FloatArray>() }
        val nearVectors = topics.map { mutableListOf<FloatArray>() }
        lateinit var topicVectors: List<FloatArray>
        lateinit var shortVectors: List<FloatArray>
        lateinit var generalVectors: List<FloatArray>
        val start = SystemClock.elapsedRealtime()
        try {
            val queries = topics.map { provider.embedQuery(it.getString("topic")) }
            topicVectors = queries
            shortVectors = topics.map { provider.embedQuery(it.getString("short")) }
            generalVectors = general.map { provider.embedDocument(it.getString("title") + "\n" + it.getString("summary")) }
            val loaded = SystemClock.elapsedRealtime()
            var count = 0
            topics.forEachIndexed { index, topic ->
                fun addAll(key: String, into: MutableList<Double>) = topic.getJSONArray(key).objects().forEach { item ->
                    // InboxRelevanceScorer と同じ入力の作り方
                    val vector = runBlocking { provider.embedDocument(item.getString("title") + "\n" + item.getString("summary")) }
                    count++
                    (if (key == "relevant") relevantVectors else nearVectors)[index] += vector
                    val score = Relevance.cosine(vector, queries[index])
                    into += score
                    Log.i(TAG, "%.3f %s [%s] %s".format(score, key, topic.getString("topic"), item.getString("title")))
                    if (key == "relevant") queries.forEachIndexed { other, q -> if (other != index) far += Relevance.cosine(vector, q) }
                }
                addAll("relevant", relevant)
                addAll("near", near)
            }
            Log.i(TAG, "読み込みと質問 ${loaded - start} ms、記事 1 件あたり ${(SystemClock.elapsedRealtime() - loaded) / count} ms")
        } catch (e: EmbeddingUnavailableException) {
            assumeNoException("埋め込みモデルが無いため測れない", e)
        }

        Log.i(TAG, "モデル: ${provider.profile.displayName} (${provider.modelVersion})、今の基準 ${provider.profile.minRagSimilarity}")
        report("テーマだけ", relevant, near, far)
        // テーマと関係の無い一般の記事と、1 語だけのテーマ
        fun cosines(vectors: List<List<FloatArray>>, queries: List<FloatArray>) = queries.flatMapIndexed { t, q -> vectors[t].map { Relevance.cosine(it, q) } }
        val generals = topics.map { generalVectors }
        report("テーマだけ(別のテーマ = 一般の記事)", relevant, near, cosines(generals, topicVectors))
        report("1 語のテーマ(別のテーマ = 一般の記事)", cosines(relevantVectors, shortVectors), cosines(nearVectors, shortVectors), cosines(generals, shortVectors))
        topics.forEachIndexed { t, topic ->
            fun line(name: String, q: FloatArray): String {
                val rel = relevantVectors[t].map { Relevance.cosine(it, q) }
                val gen = generalVectors.map { Relevance.cosine(it, q) }
                return "%s: 関連あり %.3f〜%.3f / 一般 平均 %.3f 最大 %.3f".format(name, rel.min(), rel.max(), gen.average(), gen.max())
            }
            Log.i(TAG, line(topic.getString("topic"), topicVectors[t]) + "  |  " + line(topic.getString("short"), shortVectors[t]))
        }

        // 残した・捨てた記事があるとき。判定する記事そのものは、残した・捨てた記事に入れない
        fun scores(withTopic: Boolean, withDismissed: Boolean) {
            val scored = List(3) { mutableListOf<Double>() }
            topics.indices.forEach { t ->
                val topic = topicVectors[t].takeIf { withTopic }
                fun score(v: FloatArray) = Relevance.score(
                    v, topic, relevantVectors[t].filter { it !== v }, if (withDismissed) nearVectors[t].filter { it !== v } else emptyList(),
                    EmbeddingModels.documentSimilarityOffset(provider.profile)
                )!!
                relevantVectors[t].forEach { scored[0] += score(it) }
                nearVectors[t].forEach { scored[1] += score(it) }
                topics.indices.filter { it != t }.forEach { other -> relevantVectors[other].forEach { scored[2] += score(it) } }
            }
            val name = (if (withTopic) "テーマ + 残した記事" else "残した記事だけ") + if (withDismissed) " + 捨てた記事" else ""
            report(name, scored[0], scored[1], scored[2])
        }
        scores(withTopic = true, withDismissed = false)
        scores(withTopic = true, withDismissed = true)
        scores(withTopic = false, withDismissed = false)
        scores(withTopic = false, withDismissed = true)
        assertTrue("関連ありのほうが近くない: 入力の作り方を確認する", relevant.average() > near.average() && near.average() > far.average() - 0.2)
    }

    private fun report(title: String, relevant: List<Double>, near: List<Double>, far: List<Double>) {
        Log.i(TAG, "---- $title ----")
        listOf("関連あり" to relevant, "近いが違う" to near, "別のテーマ" to far).forEach { (name, values) ->
            val s = values.sorted()
            fun p(q: Double) = s[((s.size - 1) * q).toInt()]
            Log.i(TAG, "%s n=%d min=%.3f p10=%.3f median=%.3f p90=%.3f max=%.3f".format(name, s.size, s.first(), p(0.1), p(0.5), p(0.9), s.last()))
        }
        for (step in 40..85 step 5) {
            val c = step / 100.0
            fun low(values: List<Double>) = 100 * values.count { it < c } / values.size
            Log.i(TAG, "境目 %.2f: 「関連が低い」に入る割合 関連あり %d%% / 近いが違う %d%% / 別のテーマ %d%%".format(c, low(relevant), low(near), low(far)))
        }
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    private companion object {
        const val TAG = "RelevanceEval"
        const val FIXTURE_ASSET = "subscription_relevance.json"
    }
}
