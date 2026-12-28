package cn.jkp.qingji.reminder

import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import cn.jkp.qingji.data.task.TaskEntity
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ReminderDeliveryTest {
    private val task = TaskEntity(id = 7, title = "取拍子", createTime = 0, updateTime = 0)
    private val alert = Alert(task, "截止", 900_000L, intervalMinutes = 30, maxRepeats = 2)

    @Test fun automaticallyRepeatsOnlyAfterDeliveryAndNeverBackfillsSeveralMissedIntervals() {
        val first = DeliveryState(alert.time).afterPosting(alert, alert.time)
        assertEquals(DeliveryState(2_700_000L, 0, true), first)
        val delayed = first.afterPosting(alert, 12_000_000L)
        assertEquals(DeliveryState(13_800_000L, 1, true), delayed)
        assertEquals(DeliveryState(-1L, 2), delayed.afterPosting(alert, delayed.fire))
        assertEquals(DeliveryState(-1L), DeliveryState(alert.time).afterPosting(alert.copy(intervalMinutes = 0), alert.time))
    }

    @Test fun queuedRepeatCanBeStoppedOrDisabledWithoutMarkingTaskDone() {
        val current = DeliveryState(123L, 1, true)
        assertFalse(current.allowed(alert.copy(intervalMinutes = 0)))
        assertFalse(current.allowed(alert.copy(maxRepeats = 1)))
        assertTrue(current.allowed(alert))
        assertEquals(DeliveryState(-1L, 1), current.stop())
        assertNull(task.completedTime)
    }

    @Test fun manualSnoozeDoesNotCountTowardsLimitOrRestartTheEntireChain() {
        val snoozed = DeliveryState(123L, 1, true).snooze(1_000L)
        assertEquals(DeliveryState(1_000L, 1), snoozed)
        val last = snoozed.afterPosting(alert, 1_000L)
        assertEquals(DeliveryState(1_801_000L, 1, true), last)
        assertEquals(DeliveryState(-1L, 2), last.afterPosting(alert, last.fire))
        assertEquals(900_000L, alert.time)
    }

    @Test fun scheduledSnoozedAndRepeatedRemindersMergeAtMinutePrecisionUsingStrongestDelivery() {
        val final = PendingDelivery(alert.copy(strength = "normal"), DeliveryState(alert.time))
        val first = PendingDelivery(alert.copy(time = 0, intervalMinutes = 0), DeliveryState(912_345L))
        val group = groupDeliveries(listOf(first, final)).single()
        assertEquals(final.alert.key, group.primary.alert.key)
        assertEquals("strong", group.primary.alert.strength)
        assertEquals(900_000L, group.fire)
        assertEquals(listOf(first), group.others)
        assertEquals(2, groupDeliveries(listOf(first, final.copy(alert = final.alert.copy(occurrence = "2027-01-02")))).size)
        assertEquals(2, groupDeliveries(listOf(first, final.copy(alert = final.alert.copy(task = task.copy(id = 8))))).size)
        assertEquals(2, groupDeliveries(listOf(first, final.copy(state = DeliveryState(960_000L)))).size)
    }

    @Test fun persistedStateIncludesCrossDaySnoozeAndRemainingBudgetAndClearsWhenRemoved() {
        val store = mutablePreferencesOf()
        val progress = DeliveryProgress(store)
        progress[alert] = DeliveryState(86_400_000L, 1, true)
        progress.persist(store, setOf(alert.key), false)
        val restored = DeliveryProgress(store)
        assertEquals(setOf(alert.key), restored.activeRetained)
        assertEquals(DeliveryState(86_400_000L, 1, true), restored[alert])
        restored[alert] = restored[alert].snooze(90_000_000L)
        restored.persist(store, restored.old, false)
        val manual = DeliveryProgress(store)
        assertEquals(DeliveryState(90_000_000L, 1), manual[alert])
        manual.persist(store, emptySet(), false)
        assertTrue(DeliveryProgress(store).activeRetained.isEmpty())
        assertEquals(DeliveryState(alert.time), DeliveryProgress(store)[alert])
        assertEquals(setOf("scheduled", "alarm_error"), store.asMap().keys.map { it.name }.toSet())
    }

    @Test fun editingIntervalReschedulesPendingAutomaticNotManualReminder() {
        val store = mutablePreferencesOf()
        val progress = DeliveryProgress(store)
        progress[alert] = DeliveryState(3_000_000L, 0, true)
        progress.persist(store, setOf(alert.key), false)
        val changed = alert.copy(intervalMinutes = 10)
        val restored = DeliveryProgress(store)
        assertEquals(DeliveryState(1_800_000L, 0, true), restored[changed])
        restored[changed] = restored[changed].snooze(5_000_000L)
        restored.persist(store, restored.old, false)
        assertEquals(5_000_000L, DeliveryProgress(store)[alert].fire)
    }

    @Test fun existingSnoozeTimestampSurvivesUpgrade() {
        val prefs = mutablePreferencesOf(scheduledAlerts to setOf(alert.key), longPreferencesKey(alert.key) to 2_500_000L)
        assertEquals(DeliveryState(2_500_000L), DeliveryProgress(prefs)[alert])
    }

    @Test fun snoozeChoicesAreFutureLocalTimesEvenAcrossDaylightSavingBoundary() {
        val zone = ZoneId.of("America/New_York")
        val day = LocalDate.of(2026, 3, 7)
        fun at(hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val early = snoozeChoices(at(8), zone)
        assertEquals(listOf(at(8) + 300_000, at(8) + 1_800_000, at(9), at(20)), early.dropLast(1).map { it.at })
        val late = snoozeChoices(at(21), zone)
        assertTrue(late.all { it.at > at(21) })
        assertEquals(4, late.size)
        assertEquals(day.plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli(), late.last().at)
    }
}
