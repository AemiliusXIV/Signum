package dev.tempus.app

import android.content.Context
import dev.tempus.core.Progress
import dev.tempus.core.ProgressRecord
import java.io.File

/** Where the progress files live: the built-in engine's folder, or a Syncthing folder the user picked. */
interface ProgressFolder {
    val displayPath: String
    fun progressFileNames(): List<String>
    /** [includeForgotten]: keep keys whose newest line is a "forget" (they're left out by default). */
    fun loadMerged(includeForgotten: Boolean = false): Map<String, ProgressRecord>
    /** Shows joined with "Same show as…" plus this device's key moves, for grouping lists. */
    fun keyMap(): dev.tempus.core.KeyMap
    fun append(record: ProgressRecord)
    /** As given, no clock guard: carried-over records keep their own time (spec "Key moves"). */
    fun appendRaw(deviceId: String, records: List<ProgressRecord>)
    /** Every record in the folder, in merge order. */
    fun readAll(): List<ProgressRecord>
    fun readOwn(deviceId: String): String
    /** Our own history moved to a new name (records relabelled, old file removed). */
    fun rename(oldId: String, newId: String)
}

/** The built-in engine's folder: plain files in app storage. */
class EngineFolder(private val dir: File) : ProgressFolder {
    override val displayPath: String get() = "Built-in sync"

    companion object {
        // One lock for every write to our own file, whichever EngineFolder makes it: a tidy-up swapping the
        // file in while the tracker appends would lose that line.
        private val WRITES = Any()
        /** Tidied once per run of the app. */
        @Volatile var tidied = false
    }

    /**
     * Our own file down to its newest line per key (spec "Compaction"), swapped in whole. The PC does the same
     * at every start; without it the file grows with every save. Returns how many lines went.
     */
    fun compactOwn(deviceId: String): Int = synchronized(WRITES) {
        val f = File(dir, Progress.fileNameFor(deviceId))
        if (!f.exists()) return 0
        val text = f.readText()
        val before = text.lines().count { it.isNotBlank() }
        val out = Progress.compact(text)
        val after = out.lines().count { it.isNotBlank() }
        if (after >= before) return 0
        val tmp = File(dir, f.name + ".tmp") // not a progress file name, so nothing reads it halfway
        tmp.writeText(out)
        if (!tmp.renameTo(f)) { tmp.delete(); return 0 }
        TrackerHub.progressChanged()
        EngineService.engine?.let { e -> Thread { runCatching { e.scanNow(f.name) } }.start() }
        before - after
    }

    private fun files() = dir.listFiles().orEmpty().filter { it.isFile && Progress.isProgressFile(it.name) }

    override fun progressFileNames() = files().map { it.name }

    override fun loadMerged(includeForgotten: Boolean) =
        Progress.mergeFiles(files().map { it.name to it.readText() }, includeForgotten, LibraryStore.moves)

    override fun keyMap() = Progress.keyMap(files().map { it.name to it.readText() }, LibraryStore.moves)

    override fun readAll() = Progress.readFiles(files().map { it.name to it.readText() })

    override fun appendRaw(deviceId: String, records: List<ProgressRecord>): Unit = synchronized(WRITES) {
        if (records.isEmpty()) return
        dir.mkdirs()
        val f = File(dir, Progress.fileNameFor(deviceId))
        val before = if (f.exists()) f.readText() else ""
        val lead = if (before.isNotEmpty() && !before.endsWith('\n')) "\n" else ""
        f.appendText(lead + records.joinToString("") { it.toJsonLine() + "\n" })
        TrackerHub.progressChanged()
        EngineService.engine?.let { e -> Thread { runCatching { e.scanNow(f.name) } }.start() }
    }

    override fun append(record: ProgressRecord): Unit = synchronized(WRITES) {
        dir.mkdirs()
        val f = File(dir, Progress.fileNameFor(record.device))
        val before = if (f.exists()) f.readText() else ""
        val seen = Progress.seenFor(files().map { it.name to it.readText() }, record, LibraryStore.moves)
        f.appendText(Progress.appendText(before, Progress.stampedAfter(record, seen)))
        TrackerHub.progressChanged()
        EngineService.engine?.let { e -> Thread { runCatching { e.scanNow(f.name) } }.start() }
    }

