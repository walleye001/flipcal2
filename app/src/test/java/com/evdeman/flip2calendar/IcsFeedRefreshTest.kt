package com.evdeman.flip2calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class IcsFeedRefreshTest {
    @Test
    fun identifiesNewSeriesWithoutTreatingEditedOrRecurringInstancesAsNew() {
        val old = "BEGIN:VCALENDAR\nBEGIN:VEVENT\nUID:a\nSUMMARY:Old\nDTSTART:20300101T100000\nRRULE:FREQ=WEEKLY\nEND:VEVENT\nEND:VCALENDAR"
        val newer = old.replace("SUMMARY:Old", "SUMMARY:Edited").replace("END:VCALENDAR",
            "BEGIN:VEVENT\nUID:b\nSUMMARY:New\\, event\nDTSTART:20300102T120000\nEND:VEVENT\nEND:VCALENDAR")
        val before = IcsParser.feedChanges(old).map { it.uid }.toSet()
        val added = IcsParser.feedChanges(newer).filter { it.uid !in before }
        assertEquals(1, added.size)
        assertEquals("New, event", added.single().title)
        assertTrue(added.single().whenText.contains("12:00"))
    }
    @Test
    fun refreshesEnabledFeedsAndContinuesAfterFailure() {
        val feeds = listOf(
            IcsFeed("1", "First", "https://example.com/1"),
            IcsFeed("2", "Disabled", "https://example.com/2", enabled = false),
            IcsFeed("3", "Last", "https://example.com/3")
        )
        val attempted = mutableListOf<String>()
        val failed = mutableListOf<String>()
        refreshEnabledFeeds(feeds, {
            attempted.add(it.id)
            if (it.id == "1") throw IOException("offline")
        }, { feed, _ -> failed.add(feed.id) })

        assertEquals(listOf("1", "3"), attempted)
        assertEquals(listOf("1"), failed)
    }

    @Test(expected = InterruptedException::class)
    fun interruptionStopsRefresh() {
        refreshEnabledFeeds(
            listOf(IcsFeed("1", "First", "https://example.com/1")),
            { throw InterruptedException() },
            { _, _ -> throw AssertionError("Interruption must not be swallowed") }
        )
    }

    @Test
    fun providerFailuresDoNotPreventLaterProviders() {
        val calls = mutableListOf<String>()
        refreshProvider({ calls.add("feeds"); throw IOException("offline") }, { calls.add("failed") })
        refreshProvider({ calls.add("google") }, { throw AssertionError() })
        refreshProvider({ calls.add("icloud"); throw IOException("sensitive") }, { calls.add("icloud failed") })
        assertEquals(listOf("feeds", "failed", "google", "icloud", "icloud failed"), calls)
    }

    @Test(expected = InterruptedException::class)
    fun providerInterruptionIsPropagated() {
        refreshProvider({ throw InterruptedException() }, { throw AssertionError() })
    }
}
