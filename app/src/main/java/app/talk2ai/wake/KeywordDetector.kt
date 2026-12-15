package app.talk2ai.wake

import android.content.Context
import org.vosk.Model
import org.vosk.Recognizer
import java.io.Closeable
import java.io.File
import java.util.zip.ZipInputStream

/** Grammar-constrained offline decoder. No audio or idle transcripts leave this class. */
class KeywordDetector(context: Context) : Closeable {
    private val model = Model(unpack(context).path)
    private val recognizer = try {
        Recognizer(model, 16_000f, WakePhrase.grammar).apply { setWords(true) }
    } catch (e: Exception) {
        model.close()
        throw e
    }

    fun reset() = recognizer.reset()
    fun accept(pcm: ByteArray, length: Int, named: Boolean): WakePhrase? =
        if (recognizer.acceptWaveForm(pcm, length)) WakePhrase.match(recognizer.result, named) else null

    override fun close() {
        recognizer.close()
        model.close()
    }

    private companion object {
        /** Vosk needs real files. Publish a complete directory atomically only once per model version. */
        @Synchronized
        fun unpack(context: Context): File {
            val base = context.noBackupFilesDir
            val target = File(base, "wake-en-us-0.15")
            if (target.isDirectory) return target
            val tmp = File(base, "wake-unpacking")
            tmp.deleteRecursively()
            check(tmp.mkdirs())
            ZipInputStream(context.assets.open("wake/en-us-0.15.zip").buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val file = File(tmp, entry.name.substringAfter('/'))
                    require(file.canonicalPath.startsWith(tmp.canonicalPath + "/"))
                    file.parentFile?.mkdirs()
                    file.outputStream().buffered().use { zip.copyTo(it) }
                }
            }
            check(tmp.renameTo(target))
            return target
        }
    }
}
