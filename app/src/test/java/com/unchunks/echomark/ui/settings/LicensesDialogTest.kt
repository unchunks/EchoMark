package com.unchunks.echomark.ui.settings

import android.content.Context
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unchunks.echomark.ui.theme.EchoMarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 「オープンソースライセンス」: 載せた項目の全文がアプリに入っていて、開ける。 */
@RunWith(AndroidJUnit4::class)
class LicensesDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun すべての項目に全文があり_使っていない全文は無い() {
        val files = (OPEN_SOURCE_LIBRARIES + OBJECTBOX_BINARY).map { it.file }.toSet()

        files.forEach { assertTrue(it, readLicenseLines(context, "$LICENSE_DIR/$it").size > 5) }
        assertEquals(context.assets.list(LICENSE_DIR).orEmpty().toSet(), files)
    }

    @Test
    fun ライブラリの配布物に入っている通知を_ビルドのときに取り出している() {
        val notices = context.assets.list(LICENSE_NOTICE_DIR).orEmpty().toList()

        // 端末内 AI・埋め込み・文字認識・JSON の部品のライセンス文
        listOf("litertlm-android-", "tasks-core-", "text-recognition-", "jackson-core-", "play-services-base-").forEach { prefix ->
            assertTrue("$prefix が無い: $notices", notices.any { it.startsWith(prefix) })
        }
        notices.forEach { assertTrue(it, readLicenseLines(context, "$LICENSE_NOTICE_DIR/$it").isNotEmpty()) }
    }

    @Test
    fun 項目を押すと全文を出し_戻ると一覧に戻る() {
        composeRule.setContent { EchoMarkTheme { LicensesDialog(onDismiss = {}) } }

        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("jsoup"))
        composeRule.onNodeWithText("jsoup").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("Jonathan Hedley", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("戻る").performClick()

        composeRule.onNodeWithText("オープンソースライセンス").assertExists()
    }
}
