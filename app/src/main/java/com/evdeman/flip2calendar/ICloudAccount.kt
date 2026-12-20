package com.evdeman.flip2calendar

import android.content.Context
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import android.util.Log

internal data class ICloudAccountState(
    val calendarId: String,
    val selected: DavCalendar?,
    val events: List<ICloudEventRecord>,
    val pending: Int
)

internal class ICloudEditable(
    val accountId: UUID,
    val snapshot: String,
    val original: EditableICloudEvent
)

internal class ICloudAccount(
    context: Context,
    private val credentials: ICloudCredentialStore = ICloudCredentialStore(context),
    private val transport: (ICloudCredentials) -> DavTransport = { ICloudTransport(it.email, it.password) }
) {
    private val appContext = context.applicationContext
    private val displayCache = ICloudDisplayCache()

    companion object {
        const val PREFIX = "icloud:"
        private val instances = mutableMapOf<Context, ICloudAccount>()
        private val displayExecutor = Executors.newSingleThreadExecutor()
        fun get(context: Context): ICloudAccount = synchronized(this) {
            val app = context.applicationContext
            instances.getOrPut(app) { ICloudAccount(app) }
        }
    }

    @Synchronized
    fun connected(): Boolean = credentials.load() != null

    @Synchronized
    fun connect(email: String, password: String): List<DavCalendar> {
        check(credentials.load() == null) { "Disconnect the existing iCloud account first" }
        val account = ICloudCredentials(email.trim(), password)
        require(account.email.isNotBlank() && account.password.isNotBlank()) {
            "Apple Account email and app-specific password are required"
        }
        val calendars = client(account).calendars()
        credentials.save(account)
        IcsFeedRefreshService.updateSchedule(appContext, false)
        return calendars
    }

    @Synchronized
    fun calendars(): List<DavCalendar> = client(requireAccount()).calendars()

    @Synchronized
    fun createCalendar(name: String) = client(requireAccount()).createCalendar(name)

    @Synchronized
    fun selectCalendar(calendarUrl: String): DavCalendar {
        val account = requireAccount()
        val calendar = client(account).calendars().firstOrNull { it.url.toString() == calendarUrl }
            ?: throw IOException("The selected iCloud calendar is no longer available")
        store(account).selectCalendar(calendar)
        IcsFeedRefreshService.updateSchedule(appContext, true)
        enqueueDisplayRefresh()
        return calendar
    }

    fun state(): ICloudAccountState? {
        val account = credentials.load() ?: return null
        val store = store(account)
        return synchronized(store) {
            val selected = store.selectedCalendar()
            ICloudAccountState(calendarId(account, selected), selected,
                selected?.let { store.events(it.url.toString()) }.orEmpty(), store.pendingCount())
        }
    }

    fun readOnlyReason(eventId: String): String? {
        val snapshot = state() ?: return "The iCloud account is disconnected"
        val calendar = snapshot.selected ?: return "No iCloud calendar is selected"
        if (!calendar.writable) return "This iCloud calendar does not grant write access to this account"
        val record = snapshot.events.firstOrNull { it.id == eventId }
            ?: return "This event is no longer in the selected calendar"
        if (record.error == "CONFLICT") return "Resolve this event's sync conflict before editing"
        val data = record.localData ?: return "This event is pending deletion"
        return try {
            ICalendarCodec.readEditable(data, eventId, snapshot.calendarId)
            null
        } catch (e: IOException) {
            e.message ?: "This event cannot be safely edited"
        } catch (e: IllegalArgumentException) {
            e.message ?: "This event cannot be safely edited"
        }
    }

    fun cachedDisplay(from: LocalDate, through: LocalDate, requireCurrent: Boolean = false): ICloudDisplayResult? {
        val account = credentials.load() ?: return null
        val store = store(account)
        return store.cachedDisplay(calendarId(account, store.selectedCalendar()), from, through,
            ZoneId.systemDefault(), requireCurrent)
    }

    fun display(state: ICloudAccountState, from: LocalDate, through: LocalDate): ICloudDisplayResult {
        val account = requireAccount()
        check(state.calendarId == calendarId(account, state.selected)) { "The iCloud account changed" }
        return displayCache.read(state, from, through, ZoneId.systemDefault(), store(account))
    }

    fun refreshDisplayCache() = refreshDisplayCache(notifyAfterSync = false)

    fun refreshDisplayCache(notifyAfterSync: Boolean) {
        val snapshot = state() ?: return
        if (snapshot.selected == null) return
        val today = LocalDate.now()
        val display = display(snapshot, today.minusDays(30), today.plusDays(60))
        ICloudReminders.reschedule(appContext)
        if (notifyAfterSync) synchronized(this) {
            if (state() == snapshot) ICloudReminders.notifyAfterSync(appContext, snapshot, display.events)
        }
    }

    private fun enqueueDisplayRefresh(notifyAfterSync: Boolean = false) {
        displayExecutor.execute {
            try {
                refreshDisplayCache(notifyAfterSync)
            } catch (_: Exception) {
                Log.e("ICloudDisplay", "Could not refresh saved iCloud events and reminders")
            }
        }
    }

    @Synchronized
    fun sync(): ICloudSyncResult {
        val account = requireAccount()
        val store = store(account)
        val selected = store.selectedCalendar() ?: throw IOException("Select an iCloud calendar first")
        return ICloudSync(store, client(account)).sync(selected).also { enqueueDisplayRefresh(notifyAfterSync = true) }
    }

    @Synchronized
    fun createEvent(event: LocalEvent): String {
        val account = requireAccount()
        val store = store(account)
        val calendar = store.selectedCalendar() ?: throw IOException("Select an iCloud calendar first")
        require(event.calendarId == calendarId(account, calendar)) { "The selected calendar changed" }
        val uid = UUID.randomUUID().toString()
        val data = ICalendarCodec.create(event, uid)
        return store.queueCreate(calendar, uid, data).also { enqueueDisplayRefresh() }
    }

    @Synchronized
    fun editable(eventId: String): ICloudEditable {
        val account = requireAccount()
        val store = store(account)
        val calendar = store.selectedCalendar() ?: throw IOException("Select an iCloud calendar first")
        val data = store.events(calendar.url.toString()).firstOrNull { it.id == eventId }?.localData
            ?: throw IOException("The iCloud event is no longer available")
        return ICloudEditable(account.accountId, data, ICalendarCodec.readEditable(data, eventId, calendarId(account, calendar)))
    }

    @Synchronized
    fun saveEdit(edit: ICloudEditable, changed: LocalEvent) {
        val (store, calendar) = verifySnapshot(edit)
        if (changed == edit.original.event) return
        val data = ICalendarCodec.update(edit.snapshot, edit.original, changed)
        store.queueUpdate(calendar, edit.original.event.id, data)
        enqueueDisplayRefresh()
    }

    @Synchronized
    fun deleteEvent(edit: ICloudEditable) {
        val (store, calendar) = verifySnapshot(edit)
        store.queueDelete(calendar, edit.original.event.id)
        enqueueDisplayRefresh()
    }

    @Synchronized
    fun discardAndUseServer(eventId: String) {
        val store = store(requireAccount())
        val calendar = store.selectedCalendar() ?: throw IOException("Select an iCloud calendar first")
        store.discardAndUseServer(calendar.url.toString(), eventId)
        enqueueDisplayRefresh()
    }

    @Synchronized
    fun disconnect(discardPending: Boolean = false) {
        val account = credentials.load() ?: return
        val store = store(account)
        check(discardPending || store.pendingCount() == 0) {
            "Pending iCloud changes must be synced or explicitly discarded"
        }
        store.clear()
        credentials.remove()
        ICloudReminders.clear(appContext)
        IcsFeedRefreshService.updateSchedule(appContext, false)
    }

    private fun requireAccount(): ICloudCredentials =
        credentials.load() ?: throw IOException("iCloud Calendar is not connected")

    private fun verifySnapshot(edit: ICloudEditable): Pair<ICloudStore, DavCalendar> {
        val account = requireAccount()
        check(account.accountId == edit.accountId) { "The iCloud account changed while editing" }
        val store = store(account)
        val calendar = store.selectedCalendar() ?: throw IOException("Select an iCloud calendar first")
        val current = store.events(calendar.url.toString()).firstOrNull { it.id == edit.original.event.id }
        check(current?.localData == edit.snapshot) { "The iCloud event changed while editing; reopen it" }
        return store to calendar
    }

    private fun calendarId(account: ICloudCredentials, calendar: DavCalendar?): String {
        val digest = calendar?.let {
            MessageDigest.getInstance("SHA-256").digest(it.url.toString().toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }.orEmpty()
        return "$PREFIX${account.accountId}:$digest"
    }
    private fun client(account: ICloudCredentials) = CalDavClient(transport(account))
    private fun store(account: ICloudCredentials) = ICloudStore.get(appContext, account.accountId)
}
