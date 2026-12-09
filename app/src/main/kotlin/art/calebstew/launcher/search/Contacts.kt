package art.calebstew.launcher.search

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.CancellationSignal
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A contact shown in drawer search, with the number call and message use (null: no buttons). */
data class ContactResult(val contact: ContactCandidate, val number: String?) {
    val lookupUri: Uri get() = ContactsContract.Contacts.getLookupUri(contact.id, contact.lookupKey)
}

/**
 * Reads contacts for drawer search from the system contacts provider (needs READ_CONTACTS).
 *
 * Nothing here queries anything, or registers anything, without the permission: every call
 * checks it first and quietly gives nothing otherwise. Queries run on the IO dispatcher and
 * are cancelled with the coroutine (a newer query replaces an older one). Any provider
 * failure, such as a device policy blocking work contacts, gives fewer results, never a crash.
 */
class Contacts(context: Context) {
    private val appContext = context.applicationContext
    private val resolver get() = appContext.contentResolver

    /** Decoded photos by "uri@size"; [NoPhoto] remembers a photo that couldn't be read. */
    private val photos = LruCache<String, Any>(PHOTO_CACHE_SIZE)

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /**
     * Up to [ContactSearch.MAX_RESULTS] contacts matching [query], ranked by [ContactSearch.rank].
     * [includeWork] adds the work profile's contacts through the enterprise filter, where the
     * work profile's policy allows it.
     */
    suspend fun search(query: String, includeWork: Boolean): List<ContactResult> = withContext(Dispatchers.IO) {
        if (!hasPermission() || !ContactSearch.maySearch(query)) return@withContext emptyList()
        val text = query.trim()
        cancellable { signal ->
            val personal = guarded("personal contacts") { queryContacts(ContactsContract.Contacts.CONTENT_FILTER_URI, ContactsContract.Directory.DEFAULT, text, work = false, signal) }
            val work = if (includeWork) {
                guarded("work contacts") { queryContacts(ContactsContract.Contacts.ENTERPRISE_CONTENT_FILTER_URI, ContactsContract.Directory.ENTERPRISE_DEFAULT, text, work = true, signal) }
            } else {
                null
            }
            val ranked = ContactSearch.rank(personal.orEmpty() + work.orEmpty(), text)
            val numbers = numbersFor(ranked.filter { it.hasNumber }, text, signal)
            ranked.map { ContactResult(it, numbers[it.work to it.id]) }
        }
    }

