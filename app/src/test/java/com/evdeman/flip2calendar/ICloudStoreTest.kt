package com.evdeman.flip2calendar

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICloudStoreTest {
    private val store get() = ICloudStore.get(RuntimeEnvironment.getApplication(), UUID.fromString("11111111-1111-4111-8111-111111111111"))
    private val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
    private val resource = DavResource(
        "https://caldav.icloud.com/home/family/event.ics".toHttpUrl(), "\"v1\"", "server version"
    )

    @Before fun setup() = store.clear()
    @After fun cleanup() = store.clear()

    @Test
    fun keepsQueuedEditsAndDeletionInOrder() {
        val id = store.queueCreate(calendar, "generated-uid",
            "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:generated-uid\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
        store.queueUpdate(calendar, id, "edited")
        store.queueDelete(calendar, id)
        assertEquals(listOf("CREATE", "UPDATE", "DELETE"), store.operations(calendar.url.toString()).map { it.kind })
        assertNull(store.events(calendar.url.toString()).single().localData)
        assertThrows(IllegalStateException::class.java) { store.queueUpdate(calendar, id, "another edit") }
    }

    @Test
    fun completionAtomicallyBlocksLaterEditsWhenServerChangedData() {
        val original = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:generated-uid\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val id = store.queueCreate(calendar, "generated-uid", original)
        store.queueUpdate(calendar, id, original.replace("END:VEVENT", "SUMMARY:Local\r\nEND:VEVENT"))
        val operation = store.operations(calendar.url.toString()).first()
        val changed = original.replace("END:VEVENT", "X-SERVER:extra\r\nEND:VEVENT")

        store.complete(operation, resource.copy(calendarData = changed))

        val event = store.events(calendar.url.toString()).single()
        assertEquals("CONFLICT", event.error)
        assertEquals(false, event.latestKnown)
        assertEquals(changed, event.serverData)
        assertEquals(true, event.localData!!.contains("SUMMARY:Local"))
        assertEquals(listOf("UPDATE"), store.operations(calendar.url.toString()).map { it.kind })
    }

    @Test
    fun conflictRefreshKeepsLocalAndBaseVersionsUntilExplicitResolution() {
        store.refresh(calendar, listOf(resource))
        val id = store.events(calendar.url.toString()).single().id
        store.queueUpdate(calendar, id, "local edit")
        store.setError(id, "CONFLICT")
        assertThrows(IllegalStateException::class.java) { store.discardAndUseServer(calendar.url.toString(), id) }
        store.refresh(calendar, listOf(resource.copy(etag = "\"v2\"", calendarData = "remote edit")))
        val conflicted = store.events(calendar.url.toString()).single()
        assertEquals("local edit", conflicted.localData)
        assertEquals("server version", conflicted.serverData)
        assertEquals("\"v1\"", conflicted.etag)
        assertEquals("remote edit", conflicted.latestData)
        store.discardAndUseServer(calendar.url.toString(), id)
        val resolved = store.events(calendar.url.toString()).single()
        assertEquals("remote edit", resolved.localData)
        assertEquals("\"v2\"", resolved.etag)
        assertEquals(emptyList<ICloudOperation>(), store.operations(calendar.url.toString()))
    }

    @Test
    fun remoteDeletionDoesNotErasePendingLocalChanges() {
        store.refresh(calendar, listOf(resource))
        val id = store.events(calendar.url.toString()).single().id
        store.queueUpdate(calendar, id, "local edit")
        store.setError(id, "CONFLICT")
        store.refresh(calendar, emptyList())
        assertEquals("local edit", store.events(calendar.url.toString()).single().localData)
        store.discardAndUseServer(calendar.url.toString(), id)
        assertEquals(emptyList<ICloudEventRecord>(), store.events(calendar.url.toString()))
    }

    @Test
    fun uncertainCreateRequiresRefreshBeforeExplicitDiscard() {
        val id = store.queueCreate(calendar, "generated-uid",
            "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:generated-uid\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
        store.setError(id, "UNCERTAIN")
        assertThrows(IllegalStateException::class.java) { store.discardAndUseServer(calendar.url.toString(), id) }
        store.refresh(calendar, emptyList())
        store.setError(id, "UNCERTAIN")
        assertThrows(IllegalStateException::class.java) { store.discardAndUseServer(calendar.url.toString(), id) }
        store.refresh(calendar, emptyList())
        store.discardAndUseServer(calendar.url.toString(), id)
        assertEquals(0, store.pendingCount())
        assertEquals(emptyList<ICloudEventRecord>(), store.events(calendar.url.toString()))
    }

    @Test
    fun readOnlyPendingChangeCanBeDiscardedOnlyAfterRefresh() {
        store.refresh(calendar, listOf(resource))
        val id = store.events(calendar.url.toString()).single().id
        store.queueUpdate(calendar, id, "pending edit")
        store.setError(id, "READ_ONLY")
        assertThrows(IllegalStateException::class.java) { store.discardAndUseServer(calendar.url.toString(), id) }
        store.refresh(calendar.copy(writable = false), listOf(resource))
        store.discardAndUseServer(calendar.url.toString(), id)
        assertEquals("server version", store.events(calendar.url.toString()).single().localData)
        assertEquals(0, store.pendingCount())
    }

    @Test
    fun doesNotAcceptWritesToReadOnlyCalendar() {
        assertThrows(IllegalStateException::class.java) {
            store.queueCreate(calendar.copy(writable = false), "uid", "data")
        }
    }

    @Test
    fun keepsPendingChangesIsolatedAcrossAccounts() {
        val other = ICloudStore.get(RuntimeEnvironment.getApplication(),
            UUID.fromString("33333333-3333-4333-8333-333333333333"))
        other.clear()
        try {
            store.queueCreate(calendar, "generated-uid",
                "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:generated-uid\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
            assertEquals(1, store.operations(calendar.url.toString()).size)
            assertEquals(emptyList<ICloudOperation>(), other.operations(calendar.url.toString()))
            assertEquals(emptyList<ICloudEventRecord>(), other.events(calendar.url.toString()))
        } finally {
            other.clear()
        }
    }

    @Test
    fun cannotSwitchCalendarsWhileChangesArePending() {
        store.selectCalendar(calendar)
        store.queueCreate(calendar, "generated-uid",
            "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:generated-uid\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
        val other = calendar.copy(url = "https://caldav.icloud.com/home/other/".toHttpUrl())
        assertThrows(IllegalStateException::class.java) { store.selectCalendar(other) }
        assertEquals(calendar, store.selectedCalendar())
        assertEquals(1, store.pendingCount())
    }
}
