package ru.czalarm;

import org.junit.Test;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.Assert.*;

public class AlarmTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Irkutsk");
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 14);

    @Test public void mediumVolumeRoundsUpAndRespectsDeviceMinimum() {
        assertEquals(4, SoundSettingsActivity.mediumLevel(0, 7));
        assertEquals(5, SoundSettingsActivity.mediumLevel(0, 10));
        assertEquals(6, SoundSettingsActivity.mediumLevel(6, 10));
    }

    @Test public void repeatDuringLongRingCanStillBeDismissed() {
        Alarm alarm = alarm(0);
        long first = at(0, 23, 55);
        alarm.startRinging(first, first, ZONE);
        long repeat = alarm.next(first, ZONE, null);
        assertEquals(at(1, 0, 5), repeat);
        alarm.startRinging(repeat, repeat, ZONE);
        alarm.dismiss();
        assertEquals(0, alarm.next(repeat, ZONE, null));
    }

    private static long at(int days, int hour, int minute) {
        return MONDAY.plusDays(days).atTime(hour, minute).atZone(ZONE).toInstant().toEpochMilli();
    }

    private static Alarm alarm(int days) {
        return new Alarm("a", "Test", 23, 55, days, 10, true);
    }

    @Test public void dismissAfterMidnightKeepsNextEvening() {
        Alarm a = alarm(127);
        long first = at(0, 23, 55);
        a.startRinging(first, first, ZONE);
        long repeat = a.next(first, ZONE, null);
        assertEquals(at(1, 0, 5), repeat);
        a.startRinging(repeat, repeat, ZONE);
        a.dismiss();
        assertEquals(at(1, 23, 55), a.next(repeat, ZONE, null));
    }

    @Test public void customSnoozeDoesNotChangeInterval() {
        Alarm a = alarm(0);
        long first = at(0, 23, 55);
        a.startRinging(first, first, ZONE);
        a.postpone(first, 30);
        assertEquals(at(1, 0, 25), a.next(first, ZONE, null));
        a.startRinging(a.snoozeAt, a.snoozeAt, ZONE);
        assertEquals(at(1, 0, 35), a.snoozeAt);
        a.dismiss();
        assertFalse(a.enabled);
    }

    @Test public void vacationRespectsWeekdaysAndSkippedDates() {
        Alarm a = alarm(Alarm.WEEKDAYS);
        a.skippedDates.add(MONDAY.plusDays(28));
        assertEquals(at(29, 23, 55), a.next(at(0, 8, 0), ZONE, MONDAY.plusDays(26)));
        assertEquals(at(0, 23, 55), a.next(at(0, 8, 0), ZONE, null));
    }

    @Test public void vacationIncludesFirstDayBack() {
        Alarm a = alarm(0);
        assertEquals(at(90, 23, 55), a.next(at(0, 8, 0), ZONE, MONDAY.plusDays(90)));
    }

    @Test public void cannotUndoAfterScheduleEdit() {
        Alarm before = alarm(127);
        Alarm current = alarm(127);
        long now = at(0, 8, 0);
        before.armedAt = current.armedAt = before.next(now, ZONE, null);
        assertTrue(current.skipUpcoming(before.armedAt, now, ZONE));
        current.hour = 22;
        assertFalse(current.undoSkip(before, now, ZONE));
    }

    @Test public void undoOneShotAndWeeklySkipsIncludingSnoozes() {
        for (int days : new int[]{0, 1}) {
            for (boolean repeat : new boolean[]{true, false}) {
                Alarm before = alarm(days);
                Alarm current = alarm(days);
                long now = at(0, 23, 54);
                for (Alarm a : new Alarm[]{before, current}) {
                    if (repeat) a.startRinging(at(0, 23, 55), at(0, 23, 55), ZONE);
                    a.armedAt = a.next(repeat ? at(0, 23, 55) : now, ZONE, null);
                }
                if (repeat) now = at(1, 0, 0);
                assertTrue(current.skipUpcoming(before.armedAt, now, ZONE));
                assertFalse(current.undoSkip(before, before.armedAt, ZONE));
                assertTrue(current.undoSkip(before, now, ZONE));
                assertEquals(before.armedAt, current.next(now, ZONE, null));
            }
        }
    }
}
