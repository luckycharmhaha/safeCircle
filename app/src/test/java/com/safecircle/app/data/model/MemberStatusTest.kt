package com.safecircle.app.data.model

import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date

class MemberStatusTest {
    private val now = 1_700_000_000_000L
    private fun at(ms: Long) = Timestamp(Date(ms))
    private val minute = 60_000L

    private val live = MemberLocation(
        uid = "a", name = "Asha", lat = 28.6, lng = 77.2, sharing = true,
        sharingUntil = at(now + 30 * minute), updatedAt = at(now - 20_000),
    )

    @Test fun `recent update while sharing is live`() =
        assertEquals(MemberStatus.LIVE, live.status(now))

    @Test fun `no update for over 3 minutes is stale`() =
        assertEquals(MemberStatus.STALE, live.copy(updatedAt = at(now - 4 * minute)).status(now))

    @Test fun `own write still on its way counts as live`() =
        assertEquals(MemberStatus.LIVE, live.copy(updatedAt = null).status(now))

    @Test fun `stopped sharing is shown as stopped`() =
        assertEquals(MemberStatus.STOPPED, live.copy(sharing = false, stoppedAt = at(now - minute)).status(now))

    @Test fun `timer ran out but the phone never said so`() =
        assertEquals(MemberStatus.STOPPED, live.copy(sharingUntil = at(now - minute)).status(now))

    @Test fun `until I stop has no end time`() =
        assertEquals(MemberStatus.LIVE, live.copy(sharingUntil = null).status(now))

    @Test fun `SOS position is always shown`() {
        assertEquals(MemberStatus.SOS, live.copy(sos = true).status(now))
        assertEquals(MemberStatus.SOS, live.copy(sos = true, sharing = false, updatedAt = at(now - 60 * minute)).status(now))
    }

    @Test fun `ended time falls back to the planned end`() {
        val m = live.copy(sharing = false, stoppedAt = null, sharingUntil = at(now - minute))
        assertEquals(now - minute, m.endedAt?.toDate()?.time)
    }
}
