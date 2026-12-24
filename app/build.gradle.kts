import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import java.util.zip.ZipFile

plugins {
    // SDK・Java の版、release の R8 と署名、JVM テストの設定(components/android/build-logic)
    id("unchunks.android.application")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.devtools.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.kotlin.legacy.kapt)
    alias(libs.plugins.objectbox)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.unchunks.echomark"

    defaultConfig {
        applicationId = "com.unchunks.echomark"
        versionCode = 1
        versionName = "1.0"

        // ネイティブライブラリ(MediaPipe / ObjectBox など)を入れる ABI。
        // 実機は arm64-v8a、エミュレータ用に x86_64。32bit(armeabi-v7a / x86)は対象外にする
        // (ネイティブライブラリが ABI ごとに 50〜80MB あり、全 ABI 同梱だと APK が 4 倍近くになるため)
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildFeatures {
        compose = true
    }

    lint {
        // テストコード(test / androidTest)は Lint の対象にしない。checkTestSources が false の既定でも
        // lintAnalyzeDebugUnitTest はテスト全体を解析し、CI の Lint が約 9 分のうち 3〜4 分をこれに使っていたため
        ignoreTestSources = true
    }

    packaging {
        resources {
            // PdfBox-Android が依存する BouncyCastle の耐量子暗号(PQC)のパラメータ表(約 4MB)。
            // PDF の復号(RC4/AES・証明書)では使わない
            excludes += "org/bouncycastle/pqc/**"
        }
        jniLibs {
            // tasks-text に同梱される生成 AI 系テキストタスク(TextProofreader / TextSummarizer)専用のネイティブライブラリ。
            // このアプリが使う TextEmbedder は tasks-core の libmediapipe_tasks_jni.so を読み込み、これは読み込まない
            // (System.loadLibrary("mediapipe_tasks_textgenai_jni") を呼ぶのは上記2クラスだけ)
            excludes += "**/libmediapipe_tasks_textgenai_jni.so"
        }
    }

    // Room のマイグレーションテスト(Robolectric)で MigrationTestHelper がスキーマ JSON を assets から読めるようにする。
    // JVM 単体テストは test ソースセットの assets を使わず、debug の統合済み assets を読むため debug に追加する
    // (debug APK にだけ数十 KB の JSON が入る。release には入らない)
    sourceSets {
        getByName("debug") {
            assets.directories.add("$projectDir/schemas")
        }
        // 検索品質の評価データ(JVM テストと共通の src/test/resources/eval)を、計測テスト(androidTest)の assets として読めるようにする
        getByName("androidTest") {
            assets.directories.add("$projectDir/src/test/resources/eval")
        }
    }
}

/**
 * 依存の配布物(jar・aar)に入っている通知(NOTICE・中で使っている部品のライセンス文)を取り出す。設定の「オープンソースライセンス」が読む。
 * 数 MB あり、版を上げるたびに変わるので、リポジトリには置かずビルドのたびに実際に入る版から作る。
 */
