package com.vails

import com.vails.contract.MediaNote
import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.engine.JsonQueueStore
import com.vails.core.library.JsonAssetIndex
import com.vails.core.notes.JsonNoteStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CorruptJsonTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun corrupted(f: File) = f.parentFile.listFiles()!!.filter { it.name.startsWith(f.name + ".corrupt-") }

    private fun check(name: String, body: String, use: (File) -> Unit) {
        val f = File(tmp.root, name).apply { writeText(body) }
        use(f)
        assertEquals(name, listOf(body), corrupted(f).map { it.readText() })
    }

    @Test fun queueQuarantinedBeforeRewrite() = check("q.json", "[{\"id\":") { f ->
        JsonQueueStore(f).add(DownloadDraft("https://a.example.com/a.zip"))
        assertEquals(1, JsonQueueStore(f).list().size)
    }

    @Test fun queuePartialKeepsGoodEntries() =
        check("q2.json", """[{"id":"1","url":"https://a.example.com/a"},{"bad":1}]""") { f ->
            assertEquals(1, JsonQueueStore(f).list().size)
            assertEquals(1, JsonQueueStore(f).list().size)
        }

    @Test fun assetIndexQuarantined() = check("i.json", "{rusak") { f ->
        assertTrue(JsonAssetIndex(f).all().isEmpty())
        assertTrue(!f.exists())
    }

    @Test fun notesQuarantinedThenWritable() = check("n.json", "{\"notes\":[") { f ->
        val store = JsonNoteStore(f)
        assertTrue(store.all().isEmpty())
        assertTrue(!store.delete("none"))
        assertTrue(!f.exists())
    }
}
