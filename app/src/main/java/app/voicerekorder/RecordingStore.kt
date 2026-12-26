package app.voicerekorder

import android.content.Context
import android.media.MediaMetadataRetriever
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class Recording(
    val file: File,
    val durationMs: Long,
    val createdAt: Long,
    val sizeBytes: Long,
) {
    val name: String get() = file.nameWithoutExtension
}

/** Verwaltet die Aufnahmen als .m4a-Dateien im privaten Speicher der App. */
class RecordingStore(private val context: Context) {
    private val dir = File(context.filesDir, "recordings").apply { mkdirs() }

    /** Während der Aufnahme liegt die Datei hier und erscheint erst nach dem Speichern in der Liste. */
    val tempFile = File(context.filesDir, "current.m4a")

    fun list(): List<Recording> = dir.listFiles { f -> f.extension == EXT }.orEmpty()
        .sortedByDescending { it.lastModified() }
        .map { Recording(it, duration(it), it.lastModified(), it.length()) }

    /** Übernimmt die fertige Aufnahme in die Liste. */
    fun commit(now: LocalDateTime = LocalDateTime.now()): File? {
        if (!tempFile.exists() || tempFile.length() == 0L) return null
        val base = context.getString(R.string.default_name, now.format(NAME_FORMAT))
        val target = generateSequence(1) { it + 1 }
            .map { File(dir, if (it == 1) "$base.$EXT" else "$base ($it).$EXT") }
            .first { !it.exists() }
        return target.takeIf { tempFile.renameTo(it) }
    }

    fun rename(recording: Recording, newName: String): Boolean {
        val clean = sanitize(newName)
        if (clean.isEmpty()) return false
        if (clean == recording.name) return true
        val target = File(dir, "$clean.$EXT")
        return !target.exists() && recording.file.renameTo(target)
    }

    fun delete(recording: Recording): Boolean = recording.file.delete()

    private fun duration(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: RuntimeException) {
            0L
        } finally {
            retriever.release()
        }
    }

    companion object {
        const val EXT = "m4a"
        private val NAME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss")

        /** Entfernt Zeichen, die in Dateinamen nicht erlaubt sind. */
        fun sanitize(name: String): String =
            name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").trim().trimStart('.').trim().take(80).trim()
    }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
    else "%02d:%02d".format(s / 60, s % 60)
}
