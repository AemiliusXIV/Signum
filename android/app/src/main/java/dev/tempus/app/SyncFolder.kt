package dev.tempus.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.tempus.core.Progress
import dev.tempus.core.ProgressRecord

/**
 * The Syncthing-shared folder, through the Storage Access Framework (the folder
 * the user picked). Same contract as desktop's ProgressStore: read every
 * device's file, only ever append to our own.
 */
class SyncFolder(context: Context, private val tree: Uri) : ProgressFolder {
    private val cr = context.contentResolver
    private val rootId = DocumentsContract.getTreeDocumentId(tree)
    private val dirUri = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)

    data class Entry(val name: String, val uri: Uri)

    /** "primary:Documents/Signum" -> "Internal storage/Documents/Signum". */
    override val displayPath: String
        get() = rootId.replaceFirst(Regex("^primary:"), "Internal storage/").replace(':', '/')

    fun list(): List<Entry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        return cr.query(children, cols, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) add(Entry(c.getString(1), DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))))
            }
        }.orEmpty()
    }

    fun progressFiles() = list().filter { Progress.isProgressFile(it.name) }

    override fun progressFileNames() = progressFiles().map { it.name }

    override fun readOwn(deviceId: String) =
        list().firstOrNull { it.name == Progress.fileNameFor(deviceId) }?.let { read(it.uri) }.orEmpty()

    override fun loadMerged(includeForgotten: Boolean): Map<String, ProgressRecord> =
        Progress.mergeFiles(progressFiles().map { it.name to read(it.uri) }, includeForgotten, LibraryStore.moves)

    override fun keyMap() = Progress.keyMap(progressFiles().map { it.name to read(it.uri) }, LibraryStore.moves)

    override fun rename(oldId: String, newId: String) {
        val old = list().firstOrNull { it.name == Progress.fileNameFor(oldId) } ?: return
        if (oldId == newId) return
        val moved = Progress.renamed(read(old.uri), newId)
        val existing = list().firstOrNull { it.name == Progress.fileNameFor(newId) }
        val uri = existing?.uri
            ?: DocumentsContract.createDocument(cr, dirUri, "application/octet-stream", Progress.fileNameFor(newId))
            ?: error("couldn't create the renamed file")
        val before = existing?.let { read(it.uri) }.orEmpty().let { if (it.isNotEmpty() && !it.endsWith('\n')) it + "\n" else it }
        cr.openOutputStream(uri, "wt")!!.use { it.write((before + moved).toByteArray()) }
        DocumentsContract.deleteDocument(cr, old.uri)
    }

    override fun readAll() = Progress.readFiles(progressFiles().map { it.name to read(it.uri) })

    override fun appendRaw(deviceId: String, records: List<ProgressRecord>) {
        if (records.isEmpty()) return
        val name = Progress.fileNameFor(deviceId)
        val existing = list().firstOrNull { it.name == name }
        val uri = existing?.uri
            ?: DocumentsContract.createDocument(cr, dirUri, "application/octet-stream", name)
            ?: error("couldn't create $name in the sync folder")
        val before = existing?.let { read(it.uri) }.orEmpty()
        val lead = if (before.isNotEmpty() && !before.endsWith('\n')) "\n" else ""
        cr.openOutputStream(uri, "wt")!!.use { it.write((before + lead + records.joinToString("") { r -> r.toJsonLine() + "\n" }).toByteArray()) }
    }

    override fun append(given: ProgressRecord) {
        val files = progressFiles()
        val seen = Progress.mergeFiles(files.map { it.name to read(it.uri) }, includeForgotten = true, moves = LibraryStore.moves)[given.key]
        val record = Progress.stampedAfter(given, seen)
        val name = Progress.fileNameFor(record.device)
        val existing = list().firstOrNull { it.name == name }
        // octet-stream so the provider doesn't tack a ".json" or ".txt" onto the name.
        val uri = existing?.uri
            ?: DocumentsContract.createDocument(cr, dirUri, "application/octet-stream", name)
            ?: error("couldn't create $name in the sync folder")
        val before = existing?.let { read(it.uri) }.orEmpty()
        val text = Progress.appendText(before, record)
        try {
            cr.openOutputStream(uri, "wa")!!.use { it.write(text.toByteArray()) }
        } catch (e: Exception) {
            // Some providers refuse append mode; rewriting our own small file is the fallback.
            cr.openOutputStream(uri, "wt")!!.use { it.write((before + text).toByteArray()) }
        }
    }

    private fun read(uri: Uri): String = cr.openInputStream(uri)?.use { it.readBytes().decodeToString() }.orEmpty()
}