    override fun readOwn(deviceId: String) = File(dir, Progress.fileNameFor(deviceId)).let { if (it.exists()) it.readText() else "" }

    override fun rename(oldId: String, newId: String): Unit = synchronized(WRITES) {
        val from = File(dir, Progress.fileNameFor(oldId))
        if (oldId == newId || !from.exists()) return
        val to = File(dir, Progress.fileNameFor(newId))
        val before = if (to.exists()) to.readText().let { if (it.isNotEmpty() && !it.endsWith('\n')) it + "\n" else it } else ""
        to.writeText(before + Progress.renamed(from.readText(), newId))
        from.delete()
        TrackerHub.progressChanged()
        EngineService.engine?.let { e -> Thread { runCatching { e.scanNow(to.name); e.scanNow(from.name) } }.start() }
    }

    /** Adds records from elsewhere (the old Syncthing folder) to our own file, without repeats. */
    fun importOwn(deviceId: String, text: String): Int {
        dir.mkdirs()
        val f = File(dir, Progress.fileNameFor(deviceId))
        val have = if (f.exists()) f.readLines().toSet() else emptySet()
        val add = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() && it !in have }
        if (add.isNotEmpty()) {
            val before = if (f.exists()) f.readText() else ""
            f.appendText((if (before.isNotEmpty() && !before.endsWith('\n')) "\n" else "") + add.joinToString("\n", postfix = "\n"))
        }
        return add.size
    }
}

object ProgressFolders {
    fun engineDir(context: Context) = File(context.filesDir, "engine-sync")

    fun current(context: Context): ProgressFolder? {
        val prefs = AppPrefs(context)
        return when (prefs.syncMode) {
            AppPrefs.SyncMode.BUILTIN -> EngineFolder(engineDir(context))
            AppPrefs.SyncMode.FOLDER -> prefs.syncTree?.let { SyncFolder(context, it) }
        }
    }

    fun isReady(prefs: AppPrefs) = prefs.syncMode == AppPrefs.SyncMode.BUILTIN || prefs.syncTree != null

    /**
     * Who already uses [name], or null when it's free. The name is also this phone's progress
     * file, so two devices sharing one would write into the same file. Checks the names other
     * devices announce and every progress file there, which covers names they used before.
     */
    fun nameTakenBy(context: Context, name: String): String? {
        val prefs = AppPrefs(context)
        // Checked even for the suggested name: a second phone of the same model suggests the same one.
        if (prefs.syncMode == AppPrefs.SyncMode.BUILTIN) {
            val dir = engineDir(context)
            for (f in dir.listFiles().orEmpty()) {
                val id = f.name.removePrefix("name-").removeSuffix(".txt")
                if (f.name.startsWith("name-") && id != prefs.engineId &&
                    runCatching { f.readText().trim() }.getOrNull() == name
                ) return "Your device \"$name\" already uses this name."
            }
        }
        // Our own name's progress file is ours (or, with built-in sync, this phone's from before a reinstall:
        // another device using the name right now has already shown up above). A Syncthing folder has no name
        // files, so there only a name this phone saved itself counts as its own.
        if (name == prefs.deviceId && (prefs.syncMode == AppPrefs.SyncMode.BUILTIN || prefs.hasDeviceId)) return null
        val files = runCatching { current(context)?.progressFileNames() }.getOrNull().orEmpty()
        if (Progress.fileNameFor(name) in files) return "Another of your devices uses, or used, this name."
        return null
    }

    /**
     * Built-in sync replaces the Syncthing folder: bring this phone's own history along.
     * Only our own file; the other devices bring theirs once they switch and pair.
     */
    fun switchToBuiltIn(context: Context): Int {
        val prefs = AppPrefs(context)
        val moved = prefs.syncTree?.let { tree ->
            runCatching { SyncFolder(context, tree).readOwn(prefs.deviceId) }.getOrDefault("")
        }.orEmpty()
        val n = EngineFolder(engineDir(context)).importOwn(prefs.deviceId, moved)
        prefs.syncMode = AppPrefs.SyncMode.BUILTIN
        TrackerHub.log(context, "switched to built-in sync; brought $n saved records along")
        EngineService.ensureRunning(context)
        return n
    }
}
