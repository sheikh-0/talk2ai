package app.talk2ai.actions

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import android.telephony.PhoneNumberUtils
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val WHATSAPP = "com.whatsapp"
internal const val WA_CALL = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"

internal data class ContactTarget(val row: Long, val name: String, val number: String, val whatsapp: Boolean, val version: Long = 0) {
    fun callIntent(): Intent {
        require(whatsapp)
        return Intent(Intent.ACTION_VIEW).setPackage(WHATSAPP)
            .setDataAndType(ContentUris.withAppendedId(Data.CONTENT_URI, row), WA_CALL)
    }
}

private val russian = "абвгдежзийклмнопрстуфхцчшщъыьэюя".toList().zip(
    "a b v g d e zh z i y k l m n o p r s t u f kh ts ch sh shch _ y _ e yu ya".split(" ")
).toMap()

private fun key(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT).replace('ё','е').replace('й','и'), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

private fun latin(value: String) = value.map { russian[it] ?: it.toString() }.joinToString("").replace("_","")

/** Reverse common Russian first-name endings only after literal and transliterated matches fail. */
private fun russianNames(name: String): Set<String> {
    if (name.length < 3 || name.any { it !in 'а'..'я' }) return emptySet()
    val stem = name.dropLast(1)
    return when {
        name.endsWith("ии") -> setOf(stem + "я")
        name.endsWith("е") -> setOf(stem + "а", stem + "я")
        name.endsWith("у") -> setOf(stem, stem + "а")
        // key() folds й into и.
        name.endsWith("ю") -> setOf(stem + "и", stem + "ь", stem + "я")
        else -> emptySet()
    }
}

/** Never pick the first of several people or numbers. Compare full names before individual words. */
internal fun matchingContacts(query: String, contacts: List<ContactTarget>): List<ContactTarget> {
    val name = key(query)
    if (name.isBlank()) return emptyList()
    val transliteration = latin(name)
    val forms = russianNames(name)
    val ranked = contacts.mapNotNull { item ->
        val label = key(item.name)
        val words = label.split(' ')
        val rank = when {
            name == label -> 0
            latin(label) == transliteration -> 1
            name in words -> 2
            words.any { latin(it) == transliteration } -> 3
            label in forms -> 4
            words.any { it in forms } -> 5
            else -> return@mapNotNull null
        }
        rank to item
    }
    val best = ranked.minOfOrNull { it.first } ?: return emptyList()
    return ranked.filter { it.first == best }.map { it.second }
        .distinctBy { if (it.whatsapp) it.row.toString() else it.number }
}

internal class ContactBook(private val context: Context) {
    suspend fun find(name: String, whatsapp: Boolean): List<ContactTarget> = withContext(Dispatchers.IO) {
        val type = if (whatsapp) WA_CALL else Phone.CONTENT_ITEM_TYPE
        val entries = mutableListOf<ContactTarget>()
        context.contentResolver.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.DISPLAY_NAME, Data.DATA_VERSION, if (whatsapp) Data.MIMETYPE else Data.DATA1),
            if (whatsapp) "mimetype=? AND account_type=?" else "mimetype=?",
            if (whatsapp) arrayOf(type, WHATSAPP) else arrayOf(type), null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val label = cursor.getString(1) ?: continue
                val raw = if (whatsapp) null else cursor.getString(3)
                if (!whatsapp && (raw == null || raw.any { !it.isDigit() && it !in "+(). -\u00a0" })) continue
                val number = if (whatsapp) "" else PhoneNumberUtils.normalizeNumber(raw)
                if (!whatsapp && !number.matches(Regex("\\+?[0-9]{5,15}"))) continue
                entries.add(ContactTarget(cursor.getLong(0), label, number, whatsapp, cursor.getLong(2)))
            }
        }
        matchingContacts(name, entries)
    }
}
