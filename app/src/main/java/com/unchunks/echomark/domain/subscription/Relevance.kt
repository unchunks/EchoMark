package com.unchunks.echomark.domain.subscription

import kotlin.math.sqrt

/**
 * 購読の新着を、AI の関連度でどれくらい絞るか。関連度が境目より低い新着は、「新着」タブの「関連が低い」の欄に分ける(消さない)。
 * @property offset 埋め込みモデルの基準(チャットで文脈に使う最小の類似度)からのずれ。大きいほど厳しい
 */
enum class RelevanceLevel(val label: String, val description: String, val offset: Double) {
    OFF("オフ", "すべての新着をそのまま並べます", 0.0),
    LOOSE("ゆるめ", "テーマから明らかに外れたものだけ分けます", -0.05),
    STANDARD("ふつう", "テーマに近いものを上に、遠いものを「関連が低い」に分けます", 0.0),
    STRICT("きびしめ", "テーマにかなり近いものだけを並べます", 0.05);

    companion object {
        /** DB の値から読む。読めなければ OFF */
        fun of(name: String?): RelevanceLevel = entries.firstOrNull { it.name == name } ?: OFF
    }
}

/**
 * 新着の関連度の計算(埋め込みのベクトルどうしのコサイン類似度)。
 *
 * - 近さ: 購読のテーマ(キーワード・含む語)と、これまでに残した記事のうち、いちばん近いものとの類似度
 * - 記事どうしの類似度は、テーマと記事の類似度より高めに出るモデルがあるので、その分を引いてから比べる
 *   (引かないと、残した記事が増えるほど、関係の無い新着まで「近い」になる)
 * - 捨てた記事のほうが近ければ、その差だけ下げる(捨てたものに似た新着は、関連が低い側に寄せる)
 */
object Relevance {

    /**
     * 新着 [item] の関連度。[topic] は購読のテーマのベクトル(無ければ null)、[kept]・[dismissed] は残した・捨てた記事のベクトル。
     * [documentOffset] は記事どうしの類似度から引く分(モデルごと)。テーマも残した記事も無ければ、比べるものが無いので null
     */
    fun score(
        item: FloatArray,
        topic: FloatArray?,
        kept: List<FloatArray>,
        dismissed: List<FloatArray>,
        documentOffset: Double = 0.0
    ): Double? {
        val near = (listOfNotNull(topic?.let { cosine(item, it) }) + kept.map { cosine(item, it) - documentOffset }).maxOrNull() ?: return null
        val nearDismissed = dismissed.maxOfOrNull { cosine(item, it) - documentOffset } ?: return near
        return near - maxOf(0.0, nearDismissed - near)
    }

    /** [level] のときの境目。[baseline] は埋め込みモデルの基準(EmbeddingModelProfile.minRagSimilarity) */
    fun threshold(baseline: Double, level: RelevanceLevel): Double = baseline + level.offset

    /** コサイン類似度(-1〜1)。どちらかが 0 のベクトルなら 0 */
    fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return 0.0
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        if (na == 0.0 || nb == 0.0) return 0.0
        return dot / (sqrt(na) * sqrt(nb))
    }
}
