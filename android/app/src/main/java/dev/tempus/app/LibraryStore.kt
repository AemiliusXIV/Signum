package dev.tempus.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import dev.tempus.core.EpisodeKeys
import dev.tempus.core.FileHash
import dev.tempus.core.Library
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * Scans the picked video folders and keeps the result in a small JSON cache, so
 * the tracker can resolve titles without walking folders on every episode.
 */
object LibraryStore {
    private val VIDEO_EXT = Regex("""(?i)\.(mkv|mp4|m4v|avi|mov|webm|wmv|flv|ts|m2ts|mts|mpg|mpeg|ogv|3gp)$""")

    @Volatile private var cached: Library? = null

    fun current(context: Context): Library =
        cached ?: load(context).also { cached = it }

    /** Old key -> current key for this device's files (name reader v2); empty until the library is loaded. */
    val moves: Map<String, String> get() = cached?.moves.orEmpty()

    @Volatile private var carried = false

    /**
     * Spec "Key moves": the other devices don't have this phone's files, so they can't tell that an
     * old key now means a new one. Write it down for them (once per run, and after every scan).
     */
    fun carryOver(context: Context, force: Boolean = false) {
        if (carried && !force) return
        carried = true
        val folder = ProgressFolders.current(context) ?: return
        val moves = current(context).moves
        if (moves.isEmpty()) return
        val device = AppPrefs(context).deviceId
        runCatching {
            val add = dev.tempus.core.KeyMap.carryOver(folder.readAll(), moves, device, java.time.Instant.now())
            if (add.isNotEmpty()) {
                folder.appendRaw(device, add)
                TrackerHub.log(context, "told the other devices about renamed shows and episodes (${add.size} lines)")
            }
        }.onFailure { TrackerHub.log(context, "couldn't share renamed shows: $it") }
    }

    /** Read the file again next time (the PC renders write a library before starting the app). */
    internal fun forget() {
        cached = null
    }

    /** Walk every picked folder. Reuses hashes from the last scan when the file looks unchanged. */
    fun rescan(context: Context): Library {
        val previous = current(context).entries.associateBy { it.uri to it.size }
        val found = mutableListOf<Library.Entry>()
        for (tree in AppPrefs(context).videoTrees) {
            runCatching { scanTree(context, tree, previous, found) }
                .onFailure { TrackerHub.log(context, "couldn't scan a video folder: $it") }
        }
        val lib = Library(found)
        save(context, lib)
        cached = lib
        TrackerHub.log(context, "library scan: ${found.size} videos, ${lib.shows(emptyMap()).size} shows")
        carryOver(context, force = true)
        return lib
    }

    private fun scanTree(context: Context, tree: Uri, previous: Map<Pair<String, Long>, Library.Entry>, out: MutableList<Library.Entry>) {
        val cr = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootName = cr.query(
            DocumentsContract.buildDocumentUriUsingTree(tree, rootId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Videos"

        // Iterative walk; deep folder trees shouldn't blow the stack.
        val pending = ArrayDeque(listOf(rootId to rootName))
        while (pending.isNotEmpty()) {
            val (dirId, dirPath) = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId)
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            cr.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2).orEmpty()
                    if (name.startsWith(".")) continue // .stfolder, .thumbnails and friends
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        pending += id to "$dirPath/$name"
                    } else if (mime.startsWith("video/") || VIDEO_EXT.containsMatchIn(name)) {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
                        val size = if (c.isNull(3)) 0L else c.getLong(3)
                        val relPath = "$dirPath/$name"
                        // Only non-episode names need the hash: it's their only cross-device key. The old
                        // rules decide, so a file that used to be a movie keeps the hash its history is under.
                        val hash = if (EpisodeKeys.legacyFromPath(relPath) != null) null
                        else previous[uri to size]?.hash ?: runCatching { hash(context, Uri.parse(uri), size) }.getOrNull()
                        val entry = Library.Entry(relPath, uri, size, hash)
                        // Length only for videos without a number (films vs specials); 0 = read, unknown.
                        val dur = if (!entry.unnumbered) null
                        else previous[uri to size]?.durMs ?: (length(context, Uri.parse(uri)) ?: 0L)
                        out += entry.copy(durMs = dur)
                    }
                }
            }
        }
    }

    /** The video's length from its own data, or null; reads the file, so keep it off hot paths. */
    fun length(context: Context, uri: Uri): Long? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
        } finally { r.release() }
    }.getOrNull()

    private fun hash(context: Context, uri: Uri, size: Long): String =
        context.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                FileHash.compute(size) { offset, count ->
                    val buf = ByteBuffer.allocate(count)
                    ch.position(offset)
                    while (buf.hasRemaining() && ch.read(buf) >= 0) Unit
                    buf.array()
                }
            }
        }

    private fun file(context: Context) = File(context.filesDir, "library.json")

    private fun load(context: Context): Library = runCatching {
        val arr = JSONArray(file(context).readText())
        Library((0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Library.Entry(o.getString("p"), o.getString("u"), o.getLong("s"), o.optString("h").ifEmpty { null }, if (o.has("d")) o.getLong("d") else null)
        })
    }.getOrElse { Library(emptyList()) }

    private fun save(context: Context, lib: Library) {
        val arr = JSONArray()
        for (e in lib.entries) arr.put(JSONObject().put("p", e.relPath).put("u", e.uri).put("s", e.size).put("h", e.hash ?: "").apply { e.durMs?.let { put("d", it) } })
        file(context).writeText(arr.toString())
    }
}