abstract class CollectLicenseNotices : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val artifacts: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun collect() {
        val names = Regex("LICENSE|third_party_licenses\\.txt|THIRD_PARTY_NOTICE\\.txt|META-INF/([\\w-]*NOTICE(\\.\\w+)?|thirdparty-LICENSE)")
        val dir = outputDir.get().asFile.resolve("license-notices")
        dir.deleteRecursively()
        dir.mkdirs()
        // 同じ文面(ML Kit の部品どうしなど)は、名前の順で最初の1つだけにする
        val seen = mutableSetOf<String>()
        artifacts.files.filter { it.extension == "jar" || it.extension == "aar" }.sortedBy { it.name }.forEach { artifact ->
            val texts = ZipFile(artifact).use { zip ->
                zip.entries().asSequence().filter { names.matches(it.name) }.sortedBy { it.name }
                    .map { entry -> zip.getInputStream(entry).bufferedReader().readText().trim() }
                    .filter { it.isNotEmpty() && seen.add(it) }.toList()
            }
            if (texts.isNotEmpty()) {
                dir.resolve("${artifact.nameWithoutExtension}.txt").writeText(texts.joinToString("\n\n${"=".repeat(75)}\n\n") + "\n")
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        val collect = tasks.register<CollectLicenseNotices>("collect${variant.name.replaceFirstChar(Char::uppercase)}LicenseNotices") {
            artifacts.from(
                variant.runtimeConfiguration.incoming.artifactView {
                    componentFilter { it is ModuleComponentIdentifier }
                }.files
            )
        }
        variant.sources.assets?.addGeneratedSourceDirectory(collect, CollectLicenseNotices::outputDir)
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

// スキーマ JSON は KSP が書き出し、copyRoomSchemas が schemas/ へ写す。debug の assets(マイグレーションテストが読む)を
// その後にまとめるようにする(先にまとめると、版を上げた直後のテストが 1 つ前のビルドの JSON を読んでしまう)
tasks.matching { it.name == "mergeDebugAssets" }.configureEach {
    mustRunAfter("copyRoomSchemas")
}

dependencies {
    // 再利用する部品(components)
    implementation(libs.unchunks.core)
    implementation(libs.unchunks.llm.core)
    implementation(libs.unchunks.llm.cloud)
    implementation(libs.unchunks.embedding)
    implementation(libs.unchunks.search)
    implementation(libs.unchunks.web.content)
    implementation(libs.unchunks.web.search)
    implementation(libs.unchunks.feed)
    implementation(libs.unchunks.audio)
    implementation(libs.unchunks.archive)
    // アプリのロック(指紋・顔・端末の画面ロックで本人を確かめる。androidx.biometric はこの部品から入る)
    implementation(libs.unchunks.app.lock)
    implementation(libs.unchunks.secure.storage)
    implementation(libs.unchunks.speech)
    implementation(libs.unchunks.speech.text)
    implementation(libs.unchunks.connectivity)
    implementation(libs.unchunks.document.text)
    implementation(libs.unchunks.llm.ondevice)
    implementation(libs.unchunks.file.storage)
    implementation(libs.unchunks.compose.ui)
    // 保存したデータ(Room の DB)の暗号化(#100)。SQLCipher と androidx.sqlite 2.7 はこの部品から入る
    implementation(libs.unchunks.database.encryption)
    implementation(libs.unchunks.crash.log)
    implementation(libs.unchunks.geo)
    implementation(libs.unchunks.graph.layout)
    implementation(libs.unchunks.bookmark.file)

    // Core / Lifecycle
    implementation(libs.androidx.core.ktx)
    // 重い処理の区間を Perfetto のトレースに出す(端末でのもたつきの調査用)
    implementation(libs.androidx.tracing.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    implementation(libs.datastore.preferences)
    implementation(libs.timber)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // 大きな画面向けの配置(画面サイズクラス・折り目の情報と、一覧と詳細を左右に並べる ListDetailPaneScaffold)。
    // バージョンは Compose BOM で管理する(material3 と組み合わせの合ったものを使うため)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    // アイコン一式(バージョンは Compose BOM で管理)。release の肥大化は R8 有効化で対処する
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    // Hilt
    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.android.compiler)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // WorkManager
    implementation(libs.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // AI
    // 埋め込み(TextEmbedder)
    implementation(libs.mediapipe.tasks.text)
    // 端末内 AI(LLM)。.litertlm 形式と旧形式の .task のモデルの両方を動かす(MediaPipe の LLM Inference は使わない)
    implementation(libs.litertlm.android)
    // Claude API 公式 SDK
    implementation(libs.anthropic.java)

    // 画像読み込み(OG 画像のサムネイル)。通信は共通の OkHttpClient を使う(EchoMarkApplication)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    // オフライン用に保存した動画・添付の動画をアプリの中で再生する(端末のファイルだけを読む。通信する部品は入れない)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    // ポッドキャストのバックグラウンドの再生とメディアの通知(端末のファイルだけを読む)
    implementation(libs.androidx.media3.session)

    // ホーム画面ウィジェット(Jetpack Glance)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    // ネットワーク・HTML解析(URL本文取得)
    implementation(libs.okhttp)
    // 場所の画面の「地図の背景」(タイルの地図。OpenFreeMap のタイルを、画面を開いていてスイッチがオンの間だけ読む)
    implementation(libs.maplibre.android)
    implementation(libs.jsoup)

    // ファイルの中身の取り出し(端末内)
    // PDF のテキスト・タイトル(メタデータ)の取り出し。ページの画像化は端末の PdfRenderer を使う
    implementation(libs.pdfbox.android)
    // 画像・スキャンした PDF の文字の読み取り(OCR。日本語+ラテン文字のモデルをアプリに同梱し、オフラインで動く)
    implementation(libs.mlkit.text.recognition.japanese)
    // 画像に写っているものの手がかり(ラベル)。ラベルは補助的な情報のため、モデルを同梱する版(ネイティブライブラリが
    // ABI ごとに約 11MB)ではなく、Google Play 開発者サービスがモデルを配信する版(アプリへの追加は数百 KB)を使う
    implementation(libs.mlkit.image.labeling)
    // 画像の撮影日時・向き(EXIF)
    implementation(libs.androidx.exifinterface)

    // Testing
    testImplementation(libs.unchunks.testing)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver3)
    // android.jar のスタブ(org.json)は JVM テストで動かないため、実装を差し替える
    testImplementation(libs.org.json)
    // スクリーンショットテスト(Robolectric + Roborazzi)。使い方は docs/screenshot-testing.md
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.room.testing)
    // WorkManager のテスト用実装(WorkManagerTestInitHelper)。ワークの登録・取り消しの確認に使う
    testImplementation(libs.work.testing)
    testImplementation(libs.androidx.glance.appwidget.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    // Debug
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// ObjectBoxのタスクをConfiguration Cacheの対象外にする
tasks.matching { it.name.contains("objectbox", ignoreCase = true) }.configureEach {
    notCompatibleWithConfigurationCache("ObjectBox plugin is not yet fully compatible with Configuration Cache")
}

// ObjectBox の注釈処理(kapt)は debug / release で同じ app/objectbox-models/default.json を読み書きする。
// assembleDebug と assembleRelease を同時に実行すると両方の kapt が並行に走り、Windows では
// default.json の置き換え(.bak 作成)に失敗してビルドが落ちるため、kapt の注釈処理を1つずつ実行させる
abstract class ObjectBoxModelFileLock : BuildService<BuildServiceParameters.None>

val objectBoxModelFileLock = gradle.sharedServices.registerIfAbsent("objectBoxModelFileLock", ObjectBoxModelFileLock::class) {
    maxParallelUsages.set(1)
}
tasks.matching { it.name.startsWith("kapt") && !it.name.startsWith("kaptGenerateStubs") }.configureEach {
    usesService(objectBoxModelFileLock)
}
// Play ストアの画像・紹介動画(app/src/test/.../screenshot/store/。docs/store-listing.md)。
// 設定のファイルと、動画を描くかどうかを単体テストの入力にして、それだけを変えたときも描き直させる
// (入力でないと、コードが変わっていなければテストが「最新」と見なされて飛ばされる)。
// echomark.storeAssetsRun は tools/store-assets/make-store-assets.ps1 が毎回ちがう値を渡し、必ず描き直させる。
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("tools/store-assets/store-assets.json"))
        .withPropertyName("storeAssetsConfig")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.property("storeVideo", providers.environmentVariable("ECHOMARK_STORE_VIDEO").orElse(""))
    inputs.property("storeAssetsRun", providers.gradleProperty("echomark.storeAssetsRun").orElse(""))
}
