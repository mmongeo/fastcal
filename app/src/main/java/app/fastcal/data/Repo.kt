package app.fastcal.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import android.util.Log
import app.fastcal.reminders.Reminders
import app.fastcal.widget.MonthWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** On-device cache of the account, its calendars and their events. */
class Repo private constructor(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val dir = File(context.filesDir, "cache").apply { mkdirs() }
    private val stateFile = File(dir, "state.json")
    private val secrets = Secrets(context)
    private val syncLock = Mutex()

    private val _state = MutableStateFlow(read<State>(stateFile) ?: State())
    val state: StateFlow<State> = _state

    /** Verifies the credentials against the server before keeping them. Call [sync] afterwards. */
    suspend fun signIn(email: String, password: String) = withContext(Dispatchers.IO) {
        CalDav(email, password).calendars()
        syncLock.withLock {
            secrets.save(password)
            update { State(email = email) }
        }
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        syncLock.withLock {
            secrets.clear()
            update { State() }
            dir.listFiles()?.filter { it != stateFile }?.forEach { it.delete() }
        }
        changed()
    }

    suspend fun setVisible(url: String, visible: Boolean) = withContext(Dispatchers.IO) {
        update { s -> s.copy(calendars = s.calendars.map { if (it.url == url) it.copy(visible = visible) else it }) }
        changed()
    }

    /** Saves a new event to the server, then syncs so it shows up. Throws [IOException] if it wasn't saved. */
    suspend fun create(draft: Draft) = withContext(Dispatchers.IO) {
        connect().create(draft.calendarUrl, draft.uid, editor().create(draft))
        update { it.copy(lastUsedCalendar = draft.calendarUrl) }
        sync()
    }

    /** An existing event being changed, as it was on the server when the form opened. */
    class Edit(
        val resource: Resource, val key: Long, val scope: Scope, val draft: Draft,
        val ofSeries: Boolean, val hasGuests: Boolean,
    )

    suspend fun open(occurrence: Occurrence, scope: Scope): Edit = withContext(Dispatchers.IO) {
        val resource = connect().get(occurrence.event.href)
        val which = if (occurrence.event.repeats || occurrence.event.originalStart != null) scope else Scope.ALL
        val draft = readable { editor().read(resource.ics, occurrence.key, which, "") }
        Edit(resource, occurrence.key, which, draft, occurrence.event.repeats || occurrence.event.originalStart != null, occurrence.event.hasGuests)
    }

    suspend fun save(edit: Edit, draft: Draft) = withContext(Dispatchers.IO) {
        if (draft == edit.draft) return@withContext
        val ics = readable { editor().edit(edit.resource.ics, edit.key, edit.scope, edit.draft, draft) }
        connect().update(edit.resource, ics)
        sync()
    }

    suspend fun delete(occurrence: Occurrence, scope: Scope) = withContext(Dispatchers.IO) {
        val dav = connect()
        val resource = dav.get(occurrence.event.href)
        val rest = readable { editor().delete(resource.ics, occurrence.key, scope) }
        if (rest == null) dav.delete(resource) else dav.update(resource, rest)
        sync()
    }

    private fun connect(): CalDav {
        val email = state.value.email ?: throw AuthException()
        return CalDav(email, secrets.load() ?: throw AuthException())
    }

    private fun editor() = IcsEditor(ZoneId.systemDefault())

    private inline fun <T> readable(action: () -> T): T = try {
        action()
    } catch (e: RuntimeException) {
        throw IOException("FastCal can't change this event. Use Fastmail instead.", e)
    }

    /** Returns false if the sync failed for a reason worth retrying. */
    suspend fun sync(): Boolean = withContext(Dispatchers.IO) {
        val ok = syncLock.withLock {
            val email = state.value.email ?: return@withLock true
            try {
                val password = secrets.load() ?: throw AuthException()
                syncCalendars(CalDav(email, password), email)
                update { it.copy(lastSync = System.currentTimeMillis(), error = null, authFailed = false) }
                true
            } catch (e: AuthException) {
                update { it.copy(error = e.message, authFailed = true) }
                true
            } catch (e: IOException) {
                update { it.copy(error = "Couldn't reach Fastmail: ${e.message}") }
                false
            }
        }
        changed()
        ok
    }

    private fun syncCalendars(dav: CalDav, email: String) {
        val zone = ZoneId.systemDefault()
        val days = Window.days(LocalDate.now(zone))
        val remote = dav.calendars()
        val expander = IcsExpander(days, email, zone)
        remote.forEach { r ->
            val old = state.value.calendars.find { it.url == r.url }
            val key = r.ctag?.let { "$CACHE_VERSION|$it|${days.start}|$zone" }
            if (key == null || key != old?.syncKey || !eventsFile(r.url).exists()) {
                write(eventsFile(r.url), dav.events(r.url, days).flatMap { expandOrSkip(expander, it) })
            }
            // Saved one at a time so an interrupted sync keeps its progress.
            update { s ->
                val prev = s.calendars.find { it.url == r.url }
                val cal = Cal(r.url, r.name, r.color ?: prev?.color ?: DEFAULT_COLOR, prev?.visible ?: true, key, r.writable)
                s.copy(calendars = if (prev == null) s.calendars + cal else s.calendars.map { if (it.url == r.url) cal else it })
            }
        }
        val urls = remote.map { it.url }
        val gone = state.value.calendars.filter { it.url !in urls }
        update { s -> s.copy(calendars = s.calendars.filter { it.url in urls }.sortedBy { urls.indexOf(it.url) }) }
        gone.forEach { eventsFile(it.url).delete() }
    }

    /** One malformed event must not block the rest of the calendar. */
    private fun expandOrSkip(expander: IcsExpander, r: Resource): List<Event> = try {
        expander.expand(r.ics, r.href)
    } catch (e: RuntimeException) {
        Log.w("FastCal", "Skipping an event that couldn't be read", e)
        emptyList()
    }

    /** Occurrences on visible calendars that touch [days], in display order. */
    fun occurrences(days: ClosedRange<LocalDate>): List<Occurrence> {
        val zone = ZoneId.systemDefault()
        return state.value.calendars.filter { it.visible }.flatMap { cal ->
            read<List<Event>>(eventsFile(cal.url)).orEmpty().flatMap { e ->
                e.spans.map { Occurrence.of(e, it, cal, zone) }
                    .filter { it.firstDay <= days.endInclusive && it.lastDay >= days.start }
            }
        }.sortedWith(Occurrence.order)
    }

    private fun changed() {
        MonthWidget.refreshAll(context)
        Reminders.schedule(context)
    }

    @Synchronized
    private fun update(change: (State) -> State) {
        _state.value = change(_state.value).also { write(stateFile, it) }
    }

    internal fun eventsFile(url: String) = File(
        dir, MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) } + ".json",
    )

    private inline fun <reified T> read(file: File): T? = try {
        json.decodeFromString<T>(AtomicFile(file).readFully().decodeToString())
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) { // corrupt or from an incompatible version
        null
    }

    private inline fun <reified T> write(file: File, value: T) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(json.encodeToString(value).encodeToByteArray())
            atomic.finishWrite(out)
        } catch (e: IOException) {
            atomic.failWrite(out)
            throw e
        }
    }

    companion object {
        /** Raise when [Event] or how it's computed changes, to fetch everything again. */
        private const val CACHE_VERSION = 2
        private const val DEFAULT_COLOR = 0xFF3F51B5.toInt()
        @Volatile private var instance: Repo? = null
        fun get(context: Context): Repo = instance ?: synchronized(this) {
            instance ?: Repo(context.applicationContext).also { instance = it }
        }
    }
}

/** Keeps the app password encrypted with a hardware-backed key that never leaves the device. */
private class Secrets(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    fun save(password: String) {
        val cipher = Cipher.getInstance(ALGORITHM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.iv + cipher.doFinal(password.encodeToByteArray())
        prefs.edit().putString("password", Base64.encodeToString(data, Base64.NO_WRAP)).commit()
    }

    fun load(): String? = try {
        prefs.getString("password", null)?.let { Base64.decode(it, Base64.NO_WRAP) }?.let { data ->
            Cipher.getInstance(ALGORITHM).run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_SIZE))
                doFinal(data, IV_SIZE, data.size - IV_SIZE).decodeToString()
            }
        }
    } catch (_: java.security.GeneralSecurityException) {
        null // key lost: the user has to sign in again
    }

    fun clear() { prefs.edit().clear().commit() }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val ALIAS = "fastcal"
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
