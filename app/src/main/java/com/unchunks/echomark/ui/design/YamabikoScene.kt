package com.unchunks.echomark.ui.design

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

// やまびこ([DesignStyle.YAMABIKO])の景色。
// 声が山に当たって返ってくる「やまびこ」を、重なる山並みと、響きの輪をまとった日(ダークでは月)で描く。
// 絵は飾りなので読み上げず、上に載る文字とアイコンが読める色だけを使う(DesignStyleContrastTest で確かめる)。

/**
 * 景色の色。配色のロールから作るので、ダイナミックカラーでも成り立つ。
 * @param ridges 奥から手前への山の色。いちばん手前は画面の地色で、下の中身へそのままつながる
 */
@Immutable
internal data class YamabikoScene(val skyTop: Color, val skyBottom: Color, val ridges: List<Color>, val disc: Color)

internal fun yamabikoScene(c: ColorScheme): YamabikoScene {
    val dark = c.surface.luminance() < 0.5f
    return YamabikoScene(
        skyTop = lerp(c.surface, c.primaryContainer, if (dark) 0.12f else 0.7f),
        skyBottom = if (dark) lerp(c.surface, c.primaryContainer, 0.42f) else lerp(c.surface, c.tertiaryContainer, 0.85f),
        ridges = if (dark) {
            // 夜は、奥の山ほど月明かりで明るい
            listOf(lerp(c.surface, c.primaryContainer, 0.9f), lerp(c.surface, c.primaryContainer, 0.5f), c.surface)
        } else {
            // 朝は、奥の山ほど霧にかすむ
            listOf(lerp(c.primaryContainer, c.primary, 0.12f), lerp(c.primaryContainer, c.primary, 0.36f), c.surface)
        },
        disc = c.tertiaryFixedDim
    )
}

/** 山並みの1列の形(dp)。とがった峰([peak])に、細かいうねり([ripple])を足す */
private class Ridge(val base: Float, val peak: Float, val length: Float, val shift: Float, val ripple: Float) {
    fun height(x: Float): Float {
        val summit = 1f - abs(sin(x / length + shift))
        return base + peak * summit + ripple * sin(x / (length * 0.31f) + shift * 3f)
    }
}

private val RIDGES = listOf(
    Ridge(base = 15f, peak = 22f, length = 47f, shift = 0.4f, ripple = 1.2f),
    Ridge(base = 9f, peak = 15f, length = 34f, shift = 1.9f, ripple = 1.0f),
    Ridge(base = 3f, peak = 7f, length = 58f, shift = 2.6f, ripple = 0.8f)
)

/**
 * 背景に景色を描く。山は下端にそろえ、高さに合わせて伸び縮みさせる。
 * @param discX 日・月の横の位置(幅に対する割合)。null なら描かない
 * @param sink 日・月の沈み具合(0〜1)。描くときに読むので、スクロールしても作り直さない
 */
internal fun Modifier.yamabikoScenery(scene: YamabikoScene, discX: Float?, sink: () -> Float): Modifier =
    this.clipToBounds().drawWithCache {
        val scale = (size.height / 96.dp.toPx()).coerceIn(0.35f, 1.9f)
        val step = 3.dp.toPx()
        val paths = RIDGES.map { ridge ->
            Path().apply {
                moveTo(0f, size.height)
                var x = 0f
                while (x <= size.width + step) {
                    lineTo(x, size.height - (ridge.height(x / density / scale) * scale).dp.toPx())
                    x += step
                }
                lineTo(size.width + step, size.height)
                close()
            }
        }
        val sky = Brush.verticalGradient(listOf(scene.skyTop, scene.skyBottom))
        val radius = 17.dp.toPx() * sqrt(scale)
        onDrawBehind {
            drawRect(sky)
            if (discX != null) {
                val rise = (41f - 60f * sink().coerceIn(0f, 1f)).dp.toPx() * scale
                val center = Offset(size.width * discX, size.height - rise)
                // 日・月の周りの空をほのかに明るくする
                drawCircle(
                    Brush.radialGradient(listOf(scene.disc.copy(alpha = 0.35f), scene.disc.copy(alpha = 0f)), center, radius * 3.6f),
                    radius * 3.6f, center
                )
                // 声が広がるように、外の輪ほど薄くする
                listOf(1.55f to 0.38f, 2.15f to 0.22f, 2.8f to 0.12f).forEach { (ratio, alpha) ->
                    drawCircle(scene.disc.copy(alpha = alpha), radius * ratio, center, style = Stroke(1.5.dp.toPx()))
                }
                drawCircle(scene.disc, radius, center)
            }
            paths.forEachIndexed { i, path -> drawPath(path, scene.ridges[i]) }
        }
    }

/** 右上から広がる響きの輪(「今日の再発見」の帯)。文字の色 [color] をごく薄く重ねる */
internal fun Modifier.echoRings(color: Color): Modifier = drawBehind {
    val center = Offset(size.width - 28.dp.toPx(), 20.dp.toPx())
    listOf(26f to 0.14f, 58f to 0.10f, 94f to 0.07f, 134f to 0.045f).forEach { (radius, alpha) ->
        drawCircle(color.copy(alpha = alpha), radius.dp.toPx(), center, style = Stroke(12.dp.toPx()))
    }
}
