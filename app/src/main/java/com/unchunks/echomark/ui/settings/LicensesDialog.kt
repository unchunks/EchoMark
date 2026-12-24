package com.unchunks.echomark.ui.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.unchunks.echomark.ui.common.openUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** ライセンスの一覧の1行。[file] は assets の [LICENSE_DIR] にある全文 */
internal data class LicenseItem(val name: String, val license: String, val file: String)

/** 全文を置く assets のフォルダ */
internal const val LICENSE_DIR = "licenses"

/** ビルドのときにライブラリの配布物から取り出した通知(NOTICE など)のフォルダ(app/build.gradle.kts の collectLicenseNotices) */
internal const val LICENSE_NOTICE_DIR = "license-notices"

private const val APACHE = "Apache License 2.0"
private const val APACHE_FILE = "apache-2.0.txt"
private const val MIT = "MIT License"

/**
 * アプリに同梱されるオープンソースのライブラリとライセンス(プロジェクトごとにまとめたもの)。
 * 依存との対応と出典は docs/third-party-licenses.md。依存を変えたら両方を直す。
 */
internal val OPEN_SOURCE_LIBRARIES = listOf(
    "Android Jetpack(Compose・Room・WorkManager・DataStore・Navigation・Glance・ExifInterface ほか)",
    "Kotlin・kotlinx.coroutines・kotlinx.serialization",
    "Dagger / Hilt",
    "Material Icons",
    "MediaPipe Tasks(テキスト埋め込み)",
    "LiteRT-LM(端末内 AI のモデルの実行)",
    "Gson",
    "ObjectBox Java",
    "OkHttp・Okio",
    "Coil",
    "Timber",
    "Guava・Flogger",
    "Jackson・ClassMate・JSON Schema Generator・Swagger Annotations",
    "Firebase Components・Firebase Encoders・Google Data Transport",
    "Accompanist・greenrobot Essentials",
    "javax.inject・Jakarta Inject・JSR 305・JSpecify・Error Prone・J2ObjC・JetBrains のアノテーション",
    "MapLibre の Java ユーティリティ(turf・geojson)"
).map { LicenseItem(it, APACHE, APACHE_FILE) } + listOf(
    LicenseItem("PdfBox-Android", "$APACHE ほか", "pdfbox-android.txt"),
    LicenseItem("Liberation Sans(PdfBox-Android に含まれるフォント)", "SIL Open Font License 1.1", "liberation-fonts.txt"),
    LicenseItem("jsoup", MIT, "jsoup.txt"),
    LicenseItem("Anthropic Java SDK", MIT, "anthropic-java.txt"),
    LicenseItem("Standard Webhooks", MIT, "standard-webhooks.txt"),
    LicenseItem("SLF4J", MIT, "slf4j.txt"),
    LicenseItem("Animal Sniffer のアノテーション", MIT, "animal-sniffer.txt"),
    LicenseItem("Checker Framework のアノテーション", MIT, "checker-framework.txt"),
    LicenseItem("Protocol Buffers", "BSD 3-Clause License", "protobuf.txt"),
    LicenseItem("Bouncy Castle", "Bouncy Castle Licence", "bouncy-castle.txt"),
    LicenseItem("LMDB(ObjectBox のネイティブライブラリに含まれる)", "OpenLDAP Public License 2.8", "lmdb.txt"),
    LicenseItem("MapLibre Native(場所の画面の地図の背景)", "BSD 2-Clause License ほか", "maplibre-native.txt"),
    LicenseItem("MapLibre Gestures", "BSD 2-Clause License", "maplibre-gestures.txt"),
    LicenseItem("SQLCipher for Android(保存したデータの暗号化)", "BSD 形式のライセンス", "sqlcipher.txt")
)

/** オープンソースでないライブラリのうち、規約の全文を載せるもの */
internal val OBJECTBOX_BINARY = LicenseItem("ObjectBox(ネイティブライブラリ)", "ObjectBox Binary Licence", "objectbox.txt")

/** オープンソースでないライブラリのうち、提供元のページで規約を見るもの(名前・規約の名前・URL) */
private val TERMS_PAGES = listOf(
    Triple("ML Kit(文字認識・画像ラベル)", "ML Kit Terms of Service", "https://developers.google.com/ml-kit/terms"),
    Triple(
        "Google Play 開発者サービス・ODML Image", "Android Software Development Kit License", "https://developer.android.com/studio/terms"
    )
)

@Composable
internal fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var opened by remember { mutableStateOf<Pair<String, String>?>(null) }
    val notices = remember { context.assets.list(LICENSE_NOTICE_DIR).orEmpty().sorted() }
    opened?.let { (title, path) ->
        LicenseTextDialog(title = title, path = path, onDismiss = { opened = null })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("オープンソースライセンス") },
        text = {
            LazyColumn {
                item {
                    Text(
                        "EchoMark は次のオープンソースソフトウェアなどを利用しています。押すと全文を表示します。",
                        style = MaterialTheme.typography.bodyMedium.japaneseParagraph(),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    HorizontalDivider()
                }
                items(OPEN_SOURCE_LIBRARIES) { item ->
                    LicenseEntry(item.name, item.license) { opened = item.name to "$LICENSE_DIR/${item.file}" }
                }
                item { SectionTitle("オープンソースでないもの(利用規約)") }
                items(TERMS_PAGES) { (name, terms, url) -> LicenseEntry(name, "$terms(ブラウザで開く)") { openUrl(context, url) } }
                item {
                    LicenseEntry(OBJECTBOX_BINARY.name, OBJECTBOX_BINARY.license) {
                        opened = OBJECTBOX_BINARY.name to "$LICENSE_DIR/${OBJECTBOX_BINARY.file}"
                    }
                }
                item { SectionTitle("ライブラリに付いている通知(中で使われている部品のライセンスなど)") }
                items(notices) { file ->
                    val name = file.removeSuffix(".txt")
                    LicenseEntry(name, null) { opened = name to "$LICENSE_NOTICE_DIR/$file" }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } }
    )
}

@Composable
private fun SectionTitle(text: String) {
    HorizontalDivider()
    Text(text, style = MaterialTheme.typography.titleSmall.japaneseParagraph(), modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

@Composable
private fun LicenseEntry(name: String, license: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(name, style = MaterialTheme.typography.bodyMedium.japaneseParagraph())
        if (license != null) {
            Text(
                license,
                style = MaterialTheme.typography.bodySmall.japaneseParagraph(),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** assets の [path] の全文。4 万行を超えるものがあるので、行ごとに見える分だけ描く */
@Composable
private fun LicenseTextDialog(title: String, path: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lines by produceState(emptyList<String>(), path) {
        value = withContext(Dispatchers.IO) { readLicenseLines(context, path) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium.japaneseParagraph()) },
        text = {
            LazyColumn {
                items(lines) { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("戻る") } }
    )
}

internal fun readLicenseLines(context: Context, path: String): List<String> =
    context.assets.open(path).bufferedReader().use { it.readLines() }
