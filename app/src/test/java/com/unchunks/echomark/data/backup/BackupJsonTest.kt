package com.unchunks.echomark.data.backup

import com.unchunks.echomark.data.local.entity.BookmarkNoteEntity
import com.unchunks.echomark.data.local.entity.CategoryEntity
import com.unchunks.echomark.data.local.entity.TagAliasEntity
import com.unchunks.echomark.data.local.entity.RemovedTagEntity
import com.unchunks.components.llm.ChatRole
import com.unchunks.echomark.data.local.entity.BookmarkEntity
import com.unchunks.echomark.data.local.entity.ReviewCardEntity
import com.unchunks.echomark.data.local.entity.BookmarkTagCrossRef
import com.unchunks.echomark.data.local.entity.ChatMessageEntity
import com.unchunks.echomark.data.local.entity.ConversationEntity
import com.unchunks.echomark.data.mapper.WebSourcesJson
import com.unchunks.echomark.domain.websearch.WebSource
import com.unchunks.echomark.data.local.entity.SubscriptionEntity
import com.unchunks.echomark.data.local.entity.TagEntity
import com.unchunks.echomark.data.backup.SmartFolderBackup
import com.unchunks.echomark.domain.bookmark.model.AiStatus
import com.unchunks.echomark.domain.bookmark.model.NoteText
import com.unchunks.echomark.domain.bookmark.model.BookmarkType
import com.unchunks.echomark.domain.bookmark.model.ProcessingFailureReason
import com.unchunks.echomark.domain.bookmark.model.ProcessingStage
import com.unchunks.echomark.domain.model.TagSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupJsonTest {

    private val sample = BackupData(
        exportedAt = 1_700_000_000_000L,
        bookmarks = listOf(
            BookmarkEntity(
                id = 1, type = BookmarkType.URL, content = "本文\n\"引用\"つき", contentUri = "https://example.com/a",
                title = "記事A", summary = "要約", category = "技術", createdAt = 100, lastAccessedAt = 200,
                aiStatus = AiStatus.DONE, imageUrl = "https://example.com/og.png", siteName = "Example",
                isFavorite = true, isArchived = false, contentFetchedAt = 150, readAt = 200
            ),
            BookmarkEntity(
                id = 2, type = BookmarkType.TEXT, content = null, contentUri = null, title = "メモ",
                createdAt = 300, lastAccessedAt = 300, aiStatus = AiStatus.FAILED, isArchived = true
            ),
            BookmarkEntity(
                id = 3, type = BookmarkType.IMAGE, content = "読み取った文字", title = "写真",
                createdAt = 310, lastAccessedAt = 310, aiStatus = AiStatus.DONE,
                filePath = "attachments/0f8e-11.jpg", mimeType = "image/jpeg", fileName = "IMG_0001.jpg", fileSize = 1234L
            )
        ),
        smartFolders = listOf(
            SmartFolderBackup(
                name = "未読の資料", filter = "FAVORITES", tagNames = listOf("kotlin", "android"), tagMatch = "ANY",
                categories = listOf("技術"), types = listOf("PDF", "URL"), period = "PAST_MONTH", readState = "UNREAD",
                sortOrder = "OLDEST", createdAt = 99
            ),
            SmartFolderBackup(name = "全部")
        ),
        tags = listOf(TagEntity(10, "kotlin", isUserCreated = true), TagEntity(11, "android")),
        bookmarkTags = listOf(BookmarkTagCrossRef(1, 10, TagSource.USER), BookmarkTagCrossRef(1, 11, TagSource.AI)),
        conversations = listOf(
            ConversationEntity(
                id = 5, title = "質問", isTitleManuallySet = true, summary = "これまでの要約", createdAt = 400, updatedAt = 500,
                summaryCoveredUntil = 401
            ),
            ConversationEntity(id = 6, title = "記事Aについて", isTitleManuallySet = true, createdAt = 600, updatedAt = 700, aboutBookmarkId = 1)
        ),
        messages = listOf(
            ChatMessageEntity(id = 7, conversationId = 5, role = ChatRole.USER, content = "Aは?", createdAt = 401),
            ChatMessageEntity(
                id = 8, conversationId = 5, role = ChatRole.ASSISTANT, content = "Aは…",
                referencedBookmarkIds = "1,2", createdAt = 402
            )
        )
    )

    @Test
    fun 書き出して読み込むと全列が元に戻る() {
        val decoded = BackupJson.decode(BackupJson.encode(sample))
        assertEquals(sample, decoded.data)
        assertEquals(0, decoded.invalidRecords)
    }

    @Test
    fun 読んだ日時を書き出し_未読は書かない() {
        val text = BackupJson.encode(sample)
        val bookmarks = JSONObject(text).getJSONArray("bookmarks")
        assertEquals(200L, bookmarks.getJSONObject(0).getLong("readAt"))
        assertFalse(bookmarks.getJSONObject(1).has("readAt"))
    }

    @Test
    fun 読んだ日時の無い古い版のバックアップは_保存したあとに開いたものだけ既読として読む() {
        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":11,"exportedAt":1,"bookmarks":[
              {"id":1,"type":"TEXT","title":"開いた","createdAt":100,"lastAccessedAt":500,"aiStatus":"DONE"},
              {"id":2,"type":"TEXT","title":"開いていない","createdAt":200,"lastAccessedAt":200,"aiStatus":"DONE"},
              {"id":3,"type":"TEXT","title":"最後に開いた日時なし","createdAt":300,"aiStatus":"DONE"}
            ]}
            """.trimIndent()
        )

        assertEquals(listOf(500L, null, null), decoded.data.bookmarks.map { it.readAt })
    }

    @Test
    fun スマートフォルダはタグを名前で書き出し_条件の無い項目は省く() {
        val json = JSONObject(BackupJson.encode(sample))
        val folders = json.getJSONArray("smartFolders")

        val first = folders.getJSONObject(0)
        assertEquals("未読の資料", first.getString("name"))
        assertEquals(listOf("kotlin", "android"), (0 until first.getJSONArray("tagNames").length()).map { first.getJSONArray("tagNames").getString(it) })
        assertEquals("PAST_MONTH", first.getString("period"))
        val second = folders.getJSONObject(1)
        assertFalse(second.has("period"))
        assertFalse(second.has("readState"))
        assertFalse(second.has("sortOrder"))
    }

    @Test
    fun スマートフォルダの無い古い版のバックアップは空として読み_壊れたものは読み飛ばす() {
        val old = BackupJson.decode("""{"format":"echomark-backup","version":12,"exportedAt":1}""")
        assertEquals(emptyList<SmartFolderBackup>(), old.data.smartFolders)

        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":13,"exportedAt":1,"smartFolders":[
              {"name":"  良い  ","tagNames":["a"," ","b"],"filter":"NEW_FILTER","types":["PDF"]},
              {"name":"   "},
              {"tagNames":["x"]}
            ]}
            """.trimIndent()
        )

        val folder = decoded.data.smartFolders.single()
        assertEquals("良い", folder.name)
        assertEquals(listOf("a", "b"), folder.tagNames)
        // 知らない値は文字列のまま持ち、読み込む側で既定に戻す
        assertEquals("NEW_FILTER", folder.filter)
        assertEquals(2, decoded.invalidRecords)
    }

    @Test
    fun 古い版のバックアップの会話は要約がまだ無いものとして読む() {
        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":5,"exportedAt":1,
             "conversations":[{"id":3,"title":"会話","isTitleManuallySet":false,"createdAt":20,"updatedAt":30}]}
            """.trimIndent()
        )

        assertEquals(null, decoded.data.conversations.single().summaryCoveredUntil)
    }

    @Test
    fun 処理の段_日時_失敗の理由は書き出さず_読み込むと空になる() {
        val inProgress = sample.bookmarks[1].copy(
            aiStatus = AiStatus.FAILED, processingStage = ProcessingStage.ANALYZE, queuedAt = 1, processingStartedAt = 2,
            stageStartedAt = 3, processingFinishedAt = 4, failureReason = ProcessingFailureReason.TIMEOUT
        )

        val text = BackupJson.encode(sample.copy(bookmarks = listOf(inProgress)))
        val decoded = BackupJson.decode(text).data.bookmarks.single()

        listOf("processingStage", "queuedAt", "stageStartedAt", "failureReason", "TIMEOUT").forEach {
            assertFalse(it, text.contains(it))
        }
        // 状態そのものは書き出す
        assertEquals(sample.bookmarks[1].copy(aiStatus = AiStatus.FAILED), decoded)
    }

    @Test
    fun ページのオフラインコピーの記録は版20から書き出し_古い版では無いものとして読む() {
        val withSnapshot = sample.bookmarks[0].copy(snapshotPath = "attachments/x.mhtml", snapshotPdfPath = "attachments/x.pdf", snapshotAt = 123L)

        val text = BackupJson.encode(sample.copy(bookmarks = listOf(withSnapshot)))
        val decoded = BackupJson.decode(text).data.bookmarks.single()

        // ファイルがあるかは読み込む側(DataManagementRepositoryImpl)で確かめる
        assertEquals("attachments/x.mhtml", decoded.snapshotPath)
        assertEquals("attachments/x.pdf", decoded.snapshotPdfPath)
        assertEquals(123L, decoded.snapshotAt)

        // 版 19 以前のファイルに書いてあっても読まない
        val old = BackupJson.decode(text.replace("\"version\":${BackupJson.CURRENT_VERSION}", "\"version\":19")).data.bookmarks.single()
        assertEquals(null, old.snapshotPath)
        assertEquals(null, old.snapshotAt)

        // 添付ファイルの置き場所以外を指すパスは受け付けない
        val unsafe = BackupJson.decode(text.replace("attachments/x.mhtml", "../../databases/x.db")).data.bookmarks.single()
        assertEquals(null, unsafe.snapshotPath)
    }

    @Test
    fun 形式名とバージョン番号を含む() {
        val json = JSONObject(BackupJson.encode(sample))
        assertEquals("echomark-backup", json.getString("format"))
        assertEquals(BackupJson.CURRENT_VERSION, json.getInt("version"))
        // 引用 ID は数値の配列で持つ
        val refs = json.getJSONArray("messages").getJSONObject(1).getJSONArray("referencedBookmarkIds")
        assertEquals(listOf(1L, 2L), (0 until refs.length()).map { refs.getLong(it) })
    }

    @Test
    fun APIキーやモデルに関する項目は含まない() {
        val text = BackupJson.encode(sample).lowercase()
        assertFalse(text.contains("apikey"))
        assertFalse(text.contains("api_key"))
        assertFalse(text.contains("model"))
    }

    @Test
    fun 空のデータも読み書きできる() {
        val empty = BackupData(0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(empty, BackupJson.decode(BackupJson.encode(empty)).data)
    }

    @Test
    fun JSONでないファイルはエラー() {
        val e = assertThrows(BackupFormatException::class.java) { BackupJson.decode("not json") }
        assertTrue(e.message!!.contains("JSON"))
    }

    @Test
    fun 別の形式のJSONはエラー() {
        assertThrows(BackupFormatException::class.java) { BackupJson.decode("""{"bookmarks":[]}""") }
    }

    @Test
    fun 添付ファイルの置き場所以外を指すパスは読み込まない() {
        val text = """
            {"format":"echomark-backup","version":4,"exportedAt":1,
             "bookmarks":[
               {"id":1,"type":"PDF","title":"a","createdAt":1,"filePath":"../databases/echomark.db","mimeType":"application/pdf"},
               {"id":2,"type":"PDF","title":"b","createdAt":1,"filePath":"attachments/ok.pdf","fileName":"b.pdf","fileSize":10}
             ]}
        """.trimIndent()
        val bookmarks = BackupJson.decode(text).data.bookmarks

        assertNull(bookmarks[0].filePath)
        assertEquals("application/pdf", bookmarks[0].mimeType)
        assertEquals("attachments/ok.pdf", bookmarks[1].filePath)
        assertEquals("b.pdf", bookmarks[1].fileName)
        assertEquals(10L, bookmarks[1].fileSize)
    }

    @Test
    fun ファイル情報の無い古い版はファイルなしとして読む() {
        val text = """
            {"format":"echomark-backup","version":3,"exportedAt":1,
             "bookmarks":[{"id":1,"type":"TEXT","title":"a","createdAt":1}]}
        """.trimIndent()
        val bookmark = BackupJson.decode(text).data.bookmarks.single()

        assertNull(bookmark.filePath)
        assertNull(bookmark.mimeType)
        assertNull(bookmark.fileName)
        assertNull(bookmark.fileSize)
    }

    @Test
    fun 本文の取得日時の無い古い版は_本文のあるURLだけ取得済みとして読む() {
        val text = """
            {"format":"echomark-backup","version":4,"exportedAt":1,
             "bookmarks":[
               {"id":1,"type":"URL","contentUri":"https://example.com/a","content":"本文","title":"a","createdAt":10},
               {"id":2,"type":"URL","contentUri":"https://example.com/b","title":"b","createdAt":20},
               {"id":3,"type":"TEXT","content":"メモ","title":"c","createdAt":30}]}
        """.trimIndent()
        val bookmarks = BackupJson.decode(text).data.bookmarks

        assertEquals(listOf(10L, null, null), bookmarks.map { it.contentFetchedAt })
    }

    @Test
    fun 新しいバージョンのバックアップはエラー() {
        val e = assertThrows(BackupFormatException::class.java) {
            BackupJson.decode("""{"format":"echomark-backup","version":99}""")
        }
        assertTrue(e.message!!.contains("アプリを更新"))
    }

    @Test
    fun 誰が付けたかの無い古い版のタグはユーザーのものとして読む() {
        val text = """
            {"format":"echomark-backup","version":2,"exportedAt":1,
             "tags":[{"id":1,"name":"kotlin"}],
             "bookmarkTags":[{"bookmarkId":1,"tagId":1},{"bookmarkId":2,"tagId":1,"source":"UNKNOWN"}]}
        """.trimIndent()
        val decoded = BackupJson.decode(text)

        assertEquals(listOf(TagEntity(1, "kotlin", isUserCreated = true)), decoded.data.tags)
        assertEquals(
            listOf(BookmarkTagCrossRef(1, 1, TagSource.USER), BookmarkTagCrossRef(2, 1, TagSource.USER)),
            decoded.data.bookmarkTags
        )
        assertEquals(0, decoded.invalidRecords)
    }

    @Test
    fun 壊れた要素だけ読み飛ばして数える() {
        val text = """
            {"format":"echomark-backup","version":1,"exportedAt":1,
             "bookmarks":[
               {"id":1,"type":"URL","contentUri":"https://a","title":"ok","createdAt":10},
               {"id":2,"type":"HOLOGRAM","title":"未知の種類","createdAt":10},
               {"id":3,"type":"TEXT","createdAt":10},
               {"id":4,"type":"TEXT","title":"未知の状態","createdAt":10,"aiStatus":"SOMETHING"}
             ],
             "tags":[{"id":1,"name":""}],
             "messages":[{"id":1,"conversationId":1,"role":"SYSTEM","content":"x","createdAt":1}]}
        """.trimIndent()
        val decoded = BackupJson.decode(text)

        assertEquals(listOf(1L, 4L), decoded.data.bookmarks.map { it.id })
        assertEquals(4, decoded.invalidRecords)
        // 省略された列は既定値で補う
        val first = decoded.data.bookmarks[0]
        assertEquals(10L, first.lastAccessedAt)
        assertNull(first.content)
        assertEquals(AiStatus.WAITING_MODEL, first.aiStatus)
        assertEquals(AiStatus.WAITING_MODEL, decoded.data.bookmarks[1].aiStatus)
    }

    @Test
    fun URLとOG画像はhttpとhttpsだけを受け付ける() {
        val text = """
            {"format":"echomark-backup","version":1,"exportedAt":1,
             "bookmarks":[
               {"id":1,"type":"URL","contentUri":"HTTPS://example.com/a","title":"ok","createdAt":10,
                "imageUrl":"http://example.com/og.png"},
               {"id":2,"type":"URL","contentUri":"intent://scan/#Intent;scheme=zxing;end","title":"intent","createdAt":10},
               {"id":3,"type":"URL","contentUri":"file:///data/data/com.unchunks.echomark/databases/echomark.db","title":"file","createdAt":10},
               {"id":4,"type":"URL","contentUri":"javascript:alert(1)","title":"js","createdAt":10},
               {"id":5,"type":"URL","contentUri":"content://com.example.provider/secret","title":"content","createdAt":10},
               {"id":6,"type":"URL","contentUri":"https://example.com/b","title":"画像だけ不正","createdAt":10,
                "imageUrl":"content://com.example.provider/image"},
               {"id":7,"type":"URL","contentUri":"https://example.com/c","title":"画像がfile","createdAt":10,
                "imageUrl":"file:///sdcard/a.png"}
             ]}
        """.trimIndent()
        val decoded = BackupJson.decode(text)

        // URL として開けないもの・端末内を指すものは読み飛ばす
        assertEquals(listOf(1L, 6L, 7L), decoded.data.bookmarks.map { it.id })
        assertEquals(4, decoded.invalidRecords)
        assertEquals("http://example.com/og.png", decoded.data.bookmarks[0].imageUrl)
        // OG 画像だけが不正なら、画像を捨ててブックマークは残す
        assertNull(decoded.data.bookmarks[1].imageUrl)
        assertNull(decoded.data.bookmarks[2].imageUrl)
    }

    @Test
    fun URLのないURL型は読み飛ばす() {
        val text = """
            {"format":"echomark-backup","version":1,"exportedAt":1,
             "bookmarks":[{"id":1,"type":"URL","title":"URLなし","createdAt":10}]}
        """.trimIndent()

        val decoded = BackupJson.decode(text)

        assertTrue(decoded.data.bookmarks.isEmpty())
        assertEquals(1, decoded.invalidRecords)
    }

    @Test
    fun 会話の固定と分けた元を書き出して読める() {
        val branched = ConversationEntity(
            id = 8, title = "分岐", createdAt = 1, updatedAt = 2, isPinned = true, branchedFromId = 5, branchedAt = 401
        )

        val decoded = BackupJson.decode(BackupJson.encode(sample.copy(conversations = listOf(branched))))

        assertEquals(branched, decoded.data.conversations.single())
    }

    @Test
    fun 会話のWeb検索のオンは書き出さず_読み込んだ会話ではオフにする() {
        val conversation = ConversationEntity(id = 9, title = "Web", createdAt = 1, updatedAt = 2, webSearchEnabled = true)

        val text = BackupJson.encode(sample.copy(conversations = listOf(conversation)))
        val decoded = BackupJson.decode(text).data.conversations.single()

        assertFalse(JSONObject(text).getJSONArray("conversations").getJSONObject(0).has("webSearchEnabled"))
        assertFalse(decoded.webSearchEnabled)
        // 手で書き換えたファイルに入っていても、オンにしない
        val edited = """
            {"format":"echomark-backup","version":22,"exportedAt":1,
             "conversations":[{"id":3,"title":"会話","isTitleManuallySet":false,"createdAt":20,"updatedAt":30,"webSearchEnabled":true}]}
        """.trimIndent()
        assertFalse(BackupJson.decode(edited).data.conversations.single().webSearchEnabled)
    }

    @Test
    fun 回答のWebのページを書き出して読め_形のおかしいものは除く() {
        val json = """
            {"format":"echomark-backup","version":22,"exportedAt":1,
             "conversations":[{"id":3,"title":"会話","isTitleManuallySet":false,"createdAt":20,"updatedAt":30}],
             "messages":[{"id":1,"conversationId":3,"role":"ASSISTANT","content":"答え [2]","referencedBookmarkIds":[],"createdAt":21,
               "webSources":[{"n":2,"url":"https://example.com/a","title":"題","domain":"example.com","excerpt":"抜粋"},
                             {"n":3,"url":"javascript:alert(1)","title":"悪い"}]}]}
        """.trimIndent()

        val message = BackupJson.decode(json).data.messages.single()
        val sources = WebSourcesJson.decode(message.webSources)

        assertEquals(listOf(WebSource(2, "https://example.com/a", "題", "example.com", "抜粋")), sources)
        val again = BackupJson.decode(BackupJson.encode(sample.copy(messages = listOf(message)))).data.messages.single()
        assertEquals(message, again)
    }

    @Test
    fun version21以前の回答はWebのページが無いものとして読む() {
        val json = """
            {"format":"echomark-backup","version":21,"exportedAt":1,
             "conversations":[{"id":3,"title":"会話","isTitleManuallySet":false,"createdAt":20,"updatedAt":30}],
             "messages":[{"id":1,"conversationId":3,"role":"ASSISTANT","content":"答え","referencedBookmarkIds":[5],"createdAt":21}]}
        """.trimIndent()

        assertEquals(null, BackupJson.decode(json).data.messages.single().webSources)
    }

    @Test
    fun version10以前の会話は固定していない_分けていない会話として読む() {
        val json = """
            {"format":"echomark-backup","version":10,"exportedAt":1,
             "conversations":[{"id":3,"title":"会話","isTitleManuallySet":false,"createdAt":20,"updatedAt":30}]}
        """.trimIndent()

        val conversation = BackupJson.decode(json).data.conversations.single()

        assertFalse(conversation.isPinned)
        assertEquals(null, conversation.branchedFromId)
        assertEquals(null, conversation.branchedAt)
    }

    @Test
    fun 通常の会話はaboutBookmarkIdを書き出さない() {
        val conversations = JSONObject(BackupJson.encode(sample)).getJSONArray("conversations")
        assertFalse(conversations.getJSONObject(0).has("aboutBookmarkId"))
        assertEquals(1L, conversations.getJSONObject(1).getLong("aboutBookmarkId"))
    }

    @Test
    fun version1の形式も読み込め_会話は通常の会話になる() {
        val text = """
            {"format":"echomark-backup","version":1,"exportedAt":1,
             "bookmarks":[{"id":1,"type":"URL","contentUri":"https://a","title":"記事","createdAt":10}],
             "tags":[],"bookmarkTags":[],
             "conversations":[{"id":3,"title":"会話","isTitleManuallySet":false,"createdAt":20,"updatedAt":30}],
             "messages":[{"id":1,"conversationId":3,"role":"USER","content":"q","referencedBookmarkIds":[],"createdAt":21}]}
        """.trimIndent()
        val decoded = BackupJson.decode(text)

        assertEquals(0, decoded.invalidRecords)
        assertEquals(
            listOf(ConversationEntity(id = 3, title = "会話", createdAt = 20, updatedAt = 30, aboutBookmarkId = null)),
            decoded.data.conversations
        )
        assertEquals(1, decoded.data.messages.size)
    }

    @Test
    fun 引用IDの変換() {
        assertEquals(listOf(1L, 22L), parseReferencedIds("1, 22,x"))
        assertEquals(emptyList<Long>(), parseReferencedIds(null))
        assertEquals("3,4", formatReferencedIds(listOf(3, 4)))
        assertNull(formatReferencedIds(emptyList()))
    }
    @Test
    fun 手で直した要約の印は書き出して読み込める() {
        val edited = sample.bookmarks[0].copy(summary = "直した要約", summaryEdited = true)
        val data = sample.copy(bookmarks = listOf(edited, sample.bookmarks[1]))

        val json = JSONObject(BackupJson.encode(data))
        val bookmarks = json.getJSONArray("bookmarks")

        assertTrue(bookmarks.getJSONObject(0).getBoolean("summaryEdited"))
        // 手で直していないものには書かない(古い版と同じ形のまま)
        assertFalse(bookmarks.getJSONObject(1).has("summaryEdited"))
        assertEquals(data, BackupJson.decode(json.toString()).data)
    }

    @Test
    fun 古い版のバックアップの要約は手で直していないものとして読む() {
        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":6,"exportedAt":1,
             "bookmarks":[{"id":1,"type":"TEXT","title":"メモ","summary":"要約","createdAt":10,"aiStatus":"DONE"}]}
            """.trimIndent()
        )

        assertFalse(decoded.data.bookmarks.single().summaryEdited)
        assertEquals("要約", decoded.data.bookmarks.single().summary)
    }


    @Test
    fun タグの親は書き出して読み込め_親が無ければ省略する() {
        val data = sample.copy(
            tags = listOf(
                TagEntity(10, "プログラミング", isUserCreated = true),
                TagEntity(11, "Android", isUserCreated = true, parentId = 10)
            )
        )

        val text = BackupJson.encode(data)
        val decoded = BackupJson.decode(text).data.tags

        assertEquals(data.tags, decoded)
        assertEquals(1, Regex("\"parentId\"").findAll(text.substringAfter("\"tags\":").substringBefore("\"bookmarkTags\"")).count())
    }

    @Test
    fun 階層を持たない古い版のバックアップではタグは最上位として読む() {
        val old = """{"format":"echomark-backup","version":7,"exportedAt":1,"bookmarks":[],
            "tags":[{"id":1,"name":"kotlin","isUserCreated":true}],"bookmarkTags":[],"conversations":[],"messages":[]}"""

        val tags = BackupJson.decode(old).data.tags

        assertEquals(listOf(TagEntity(1, "kotlin", isUserCreated = true, parentId = null)), tags)
    }


    @Test
    fun タグの別名と外したタグの記録を書き出して読み込める() {
        val data = sample.copy(
            tagAliases = listOf(TagAliasEntity(aliasKey = "ネコ".lowercase(), alias = "ネコ", tagId = 10)),
            removedTags = listOf(RemovedTagEntity(bookmarkId = 1, tagKey = "android", tagName = "Android", removedAt = 700))
        )

        val decoded = BackupJson.decode(BackupJson.encode(data)).data

        assertEquals(data.tagAliases, decoded.tagAliases)
        assertEquals(data.removedTags, decoded.removedTags)
    }

    @Test
    fun 別名のキーは別名から作り直し_壊れた要素は読み飛ばす() {
        val text = """{"format":"echomark-backup","version":9,"exportedAt":1,"bookmarks":[],"tags":[],"bookmarkTags":[],
            "conversations":[],"messages":[],
            "tagAliases":[{"alias":"　ＡＮＤＲＯＩＤ ","tagId":3},{"alias":"","tagId":3},{"alias":"x"}],
            "removedTags":[{"bookmarkId":1,"tagName":"  Ｋｏｔｌｉｎ","removedAt":7},{"bookmarkId":1}]}"""

        val decoded = BackupJson.decode(text)

        assertEquals(listOf(TagAliasEntity("android", "ANDROID", 3)), decoded.data.tagAliases)
        assertEquals(listOf(RemovedTagEntity(1, "kotlin", "Kotlin", 7)), decoded.data.removedTags)
        assertEquals(3, decoded.invalidRecords)
    }

    @Test
    fun 別名も記録も無い古い版のバックアップは空として読む() {
        val old = """{"format":"echomark-backup","version":8,"exportedAt":1,"bookmarks":[],
            "tags":[],"bookmarkTags":[],"conversations":[],"messages":[]}"""

        val data = BackupJson.decode(old).data

        assertTrue(data.tagAliases.isEmpty())
        assertTrue(data.removedTags.isEmpty())
    }


    @Test
    fun ユーザーのカテゴリとカテゴリを選んだ印を書き出して読み込める() {
        val data = sample.copy(
            bookmarks = sample.bookmarks.map { if (it.id == 1L) it.copy(categoryEdited = true) else it },
            categories = listOf(
                CategoryEntity(name = "旅行", description = "行き先や宿の情報", createdAt = 10),
                CategoryEntity(name = "読書メモ", description = "", createdAt = 20)
            )
        )

        val text = BackupJson.encode(data)
        val decoded = BackupJson.decode(text).data

        assertEquals(data.categories, decoded.categories)
        assertEquals(setOf(1L), decoded.bookmarks.filter { it.categoryEdited }.map { it.id }.toSet())
        // 選んでいないブックマークには印を書かない
        assertEquals(1, Regex("\"categoryEdited\"").findAll(text).count())
    }

    @Test
    fun カテゴリの無い古い版のバックアップは_カテゴリ無しで_AIが付けたものとして読む() {
        val old = """{"format":"echomark-backup","version":9,"exportedAt":1,"bookmarks":[
            {"id":1,"type":"TEXT","title":"t","category":"技術","createdAt":1,"aiStatus":"DONE"}],
            "tags":[],"bookmarkTags":[],"conversations":[],"messages":[]}"""

        val data = BackupJson.decode(old).data

        assertTrue(data.categories.isEmpty())
        assertEquals("技術", data.bookmarks.single().category)
        assertFalse(data.bookmarks.single().categoryEdited)
    }

    @Test
    fun 名前の無いカテゴリは読み飛ばし_名前と説明の前後の空白は除く() {
        val text = """{"format":"echomark-backup","version":10,"exportedAt":1,"bookmarks":[],"tags":[],"bookmarkTags":[],
            "conversations":[],"messages":[],"categories":[{"name":"  旅行 ","description":" 説明 ","createdAt":5},{"name":" "},{"description":"x"}]}"""

        val decoded = BackupJson.decode(text)

        assertEquals(listOf(CategoryEntity(name = "旅行", description = "説明", createdAt = 5)), decoded.data.categories)
        assertEquals(2, decoded.invalidRecords)
    }

    @Test
    fun 購読は種類_URL_タイトル_サイト_登録日時_有効かどうかだけ書き出し_確認の状態は含めない() {
        val subscription = SubscriptionEntity(
            id = 7, type = "YOUTUBE", feedUrl = "https://www.youtube.com/feeds/videos.xml?channel_id=UCabcdefghijklmnopqrstuv",
            title = "チャンネル", siteUrl = "https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv", createdAt = 123L, enabled = false,
            lastCheckedAt = 999L, lastSuccessAt = 998L, etag = "\"e\"", lastModified = "Mon", failureCount = 3, lastError = "失敗", seenKeys = "a\nb"
        )

        val text = BackupJson.encode(sample.copy(subscriptions = listOf(subscription)))
        val decoded = BackupJson.decode(text).data.subscriptions.single()

        listOf("lastCheckedAt", "etag", "lastError", "seenKeys", "failureCount").forEach { assertFalse(it, text.contains(it)) }
        assertEquals("YOUTUBE", decoded.type)
        assertEquals(subscription.feedUrl, decoded.feedUrl)
        assertEquals("チャンネル", decoded.title)
        assertEquals(subscription.siteUrl, decoded.siteUrl)
        assertEquals(123L, decoded.createdAt)
        assertFalse(decoded.enabled)
        // 確認の状態は空で、読み込んだ端末では最初の確認から始まる
        assertEquals(null, decoded.lastCheckedAt)
        assertEquals("", decoded.seenKeys)
        assertEquals(0, decoded.failureCount)
    }

    @Test
    fun 購読の絞り込みと検索の種類は書き出して読み戻せ_古い版では絞り込まない() {
        val subscription = SubscriptionEntity(
            type = "SEARCH", feedUrl = "https://qiita.com/tags/kotlin/feed", title = "kotlin", createdAt = 1L,
            includeWords = "Compose\nlarge language model", excludeWords = "PR"
        )

        val text = BackupJson.encode(sample.copy(subscriptions = listOf(subscription)))
        val decoded = BackupJson.decode(text).data.subscriptions.single()

        assertEquals("SEARCH", decoded.type)
        assertEquals("Compose\nlarge language model", decoded.includeWords)
        assertEquals("PR", decoded.excludeWords)
        // 絞り込みの無い購読は書き出さない
        val plain = BackupJson.encode(sample.copy(subscriptions = listOf(subscription.copy(includeWords = "", excludeWords = ""))))
        assertFalse(plain.contains("includeWords"))

        val old = BackupJson.decode(
            """{"format":"echomark-backup","version":23,"exportedAt":1,"subscriptions":[
              {"type":"PAPER","feedUrl":"https://export.arxiv.org/api/query?search_query=all%3Ax","title":"x","createdAt":5}]}"""
        ).data.subscriptions.single()
        assertEquals("PAPER", old.type)
        assertEquals("", old.includeWords)
        assertEquals("", old.excludeWords)
    }

    @Test
    fun 購読の確認の頻度と通知は書き出して読み戻せ_既定と古い版は毎晩で通知しない() {
        val subscription = SubscriptionEntity(
            type = "RSS", feedUrl = "https://example.com/feed", title = "t", createdAt = 1L, checkInterval = "HOURLY", notify = true
        )

        val decoded = BackupJson.decode(BackupJson.encode(sample.copy(subscriptions = listOf(subscription)))).data.subscriptions.single()
        assertEquals("HOURLY", decoded.checkInterval)
        assertTrue(decoded.notify)
        val plain = BackupJson.encode(sample.copy(subscriptions = listOf(subscription.copy(checkInterval = "NIGHTLY", notify = false))))
        assertFalse(plain.contains("checkInterval"))
        assertFalse(plain.contains("\"notify\""))

        val old = BackupJson.decode(
            """{"format":"echomark-backup","version":25,"exportedAt":1,"subscriptions":[
              {"type":"RSS","feedUrl":"https://example.com/a","title":"a","createdAt":5,"checkInterval":"EVERY_MINUTE"}]}"""
        ).data.subscriptions.single()
        assertEquals("NIGHTLY", old.checkInterval)
        assertFalse(old.notify)
    }

    @Test
    fun 購読のAIの関連度で絞る強さは書き出して読み戻せ_オフと古い版と読めない値はオフ() {
        val subscription = SubscriptionEntity(
            type = "SEARCH", feedUrl = "https://hnrss.org/newest?q=rust", title = "rust", createdAt = 1L, relevanceLevel = "STRICT"
        )

        val text = BackupJson.encode(sample.copy(subscriptions = listOf(subscription)))
        assertEquals("STRICT", BackupJson.decode(text).data.subscriptions.single().relevanceLevel)
        // オフ(既定)なら書かない
        assertFalse(BackupJson.encode(sample.copy(subscriptions = listOf(subscription.copy(relevanceLevel = "OFF")))).contains("relevanceLevel"))

        val decoded = BackupJson.decode(
            """{"format":"echomark-backup","version":25,"exportedAt":1,"subscriptions":[
              {"type":"RSS","feedUrl":"https://example.com/a","title":"a","createdAt":5},
              {"type":"RSS","feedUrl":"https://example.com/b","title":"b","createdAt":5,"relevanceLevel":"EXTREME"}]}"""
        ).data.subscriptions
        assertEquals(listOf("OFF", "OFF"), decoded.map { it.relevanceLevel })
    }

    @Test
    fun 購読の絞り込みの語は改行や長すぎる語を整えて読む() {
        val decoded = BackupJson.decode(
            """{"format":"echomark-backup","version":24,"exportedAt":1,"subscriptions":[
              {"type":"RSS","feedUrl":"https://example.com/feed","title":"t","createdAt":5,
               "includeWords":["a\nb", "  ", "${"x".repeat(80)}", 3],"excludeWords":"文字列は読まない"}]}"""
        ).data.subscriptions.single()

        assertEquals(listOf("a b", "x".repeat(50), "3"), decoded.includeWords.split('\n'))
        assertEquals("", decoded.excludeWords)
    }

    @Test
    fun 購読の無い古い版は空として読み_http以外のURLや壊れたものは読み飛ばす() {
        val old = BackupJson.decode("""{"format":"echomark-backup","version":13,"exportedAt":1}""")
        assertEquals(emptyList<SubscriptionEntity>(), old.data.subscriptions)

        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":14,"exportedAt":1,"subscriptions":[
              {"type":"SOMETHING_NEW","feedUrl":"https://example.com/feed","title":"  良い  ","createdAt":5},
              {"type":"RSS","feedUrl":"javascript:alert(1)","title":"悪い"},
              {"type":"RSS","feedUrl":"file:///data/data/x","title":"ファイル"},
              {"type":"RSS","title":"URL なし"},
              {"type":"RSS","feedUrl":"https://example.com/other","siteUrl":"ftp://example.com"}
            ]}
            """.trimIndent()
        )

        assertEquals(2, decoded.data.subscriptions.size)
        val first = decoded.data.subscriptions[0]
        // 知らない種類は RSS、タイトルは前後の空白を除く、enabled が無ければ有効
        assertEquals("RSS", first.type)
        assertEquals("良い", first.title)
        assertTrue(first.enabled)
        // タイトルが無ければ URL、http 以外のサイトの URL は捨てる
        val second = decoded.data.subscriptions[1]
        assertEquals("https://example.com/other", second.title)
        assertEquals(null, second.siteUrl)
        assertEquals(3, decoded.invalidRecords)
    }

    @Test
    fun ノートは引用つきで書き出して読み戻せ_引用が無ければ省く() {
        val notes = listOf(
            BookmarkNoteEntity(id = 3, bookmarkId = 1, text = "引用つき", quote = "本文の一部", createdAt = 10, updatedAt = 20),
            BookmarkNoteEntity(id = 4, bookmarkId = 1, text = "引用なし", createdAt = 30, updatedAt = 30)
        )

        val text = BackupJson.encode(sample.copy(notes = notes))
        val decoded = BackupJson.decode(text).data.notes

        // ID は書き出さない(読み込み側で振り直す)。読み戻すと 0
        assertEquals(listOf(0L, 0L), decoded.map { it.id })
        assertEquals(listOf(1L, 1L), decoded.map { it.bookmarkId })
        assertEquals(listOf("引用つき", "引用なし"), decoded.map { it.text })
        assertEquals(listOf<String?>("本文の一部", null), decoded.map { it.quote })
        assertEquals(listOf(10L, 30L), decoded.map { it.createdAt })
        assertEquals(listOf(20L, 30L), decoded.map { it.updatedAt })
        assertFalse(text.substringAfter("\"notes\"").substringAfter("引用なし").contains("quote"))
    }

    @Test
    fun ノートの無い古い版は空として読み_空や壊れたノートは読み飛ばし_長すぎる文章は切る() {
        val old = BackupJson.decode("""{"format":"echomark-backup","version":14,"exportedAt":1}""")
        assertEquals(emptyList<BookmarkNoteEntity>(), old.data.notes)

        val long = "あ".repeat(NoteText.MAX_TEXT + 50)
        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":15,"exportedAt":1,"notes":[
              {"bookmarkId":1,"text":"  良い  ","quote":"  ","createdAt":5},
              {"bookmarkId":1,"text":"   ","createdAt":6},
              {"text":"ブックマークの指定なし"},
              {"bookmarkId":2,"text":"$long","createdAt":9,"updatedAt":3}
            ]}
            """.trimIndent()
        )

        assertEquals(2, decoded.data.notes.size)
        val first = decoded.data.notes[0]
        // 前後の空白を除く。空白だけの引用は引用なし。更新日時が無ければ作成日時
        assertEquals("良い", first.text)
        assertEquals(null, first.quote)
        assertEquals(5L, first.updatedAt)
        val second = decoded.data.notes[1]
        assertEquals(NoteText.MAX_TEXT, second.text.length)
        // 更新日時が作成日時より前なら作成日時にそろえる
        assertEquals(9L, second.updatedAt)
        assertEquals(2, decoded.invalidRecords)
    }

    @Test
    fun コレクションは名前と入れているブックマークを書き出して読み戻せ_説明が無ければ省く() {
        val collections = listOf(
            CollectionBackup("旅行の計画", "夏の旅行", 10, listOf(CollectionItemBackup(1, 11), CollectionItemBackup(2, 12))),
            CollectionBackup("空のコレクション", null, 20, emptyList())
        )

        val text = BackupJson.encode(sample.copy(collections = collections))
        val decoded = BackupJson.decode(text).data.collections

        assertEquals(collections, decoded)
        assertFalse(text.substringAfter("空のコレクション").substringBefore("}").contains("description"))
    }

    @Test
    fun コレクションの無い古い版は空として読み_名前の無い物や壊れた入れ方は読み飛ばす() {
        val old = BackupJson.decode("""{"format":"echomark-backup","version":15,"exportedAt":1}""")
        assertEquals(emptyList<CollectionBackup>(), old.data.collections)

        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":16,"exportedAt":1,"collections":[
              {"name":"  良い  ","description":"  ","createdAt":5,"items":[{"bookmarkId":1,"addedAt":6},{"addedAt":7},{"bookmarkId":3}]},
              {"name":"   ","items":[]},
              {"description":"名前なし"}
            ]}
            """.trimIndent()
        )

        assertEquals(1, decoded.data.collections.size)
        val collection = decoded.data.collections.single()
        // 前後の空白を除く。空白だけの説明は説明なし。bookmarkId の無い入れ方は読み飛ばし、日時が無ければ 0
        assertEquals("良い", collection.name)
        assertEquals(null, collection.description)
        assertEquals(listOf(CollectionItemBackup(1, 6), CollectionItemBackup(3, 0)), collection.items)
        assertEquals(2, decoded.invalidRecords)
    }

    @Test
    fun リンク切れの確認をしないブックマークのIDを書き出して読み戻せる() {
        val text = BackupJson.encode(sample.copy(linkCheckMutedBookmarkIds = listOf(3, 7)))

        assertEquals(listOf(3L, 7L), BackupJson.decode(text).data.linkCheckMutedBookmarkIds)
        // 確認の状態(失敗の回数・切れた日時)は端末の中のもので、書き出さない
        listOf("failureCount", "deadAt", "lastReason", "firstFailedAt").forEach { assertFalse(it, text.contains(it)) }
    }

    @Test
    fun 確認しないの無い古い版は空として読み_壊れたIDは読み飛ばす() {
        val old = BackupJson.decode("""{"format":"echomark-backup","version":16,"exportedAt":1}""")
        assertEquals(emptyList<Long>(), old.data.linkCheckMutedBookmarkIds)

        val decoded = BackupJson.decode("""{"format":"echomark-backup","version":17,"exportedAt":1,"linkCheckMuted":[4,"x",-1,9]}""")

        assertEquals(listOf(4L, 9L), decoded.data.linkCheckMutedBookmarkIds)
    }

    // ---- 場所(version 18) ----

    @Test
    fun 場所は書き出して読み込める() {
        val located = sample.bookmarks[0].copy(latitude = 35.6812, longitude = 139.7671, placeName = "東京駅")
        val decoded = BackupJson.decode(BackupJson.encode(sample.copy(bookmarks = listOf(located)))).data.bookmarks.single()
        assertEquals(35.6812, decoded.latitude!!, 0.0)
        assertEquals(139.7671, decoded.longitude!!, 0.0)
        assertEquals("東京駅", decoded.placeName)
    }

    @Test
    fun 場所の無いブックマークには場所の項目を書かない() {
        val text = BackupJson.encode(sample)
        assertFalse(text.contains("latitude"))
        assertFalse(text.contains("placeName"))
    }

    @Test
    fun 名前だけの場所も残る() {
        val nameOnly = sample.bookmarks[0].copy(placeName = "どこか")
        val decoded = BackupJson.decode(BackupJson.encode(sample.copy(bookmarks = listOf(nameOnly)))).data.bookmarks.single()
        assertEquals(null, decoded.latitude)
        assertEquals("どこか", decoded.placeName)
    }

    @Test
    fun 古い版のバックアップは場所なしとして読む() {
        // version 17 以前に場所の項目があっても(あり得ないが)読まない
        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":17,"exportedAt":1,"bookmarks":[
              {"id":1,"type":"TEXT","title":"t","createdAt":5,"latitude":35.0,"longitude":139.0,"placeName":"x"}
            ]}
            """.trimIndent()
        ).data.bookmarks.single()
        assertEquals(null, decoded.latitude)
        assertEquals(null, decoded.longitude)
        assertEquals(null, decoded.placeName)
    }

    @Test
    fun 壊れた座標は座標なしとして読み_ブックマーク自体は読む() {
        fun decode(lat: String, lng: String) = BackupJson.decode(
            """
            {"format":"echomark-backup","version":18,"exportedAt":1,"bookmarks":[
              {"id":1,"type":"TEXT","title":"t","createdAt":5,$lat$lng"placeName":"  カフェ  "}
            ]}
            """.trimIndent()
        ).data.bookmarks.single()

        // 範囲外・片方だけ・数値でない値は、座標なし(名前は残る)
        listOf(
            decode("\"latitude\":91.0,", "\"longitude\":10.0,"),
            decode("\"latitude\":10.0,", "\"longitude\":-181.0,"),
            decode("\"latitude\":10.0,", ""),
            decode("", "\"longitude\":10.0,"),
            decode("\"latitude\":\"北\",", "\"longitude\":10.0,")
        ).forEach {
            assertEquals(null, it.latitude)
            assertEquals(null, it.longitude)
            assertEquals("カフェ", it.placeName)
        }
    }

    @Test
    fun 場所の名前は100文字までにする() {
        val long = "あ".repeat(150)
        val decoded = BackupJson.decode(
            """{"format":"echomark-backup","version":18,"exportedAt":1,"bookmarks":[{"id":1,"type":"TEXT","title":"t","createdAt":5,"placeName":"$long"}]}"""
        ).data.bookmarks.single()
        assertEquals(100, decoded.placeName!!.length)
    }

    // ---- あとで読む・復習(version 19) ----

    @Test
    fun あとで読むと復習のカードは書き出して読み込める() {
        val bookmark = sample.bookmarks[0].copy(readingListAt = 1234L)
        val card = ReviewCardEntity(
            bookmarkId = 1, dueAt = 5_000, intervalDays = 8, easePermille = 2350, repetitions = 3, lapses = 1,
            lastReviewedAt = 4_000, createdAt = 100
        )
        val decoded = BackupJson.decode(BackupJson.encode(sample.copy(bookmarks = listOf(bookmark), reviewCards = listOf(card)))).data
        assertEquals(1234L, decoded.bookmarks.single().readingListAt)
        assertEquals(listOf(card), decoded.reviewCards)
    }

    @Test
    fun 一度も復習していないカードは最後の復習の日時を省略する() {
        val card = ReviewCardEntity(1, 5_000, 0, 2500, 0, 0, null, 100)
        val text = BackupJson.encode(sample.copy(reviewCards = listOf(card)))
        assertFalse(text.contains("lastReviewedAt"))
        assertEquals(listOf(card), BackupJson.decode(text).data.reviewCards)
    }

    @Test
    fun あとで読むにも復習にも入れていなければ項目を書かない() {
        val text = BackupJson.encode(sample)
        assertFalse(text.contains("readingListAt"))
        assertEquals(emptyList<ReviewCardEntity>(), BackupJson.decode(text).data.reviewCards)
    }

    @Test
    fun 古い版のバックアップはあとで読むも復習も無いものとして読む() {
        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":18,"exportedAt":1,"bookmarks":[
              {"id":1,"type":"TEXT","title":"t","createdAt":5,"readingListAt":99}
            ],"reviewCards":[{"bookmarkId":1,"dueAt":5,"createdAt":1}]}
            """.trimIndent()
        )
        // version 18 以前に項目があっても(あり得ないが)ブックマークの「あとで読む」は読まない。カードの配列は版に関係なく読む
        assertEquals(null, decoded.data.bookmarks.single().readingListAt)
    }

    @Test
    fun 壊れたカードは範囲内に丸めて読み_日時の無いものは読まない() {
        val decoded = BackupJson.decode(
            """
            {"format":"echomark-backup","version":19,"exportedAt":1,"reviewCards":[
              {"bookmarkId":1,"dueAt":10,"intervalDays":9999,"easePermille":1,"repetitions":-5,"lapses":9999999,"createdAt":3},
              {"bookmarkId":2,"dueAt":10,"intervalDays":-4,"easePermille":99999},
              {"bookmarkId":3},
              {"dueAt":10}
            ]}
            """.trimIndent()
        ).data.reviewCards
        assertEquals(2, decoded.size)
        val first = decoded[0]
        assertEquals(365, first.intervalDays)
        assertEquals(1300, first.easePermille)
        assertEquals(0, first.repetitions)
        assertEquals(100_000, first.lapses)
        val second = decoded[1]
        assertEquals(0, second.intervalDays)
        assertEquals(3500, second.easePermille)
        // 作成日時が無ければ、次の復習の日時と同じにする
        assertEquals(10L, second.createdAt)
    }
}
