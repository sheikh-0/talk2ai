package app.talk2ai.diagnostics

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.FileNotFoundException

/** Read-only snapshot for an authorized ADB shell, including on non-debuggable Play installs.
 * DUMP is checked by Android. Also restrict the caller, mode and URI here. No path maps to a file. */
class DiagnosticProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        // Providers may receive their first ADB request before Application.onCreate runs.
        Diagnostics.init(requireNotNull(context))
        return true
    }
    override fun getType(uri: Uri) = "application/x-ndjson"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (Binder.getCallingUid() != Process.SHELL_UID) throw SecurityException("ADB shell required")
        if (mode != "r" || uri.toString() != "content://${requireNotNull(context).packageName}.diagnostics/events") {
            throw FileNotFoundException("Invalid diagnostic request")
        }
        val bytes = Diagnostics.snapshot()
        return openPipeHelper(uri, getType(uri), null, bytes) { pipe, _, _, _, snapshot ->
            // The caller can disconnect part-way through an export.
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe).use { it.write(snapshot) }
            } catch (_: java.io.IOException) { /* reader closed */ }
        }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
}
