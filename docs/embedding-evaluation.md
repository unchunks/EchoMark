# 埋め込みモデルの検索品質の評価

埋め込みモデルを替える(EmbeddingGemma → EmbeddingGemma 2 など)前後で、検索の品質としきい値を比べるための仕組み。
実際のモデルが無くてもビルド・単体テストは通る。モデルを使う計測だけが実機(エミュレータ)で動く。

## 構成

| 場所 | 役割 |
| --- | --- |
| `app/src/test/resources/eval/ja_bookmarks.json` | 評価データ。日本語のブックマーク 20 件と質問 14 件(各質問の正解の文書 ID 付き) |
| `components/android/search/src/main/kotlin/.../RetrievalEval.kt` | 指標(Recall@k・MRR・nDCG@k)、コサイン距離、しきい値の提案。アプリの実行では使わない純粋なロジック(components リポジトリの `android/search`) |
| `components/android/search/src/test/kotlin/.../RetrievalEvalTest.kt` | 上の計算の単体テスト(固定のベクトル)。モデル不要 |
| `app/src/test/java/.../domain/search/EvalFixtureTest.kt` | 評価データの整合性と、評価の流れが通ることの確認。モデル不要 |
| `app/src/androidTest/java/.../EmbeddingEvalInstrumentedTest.kt` | 実際の埋め込みモデルで評価データを埋め込み、指標としきい値の提案を出す |
| `app/src/test/resources/eval/subscription_relevance.json` | 購読の関連度の評価データ。8 テーマについて、関連のある記事 5 件と、語や分野は近いが求めていない記事 4 件、1 語だけのテーマ、どのテーマとも関係の無い一般の記事 12 件(記事はすべて架空) |
| `app/src/androidTest/java/.../RelevanceEvalInstrumentedTest.kt` | 購読のテーマ・残した記事・捨てた記事との近さの分布と、境目ごとに「関連が低い」へ分ける割合を出す(Logcat のタグ `RelevanceEval`) |

評価データは `app/build.gradle.kts` の設定で androidTest の assets としても読める(同じファイルを共有)。

## 実行方法

### 単体テスト(モデル不要)

```sh
./gradlew :app:testDebugUnitTest --tests "com.unchunks.echomark.domain.search.EvalFixtureTest"
# 指標の計算そのものは部品の側(components リポジトリの android/ で ./gradlew :search:test)
```

### 実際のモデルでの計測(実機・エミュレータ)

1. 評価したいモデルを有効にする。
   - 同梱のモデル(`app/src/main/assets/embeddinggemma-300m/embedding_gemma.task`)を評価するなら、そのままでよい。
   - 別のモデルを評価するなら、アプリの「AI の設定 → 検索用の埋め込みモデル」で取り込む(種類は実際のファイルに合わせて選ぶ)。
     EmbeddingGemma 2 は、Hugging Face の `litert-community/embeddinggemma-2-text-270m-litert-lm` の `embeddinggemma-2-text-270m.litertlm`(約 165 MB、Apache License 2.0)。
     計測のテストは取り込み済みのモデルがあればそれを使う。計測が終わったら「同梱のモデルに戻す」で戻せる。
2. 実行する。

   ```sh
   ./gradlew :app:connectedDebugAndroidTest \
     -Pandroid.testInstrumentationRunnerArguments.class=com.unchunks.echomark.EmbeddingEvalInstrumentedTest
   ```

3. 結果は Logcat(タグ `EmbeddingEval`)に出る。

   ```sh
   adb logcat -s EmbeddingEval
   ```

モデルが読み込めない環境(assets 未同梱で何も取り込んでいない)では、テストは skip される。

## 出力の見方

```
モデル: EmbeddingGemma 300M (embedding-gemma-300m-mediapipe-v1)
現在の値: maxSearchDistance = 0.4 / minRagSimilarity = 0.5
質問 14 件 / 文書 20 件
Recall@1 = ...
Recall@3 = ...
Recall@5 = ...
MRR = ...
nDCG@1 = ...
...
距離(関連あり): n=15 min=... p10=... median=... p90=... max=...
距離(関連なし): n=265 min=... p10=... median=... p90=... max=...
提案: maxSearchDistance = ... / minRagSimilarity = ... (precision ..., recall ..., F1 ...)
```

- 距離はコサイン距離(1 − コサイン類似度。ObjectBox の COSINE と同じ尺度で、小さいほど近い)。
- Recall@k: 上位 k 件に入った正解の割合。MRR: 最初の正解の順位の逆数の平均。nDCG@k: 正解が上位にあるほど高い。
- 「関連あり」と「関連なし」の距離の分布の重なりが小さいほど、しきい値で綺麗に分けられる。
- 「提案」は、距離が c 以下なら関連ありとしたときの F1 が最大になる c。`maxSearchDistance`(ハイブリッド検索)の目安で、
  `1 − c` が `minRagSimilarity`(チャット)の目安。

## しきい値への反映

1. モデルごとの値は `EmbeddingModelProfile`(`domain/provider/EmbeddingModelProfile.kt`)に書く。
   購読の関連度の境目も `minRagSimilarity` を基準にする。記事どうしの類似度が高めに出る分は `EmbeddingModels.documentSimilarityOffset` に書く。
