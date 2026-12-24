package com.unchunks.echomark.ui.design

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.unchunks.echomark.domain.repository.DesignStyle
import com.unchunks.echomark.ui.theme.EchoMarkDesign
import com.unchunks.echomark.ui.theme.LocalDesignStyle

// 画面の上のバー。デザインごとに地色と、下端の区切り(罫線・影)を描き分ける。
// - やまびこ: M3 の既定。タブの最初の画面(scenic)だけは、山並みの景色を敷く
// - クラシック・エコー: M3 の既定(スクロールすると一段濃い面になる)
// - ペーパー: 紙の地のまま、下端にいつも罫線を引く(紙面の見出しの罫)
// - クリア: 淡い灰色の地。中身がバーの下に潜ると白くなり、下端に細い区切り線を出す(iPhone の画面の上のバー)
// - ソフト: 地と同じ色のまま。中身がバーの下に潜ると、下端に柔らかい影を落とす

/** 画面の上のバーの色。デザインに従う */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun designTopAppBarColors(): TopAppBarColors {
    val c = MaterialTheme.colorScheme
    return when (LocalDesignStyle.current) {
        DesignStyle.YAMABIKO, DesignStyle.CLASSIC, DesignStyle.ECHO -> TopAppBarDefaults.topAppBarColors()
        DesignStyle.PAPER, DesignStyle.SOFT ->
            TopAppBarDefaults.topAppBarColors(containerColor = c.surface, scrolledContainerColor = c.surface)
        DesignStyle.CLEAR ->
            TopAppBarDefaults.topAppBarColors(containerColor = c.surface, scrolledContainerColor = c.surfaceContainerLow)
    }
}

/**
 * バーの下端の区切り。スクロールの具合([scrollBehavior] の重なり)は描くときに読むので、スクロールで作り直さない。
 * スクロールの具合が分からない画面(scrollBehavior なし)では、クリアとソフトは区切りを出さない。
 */
@OptIn(ExperimentalMaterial3Api::class)
private fun Modifier.topBarEdge(
    style: DesignStyle,
    rule: Color,
    dark: Boolean,
    scrollBehavior: TopAppBarScrollBehavior?
): Modifier {
    return when (style) {
        DesignStyle.YAMABIKO, DesignStyle.CLASSIC, DesignStyle.ECHO -> this
        DesignStyle.PAPER -> drawWithContent {
            drawContent()
            val y = size.height - 0.5.dp.toPx()
            drawLine(rule, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
        DesignStyle.CLEAR -> drawWithContent {
            drawContent()
            val fraction = scrollBehavior?.state?.overlappedFraction ?: 0f
            if (fraction > 0.01f) {
                val y = size.height - 0.5.dp.toPx()
                drawLine(rule.copy(alpha = fraction.coerceAtMost(1f)), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
        }
        DesignStyle.SOFT -> drawWithContent {
            drawContent()
            val fraction = scrollBehavior?.state?.overlappedFraction ?: 0f
            if (fraction > 0.01f) {
                // バーの下(中身の上)に、柔らかい影の帯を描く
                val shade = if (dark) Color(0x80121417) else Color(0x59A3AFC2)
                val depth = 10.dp.toPx()
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(shade.copy(alpha = shade.alpha * fraction.coerceAtMost(1f)), Color.Transparent),
                        startY = size.height,
                        endY = size.height + depth
                    ),
                    topLeft = Offset(0f, size.height),
                    size = Size(size.width, depth)
                )
            }
        }
    }
}

/**
 * やまびこの景色をバーの後ろ(ステータスバーの下まで)に敷く。スクロールすると、日・月が山の向こうへ沈む。
 * 文字を大きくしている人には日・月を描かない(大きくなった題名と重なって読みにくくなるため)。
 * @param discX 日・月の横の位置。題名と右のボタンの間に置く
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Modifier.scenicBar(discX: Float, scrollBehavior: TopAppBarScrollBehavior?): Modifier {
    val colors = MaterialTheme.colorScheme
    val scene = remember(colors) { yamabikoScene(colors) }
    val showDisc = LocalDensity.current.fontScale <= MAX_SCENIC_FONT_SCALE
    return yamabikoScenery(scene, discX.takeIf { showDisc }) {
        scrollBehavior?.state?.let { maxOf(it.overlappedFraction, it.collapsedFraction) } ?: 0f
    }
}

private const val MAX_SCENIC_FONT_SCALE = 1.15f

/**
 * 画面の上のバー([TopAppBar] と同じ引数)。地色と下端の区切りはデザインに従う
 * @param scenic タブの最初の画面か。やまびこでは山並みの景色を敷く(ほかのデザインでは何も変わらない)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EchoMarkTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    colors: TopAppBarColors = designTopAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior? = null,
    scenic: Boolean = false
) {
    val scenery = scenic && LocalDesignStyle.current == DesignStyle.YAMABIKO
    TopAppBar(
        title = title,
        modifier = if (scenery) {
            modifier.scenicBar(discX = 0.36f, scrollBehavior)
        } else {
            modifier.topBarEdge(LocalDesignStyle.current, MaterialTheme.colorScheme.outlineVariant, EchoMarkDesign.isDark, scrollBehavior)
        },
        navigationIcon = navigationIcon,
        actions = actions,
        windowInsets = windowInsets,
        colors = if (scenery) colors.copy(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent) else colors,
        scrollBehavior = scrollBehavior
    )
}

/**
 * 大きな見出しの上のバー([LargeTopAppBar] と同じ引数)。地色と下端の区切りはデザインに従う
 * @param scenic [EchoMarkTopAppBar] と同じ
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EchoMarkLargeTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    colors: TopAppBarColors = designTopAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior? = null,
    scenic: Boolean = false
) {
    val scenery = scenic && LocalDesignStyle.current == DesignStyle.YAMABIKO
    LargeTopAppBar(
        title = title,
        modifier = if (scenery) {
            modifier.scenicBar(discX = 0.74f, scrollBehavior)
        } else {
            modifier.topBarEdge(LocalDesignStyle.current, MaterialTheme.colorScheme.outlineVariant, EchoMarkDesign.isDark, scrollBehavior)
        },
        navigationIcon = navigationIcon,
        actions = actions,
        windowInsets = windowInsets,
        colors = if (scenery) colors.copy(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent) else colors,
        scrollBehavior = scrollBehavior
    )
}

/** 見出しを中央に置く上のバー([CenterAlignedTopAppBar] と同じ引数)。地色と下端の区切りはデザインに従う */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EchoMarkCenterAlignedTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    colors: TopAppBarColors = designTopAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior? = null
) {
    CenterAlignedTopAppBar(
        title = title,
        modifier = modifier.topBarEdge(LocalDesignStyle.current, MaterialTheme.colorScheme.outlineVariant, EchoMarkDesign.isDark, scrollBehavior),
        navigationIcon = navigationIcon,
        actions = actions,
        windowInsets = windowInsets,
        colors = colors,
        scrollBehavior = scrollBehavior
    )
}

/**
 * 画面の上のバーの代わりに置く、自前の上の帯(一覧の検索中の検索欄など)。地色と下端の区切りは上のバーと同じ。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesignTopBarSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        color = designTopAppBarColors().containerColor,
        modifier = modifier.topBarEdge(LocalDesignStyle.current, MaterialTheme.colorScheme.outlineVariant, EchoMarkDesign.isDark, null),
        content = content
    )
}
