package org.areseducation.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public final class CollectionScheduleTest {
    private static final CollectionSchedule BUILT_IN = CollectionSchedule.BUILT_IN;
    private static final String FIRST_2028 =
            "{\"id\":\"2028-Q1-MID\",\"label\":\"Term 1 mid-term\",\"due_date\":\"2028-02-09\"}";

    @Test
    public void builtInCalendarKeeps2026AndIncludesApproved2027Dates() {
        assertEquals(ZoneId.of("Africa/Nairobi"), BUILT_IN.zone);
        assertEquals(List.of(
                "2026-Q1-MID 2026-02-16", "2026-Q1-END 2026-03-25",
                "2026-Q2-MID 2026-06-15", "2026-Q2-END 2026-07-24",
                "2026-Q3-MID 2026-10-15", "2026-Q3-END 2026-11-25",
                "2027-Q1-MID 2027-02-10", "2027-Q1-END 2027-03-25",
                "2027-Q2-MID 2027-05-31", "2027-Q2-END 2027-07-23",
                "2027-Q3-MID 2027-09-30", "2027-Q3-END 2027-10-29"
        ), BUILT_IN.collections.stream()
                .map(collection -> collection.id + " " + collection.dueDate)
                .collect(Collectors.toList()));
    }

    @Test
    public void legacyCompletionContinuesWithFirst2027Collection() {
        int cursor = BUILT_IN.cursor(Set.of("2026-Q3-END"), null);
        assertEquals("2026-Q3-END", BUILT_IN.collections.get(cursor).id);
        assertEquals("2027-Q1-MID", BUILT_IN.nextAfter(cursor).id);
        assertNull(BUILT_IN.dueAfter(cursor, LocalDate.parse("2027-02-09")));
        assertEquals("2027-Q1-MID", BUILT_IN.dueAfter(cursor, LocalDate.parse("2027-02-10")).id);
    }

    @Test
    public void enrollmentSkipsOnlyEarlierDatesIncludingNewlyLearnedDates() throws IOException {
        CollectionSchedule schedule = CollectionScheduleJson.parse(json(rows(12) + "," + FIRST_2028));
        LocalDate enrolledOn = LocalDate.parse("2028-02-09");
        int cursor = schedule.cursor(Set.of(), enrolledOn);
        assertEquals("2027-Q3-END", schedule.collections.get(cursor).id);
        assertEquals("2028-Q1-MID", schedule.dueAfter(cursor, enrolledOn).id);
        assertNull(schedule.nextAfter(schedule.cursor(Set.of(), enrolledOn.plusDays(1))));
    }

    @Test
    public void validLaterScheduleCanReviseAnUpcomingDateAndUseAKnownZone() throws IOException {
        String json = json(rows(12).replace("2027-10-29", "2027-10-28") + "," + FIRST_2028)
                .replace("Africa/Nairobi", "UTC");
        CollectionSchedule updated = CollectionSchedule.loadCached(json);
        assertTrue(updated.canReplace(BUILT_IN, Set.of("2026-Q3-END")));
        assertEquals(ZoneId.of("UTC"), updated.zone);
        assertEquals(LocalDate.parse("2027-10-28"), updated.find("2027-Q3-END").dueDate);
        assertEquals("2028-Q1-MID", updated.nextAfter(updated.cursor(Set.of("2027-Q3-END"), null)).id);
    }

    @Test
    public void oldOrCorruptSchedulesLeaveTheBuiltInCalendarInPlace() throws IOException {
        CollectionSchedule old = CollectionScheduleJson.parse(json(rows(6)));
        assertFalse(old.canReplace(BUILT_IN, Set.of()));
        assertSame(BUILT_IN, CollectionSchedule.loadCached(json(rows(6))));
        assertSame(BUILT_IN, CollectionSchedule.loadCached("{"));
        assertSame(BUILT_IN, CollectionSchedule.loadCached(null));
    }

    @Test
    public void scheduleCannotDropOrMoveCompletedCollectionsOrRollBackAYear() throws IOException {
        CollectionSchedule current = CollectionScheduleJson.parse(json(rows(12) + "," + FIRST_2028));
        CollectionSchedule moved = CollectionScheduleJson.parse(
                json(rows(12) + "," + FIRST_2028.replace("2028-02-09", "2028-02-10")));
        assertFalse(moved.canReplace(current, Set.of("2028-Q1-MID")));

        String second2028 = FIRST_2028.replace("Q1-MID", "Q1-END").replace("2028-02-09", "2028-03-23");
        CollectionSchedule removed = CollectionScheduleJson.parse(json(rows(12) + "," + second2028));
        assertFalse(removed.canReplace(current, Set.of("2028-Q1-MID")));
        assertTrue(removed.canReplace(current, Set.of()));
        assertFalse(BUILT_IN.canReplace(current, Set.of()));
    }

    @Test
    public void rejectsInvalidJsonTypesZonesAndCalendarRows() {
        String valid = json(rows(12));
        for (String invalid : List.of(
                valid + "{}",
                valid.replace("\"school_year\":\"2026\"", "\"school_year\":2026"),
                valid.replace("\"school_year\":\"2026\"", "\"school_year\":\"2027\""),
                valid.replace("\"timezone\":", "\"timezone\":\"UTC\",\"timezone\":"),
                valid.replace("\"timezone\":", "\"unknown\":"),
                valid.replace("Africa/Nairobi", "Africa/Unknown"),
                valid.replace("2027-Q1-MID", "2027-Q4-MID"),
                valid.replace("2027-Q1-MID", "2027-Q1-END"),
                valid.replace("2027-02-10", "2026-02-10"),
                valid.replace("2027-02-10", "2027-02-29"),
                valid.replace("2027-02-10", "2027-03-25"),
                valid.replace("2027-02-10", "2027-03-26"),
                valid.replace("Term 1 mid-term", " "),
                json(""))) {
            assertThrows(invalid, IOException.class, () -> CollectionScheduleJson.parse(invalid));
        }
    }

    @Test
    public void rejectsOversizedOrNonUtf8Payloads() throws IOException {
        byte[] maximum = new byte[CollectionScheduleJson.MAX_BYTES];
        assertEquals(maximum.length, CollectionScheduleJson.read(new ByteArrayInputStream(maximum)).length());
        byte[] tooLarge = new byte[maximum.length + 1];
        assertThrows(IOException.class, () -> CollectionScheduleJson.read(new ByteArrayInputStream(tooLarge)));
        assertThrows(IOException.class, () -> CollectionScheduleJson.parse(new String(tooLarge, StandardCharsets.UTF_8)));
        byte[] invalidUtf8 = {(byte) 0xC3, (byte) 0x28};
        assertThrows(IOException.class, () -> CollectionScheduleJson.read(new ByteArrayInputStream(invalidUtf8)));
    }

    private static String rows(int count) {
        return BUILT_IN.collections.subList(0, count).stream().map(collection ->
                "{\"id\":\"" + collection.id + "\",\"label\":\"" + collection.label
                        + "\",\"due_date\":\"" + collection.dueDate + "\"}"
        ).collect(Collectors.joining(","));
    }

    private static String json(String rows) {
        return "{\"school_year\":\"2026\",\"timezone\":\"Africa/Nairobi\",\"collections\":[" + rows + "]}";
    }
}