2. 評価データは 20 件・14 件と小さいので、提案値は目安として、実際のブックマークで検索した体感も合わせて決める。
   評価データを増やすときは `ja_bookmarks.json` に文書と質問を足す(質問の `relevant` には文書の ID を書く。
   質問の文を文書のタイトルや本文と同じにしない)。
3. 検索は現在の埋め込みモデルの版(`modelVersion`)のベクトルだけを比べる。モデルを替えた直後は、
   全ブックマークの再埋め込みが終わるまで(AI の設定画面の「検索インデックスを更新中」)、検索結果が少なくなる。

## 注意

- 入力は `EmbeddingInputBuilder` でアプリと同じ作り方にしている(タイトル + 本文。文字数の予算はモデルの `maxInputTokens` から決まる)。
- 対応する MediaPipe の TextEmbedder が EmbeddingGemma 2 を読めるかは未確認。読めない場合、計測は skip される。

## 重複・関連のしきい値(未評価)

「重複と関連」の画面(`ui/duplicates`)は、同じ距離(コサイン距離)を使って次の 2 つを見つける。

| 値 | 意味 | 標準 |
| --- | --- | --- |
| `nearDuplicateDistance` | この距離以下なら「同じ内容かもしれない」重複の候補にする | 0.10 |
| `relatedDistance` | この距離以下をつなげて「関連するまとまり」にする | 0.26 |

- 値は `DuplicateSensitivity`(`domain/bookmark/duplicates/DuplicateDetection.kt`)にまとめてあり、画面の「似ているかの見分け方」(厳しめ 0.06/0.20・標準・ゆるめ 0.16/0.32)で利用者が切り替えられる。直すときはこの enum だけを変える。
- **この値は評価していない。** `ja_bookmarks.json` は「質問に関連する文書」の距離しか測れず、「同じ内容」と「同じ話題」の境目を決めるデータが無い。まず検索の採用の上限(`maxSearchDistance` = 0.4)より十分に小さい値で始めた。
- 実機で調べるには、画面で候補の距離(「内容がよく似ています(距離 0.042)」)を見て、本当に同じ内容かを確かめる。多すぎれば「厳しめ」、見つからなければ「ゆるめ」にする。
- モデルを替えたら、距離の分布が変わるので、同じ手順で見直す(`EmbeddingModelProfile` にはまだ重複用の値を持たせていない。モデルごとに分けるときは components 側のプロファイルに足す)。

## 測った結果

### EmbeddingGemma 2(文章用 270M、LiteRT-LM、CPU)— 2026-12-23、Pixel 9a

- 速さ: 読み込みと質問 8 件で 2.7 秒、記事 1 件あたり約 0.19 秒
- 検索: Recall@1 = 0.964、MRR = 1.000。距離は関連ありが 0.177〜0.308、関連なしが 0.315〜0.516
  → `maxSearchDistance` = 0.35(関連ありに余裕を持たせた)、`minRagSimilarity` = 0.65
- 購読の関連度: 「関連が低い」に入る割合(境目は「ゆるめ」0.60・「ふつう」0.65・「きびしめ」0.70)

| 比べるもの | 強さ | 関連あり | 近いが違う | 別のテーマ |
| --- | --- | --- | --- | --- |
| テーマだけ | ゆるめ | 0% | 3% | 45% |
| テーマだけ | ふつう | 2% | 21% | 87% |
| テーマだけ | きびしめ | 10% | 56% | 96% |
| テーマ + 残した記事 4 件 | ふつう | 2% | 21% | 83% |
| 残した記事だけ(ブログなど) | ふつう | 7% | 50% | 88% |

- 記事どうしの類似度は、関係が無くても高めに出る。差し引かないと、残した記事が 4 件あるだけで「別のテーマ」を分ける割合が 87% → 12% に落ちた。
  0.08 を引くと 83% に戻る
- 実際の記事でも確かめた(はてなブックマークの検索 8 テーマ × 40 件。記事はリポジトリに入れていない)。架空の記事より全体に高めに出る。
  題名にキーワードがある記事が、ほかのテーマの記事より近い割合は 99.3%。「関連が低い」に入る割合は次のとおり

| 境目 | 題名にキーワードがある | 本文にだけある | ほかのテーマの記事 |
| --- | --- | --- | --- |
| 0.60(ゆるめ) | 0% | 5% | 44% |
| 0.65(ふつう) | 1% | 30% | 89% |
| 0.67 | 4% | 47% | 95% |
| 0.70(きびしめ) | 15% | 71% | 99% |

- 基準は 0.65 のままにする。上げると「宇宙」「脆弱性」のように全体に低めに出るテーマで、読みたい記事まで隠れる。
  「本文にだけある」記事には、読みたいものと語が一度出るだけのものが混ざる。後者が多いテーマ(「ロボット」など)は、「きびしめ」か除く語で減らす
- 質問の文を変える(「〜に関する記事」)、一般的な語との近さを引く、題名だけで比べる、も試したが、差は数ポイントだったので入れていない
- 評価データは小さく、記事は架空。300M(MediaPipe)とクラウドの埋め込みは、この評価データではまだ測っていない
