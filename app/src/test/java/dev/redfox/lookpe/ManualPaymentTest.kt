package dev.redfox.lookpe

import android.app.AlarmManager
import android.app.Application
import dev.redfox.lookpe.data.Payment
import dev.redfox.lookpe.data.Repository
import dev.redfox.lookpe.data.isManual
import dev.redfox.lookpe.service.ListenerWatchdog
import dev.redfox.lookpe.ui.parseClock
import dev.redfox.lookpe.ui.similarPayment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalTime

/** Payments typed in by hand, and the ten-minute watchdog alarm. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManualPaymentTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val repo = Repository.get(app)

    @Test
    fun parseClock_readsCommonWays() {
        assertEquals(LocalTime.of(20, 7), parseClock("8:07 PM"))
        assertEquals(LocalTime.of(20, 7), parseClock("8:07pm"))
        assertEquals(LocalTime.of(20, 0), parseClock("8 pm"))
        assertEquals(LocalTime.of(20, 7), parseClock("8.07 p.m."))
        assertEquals(LocalTime.of(20, 7), parseClock("20:07"))
        assertEquals(LocalTime.of(0, 5), parseClock("12:05 AM"))
        assertEquals(LocalTime.of(12, 5), parseClock("12:05 PM"))
        assertEquals(LocalTime.of(9, 30), parseClock(" 9:30 am "))
    }

    @Test
    fun parseClock_refusesGuessesAndNonsense() {
        assertNull(parseClock("8:07")) // AM or PM? don't guess
        assertNull(parseClock("13:00 PM"))
        assertNull(parseClock("0 pm"))
        assertNull(parseClock("8:75 PM"))
        assertNull(parseClock("soon"))
        assertNull(parseClock(""))
    }

    @Test
    fun similarPayment_flagsSameAmountNearbyOnly() {
        val at = 1_000_000_000L
        fun p(paise: Long, t: Long) = Payment(0, "k$paise$t", paise, null, null, t, "")
        val existing = listOf(p(30000, at + 5 * 60_000), p(37000, at), p(30000, at + 40 * 60_000))
        assertEquals(at + 5 * 60_000, similarPayment(existing, 30000, at)?.receivedAt)
        assertNull(similarPayment(existing, 30000, at + 20 * 60_000)) // both too far
        assertNull(similarPayment(existing, 55000, at))
    }

    @Test
    fun addManual_countsInTotals_andSurvivesRepair() = runBlocking {
        val at = System.currentTimeMillis()
        assertTrue(repo.addManual(37000, "Tuli Barui", at))
        assertTrue(repo.addManual(37000, "Tuli Barui", at)) // two real ₹370 payments are allowed
        val added = repo.allPayments().filter { it.isManual }
        assertEquals(2, added.size)
        assertEquals(2, added.map { it.dedupeKey }.toSet().size)
        assertNull(added.first().txnId)
        assertFalse(added.first().edited)
        assertEquals(0, repo.repairAmounts()) // the parser must leave it alone
        assertEquals(74000L, repo.activePayments().filter { it.isManual }.sumOf { it.amountPaise })
    }

    @Test
    fun watchdog_armsAnAlarmTenMinutesOut() {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        val before = System.currentTimeMillis()
        ListenerWatchdog.schedule(app)
        val next = alarms.peekNextScheduledAlarm()
        assertNotNull(next)
        val delay = next!!.triggerAtMs - before
        assertTrue("delay was $delay", delay in (ListenerWatchdog.INTERVAL_MS - 5_000)..(ListenerWatchdog.INTERVAL_MS + 5_000))
    }
}