    /**
     * A contact's photo thumbnail, about [sizePx] square, or null (no permission, or it can't
     * be read). Decoded off the main thread and cached; [peekPhoto] reads the cache only.
     */
    suspend fun photo(uri: String, sizePx: Int): ImageBitmap? {
        val key = "$uri@$sizePx"
        photos.get(key)?.let { return it as? ImageBitmap }
        return withContext(Dispatchers.IO) {
            if (!hasPermission()) return@withContext null
            val bitmap = try {
                val source = ImageDecoder.createSource(resolver, Uri.parse(uri))
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val size = info.size
                    if (size.width > sizePx || size.height > sizePx) {
                        val scale = sizePx.toFloat() / maxOf(size.width, size.height)
                        decoder.setTargetSize(maxOf(1, (size.width * scale).toInt()), maxOf(1, (size.height * scale).toInt()))
                    }
                }.asImageBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "contact photo failed: ${e.javaClass.simpleName}")
                null
            }
            photos.put(key, bitmap ?: NoPhoto)
            bitmap
        }
    }

    fun peekPhoto(uri: String, sizePx: Int): ImageBitmap? = photos.get("$uri@$sizePx") as? ImageBitmap

    /** Forget decoded photos (the drawer closed), so a changed photo shows next time. */
    fun clearPhotos() = photos.evictAll()

    /**
     * Open [result] in the contacts app. Personal contacts open their lookup URI; work ones go
     * through Quick Contact, which hands enterprise contacts to the work profile's contacts
     * app. False if nothing could show it.
     */
    fun open(context: Context, result: ContactResult, bounds: Rect?): Boolean {
        val uri = result.lookupUri
        if (!result.contact.work) {
            val view = Intent(Intent.ACTION_VIEW, uri).apply { sourceBounds = bounds }
            if (start(context, view)) return true
        }
        return try {
            ContactsContract.QuickContact.showQuickContact(context, bounds, uri, ContactsContract.QuickContact.MODE_LARGE, null)
            true
        } catch (e: Exception) {
            Log.w(TAG, "quick contact failed: ${e.javaClass.simpleName}")
            false
        }
    }

    /** The dialer with [number] filled in (ACTION_DIAL: the user places the call, no CALL_PHONE). */
    fun dial(context: Context, number: String): Boolean =
        start(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))

    /** A new text message to [number] in the default SMS app. */
    fun message(context: Context, number: String): Boolean =
        start(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))

    private fun start(context: Context, intent: Intent): Boolean {
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "couldn't start ${intent.action}: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun queryContacts(base: Uri, directory: Long, text: String, work: Boolean, signal: CancellationSignal): List<ContactCandidate> {
        val uri = base.buildUpon()
            .appendPath(text)
            .appendQueryParameter(ContactsContract.DIRECTORY_PARAM_KEY, directory.toString())
            .appendQueryParameter(ContactsContract.LIMIT_PARAM_KEY, ContactSearch.CANDIDATE_LIMIT.toString())
            .build()
        val projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.LOOKUP_KEY,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
            ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            ContactsContract.Contacts.STARRED,
            ContactsContract.Contacts.HAS_PHONE_NUMBER,
        )
        val out = ArrayList<ContactCandidate>()
        resolver.query(uri, projection, null, null, null, signal)?.use { c ->
            while (c.moveToNext() && out.size < ContactSearch.CANDIDATE_LIMIT) {
                out += ContactCandidate(
                    id = c.getLong(0),
                    lookupKey = c.stringOrNull(1) ?: continue,
                    name = c.stringOrNull(2) ?: continue,
                    photoUri = c.stringOrNull(3),
                    starred = c.intOr0(4) != 0,
                    hasNumber = c.intOr0(5) != 0,
                    work = work,
                )
            }
        }
        return out
    }

    /** Best numbers for [contacts], keyed by (work, contact id). */
    private fun numbersFor(contacts: List<ContactCandidate>, text: String, signal: CancellationSignal): Map<Pair<Boolean, Long>, String> {
        if (contacts.isEmpty()) return emptyMap()
        val projection = arrayOf(Phone.CONTACT_ID, Phone.NUMBER, Phone.IS_SUPER_PRIMARY, Phone.IS_PRIMARY)
        val out = HashMap<Pair<Boolean, Long>, String>()
        val (work, personal) = contacts.partition { it.work }
        if (personal.isNotEmpty()) {
            guarded("personal numbers") {
                val ids = personal.map { it.id }
                val rows = resolver.query(
                    Phone.CONTENT_URI,
                    projection,
                    "${Phone.CONTACT_ID} IN (${ids.joinToString(",") { "?" }})",
                    ids.map { it.toString() }.toTypedArray(),
                    null,
                    signal,
                )?.use(::phoneRows).orEmpty()
                ContactSearch.bestNumbers(rows).forEach { (id, number) -> out[false to id] = number }
            }
        }
        if (work.isNotEmpty()) {
            // The enterprise provider takes no selection (and has no phone rows by contact
            // id), so look the numbers up the way the contacts were found: the same filter,
            // over phone rows, kept by contact id.
            val ids = work.mapTo(HashSet()) { it.id }
            guarded("work numbers") {
                val rows = workPhoneRows(text, projection, signal)
                ContactSearch.bestNumbers(rows.filter { it.contactId in ids }).forEach { (id, number) -> out[true to id] = number }
            }
            // The phone filter only matches names and numbers: a contact found by something
            // else (a nickname, say) is looked up again by its own name, and only its rows
            // (by contact id) are kept. Where policy blocks this, it just has no buttons.
            work.filter { (true to it.id) !in out }.forEach { contact ->
                guarded("work numbers") {
                    val rows = workPhoneRows(contact.name, projection, signal).filter { it.contactId == contact.id }
                    ContactSearch.bestNumbers(rows)[contact.id]?.let { out[true to contact.id] = it }
                }
            }
        }
        return out
    }

    /** Work profile phone rows matching [filter] (a name or number), through the enterprise filter. */
    private fun workPhoneRows(filter: String, projection: Array<String>, signal: CancellationSignal): List<PhoneRow> {
        val uri = Phone.ENTERPRISE_CONTENT_FILTER_URI.buildUpon()
            .appendPath(filter)
            .appendQueryParameter(ContactsContract.DIRECTORY_PARAM_KEY, ContactsContract.Directory.ENTERPRISE_DEFAULT.toString())
            .build()
        return resolver.query(uri, projection, null, null, null, signal)?.use(::phoneRows).orEmpty()
    }

    private fun phoneRows(c: Cursor): List<PhoneRow> {
        val rows = ArrayList<PhoneRow>()
        while (c.moveToNext() && rows.size < MAX_PHONE_ROWS) {
            val number = c.stringOrNull(1) ?: continue
            rows += PhoneRow(c.getLong(0), number, superPrimary = c.intOr0(2) != 0, primary = c.intOr0(3) != 0)
        }
        return rows
    }

    /**
     * Runs [block] with a signal that cancels its provider queries as soon as this coroutine
     * is cancelled (a newer query), rather than after they finish.
     */
    private suspend fun <T> cancellable(block: (CancellationSignal) -> T): T = coroutineScope {
        val signal = CancellationSignal()
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                signal.cancel()
            }
        }
        try {
            block(signal)
        } finally {
            watcher.cancel()
        }
    }

    /** [block]'s result, or null if the provider failed (logged without contact data). */
    private inline fun <T> guarded(what: String, block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: android.os.OperationCanceledException) {
        null // a newer query replaced this one
    } catch (e: Exception) {
        Log.w(TAG, "$what failed: ${e.javaClass.simpleName}")
        null
    }

    private object NoPhoto

    private companion object {
        const val TAG = "Contacts"
        const val PHOTO_CACHE_SIZE = 32
        const val MAX_PHONE_ROWS = 200
    }
}

private fun Cursor.stringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)
private fun Cursor.intOr0(i: Int): Int = if (isNull(i)) 0 else getInt(i)
