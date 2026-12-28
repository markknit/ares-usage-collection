package org.areseducation.sync;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class CollectionSchedule {
    public static final ZoneId SCHOOL_ZONE = ZoneId.of("Africa/Nairobi");
    public static final String ACCEPTANCE_COLLECTION_ID = "2026-Q3-MID";
    private static final String PREFS = "collection_state";
    private static final String COMPLETE_PREFIX = "completed_";
    private static final String SERVER_SCHEDULE = "server_schedule";

    public static final class Collection {
        public final String id;
        public final String label;
        public final LocalDate dueDate;

        Collection(String id, String label, String dueDate) {
            this(id, label, LocalDate.parse(dueDate));
        }

        Collection(String id, String label, LocalDate dueDate) {
            this.id = id;
            this.label = label;
            this.dueDate = dueDate;
        }
    }

    static final CollectionSchedule BUILT_IN = new CollectionSchedule(SCHOOL_ZONE, Arrays.asList(
            new Collection("2026-Q1-MID", "Term 1 mid-term", "2026-02-16"),
            new Collection("2026-Q1-END", "Term 1 end-term", "2026-03-25"),
            new Collection("2026-Q2-MID", "Term 2 mid-term", "2026-06-15"),
            new Collection("2026-Q2-END", "Term 2 end-term", "2026-07-24"),
            new Collection(ACCEPTANCE_COLLECTION_ID, "Term 3 mid-term", "2026-10-15"),
            new Collection("2026-Q3-END", "Term 3 end-term", "2026-11-25"),
            new Collection("2027-Q1-MID", "Term 1 mid-term", "2027-02-10"),
            new Collection("2027-Q1-END", "Term 1 end-term", "2027-03-25"),
            new Collection("2027-Q2-MID", "Term 2 mid-term", "2027-05-31"),
            new Collection("2027-Q2-END", "Term 2 end-term", "2027-07-23"),
            new Collection("2027-Q3-MID", "Term 3 mid-term", "2027-09-30"),
            new Collection("2027-Q3-END", "Term 3 end-term", "2027-10-29")
    ));

    final ZoneId zone;
    final List<Collection> collections;

    CollectionSchedule(ZoneId zone, List<Collection> collections) {
        this.zone = zone;
        this.collections = Collections.unmodifiableList(new ArrayList<>(collections));
    }

    static CollectionSchedule load(Context context) {
        if (BuildConfig.ACCEPTANCE_TEST_MODE) {
            List<Collection> test = new ArrayList<>();
            for (Collection collection : BUILT_IN.collections) {
                if (isAcceptanceTarget(collection)) {
                    test.add(new Collection(collection.id, collection.label, LocalDate.now(SCHOOL_ZONE)));
                    break;
                }
                test.add(collection);
            }
            return new CollectionSchedule(SCHOOL_ZONE, test);
        }
        return loadCached(prefs(context).getString(SERVER_SCHEDULE, null));
    }

    static CollectionSchedule loadCached(String cached) {
        if (cached != null) {
            try {
                CollectionSchedule schedule = CollectionScheduleJson.parse(cached);
                if (schedule.canReplace(BUILT_IN, Collections.emptySet())) {
                    return schedule;
                }
            } catch (IOException ignored) {
                // A missing or unreadable cache uses the bundled calendar.
            }
        }
        return BUILT_IN;
    }

    static void acceptServerSchedule(Context context, String json) throws IOException {
        if (BuildConfig.ACCEPTANCE_TEST_MODE || !EnrollmentStore.isEnrolled(context)) {
            return;
        }
        SharedPreferences prefs = prefs(context);
        if (json.equals(prefs.getString(SERVER_SCHEDULE, null))) {
            return;
        }
        CollectionSchedule candidate = CollectionScheduleJson.parse(json);
        CollectionSchedule current = load(context);
        if (!candidate.canReplace(current, completedIds(prefs))) {
            return;
        }
        prefs.edit().putString(SERVER_SCHEDULE, json).apply();
        CollectionReminderScheduler.reschedule(context, current);
    }

    boolean canReplace(CollectionSchedule current, Set<String> completed) {
        if (lastYear() < current.lastYear()) {
            return false;
        }
        for (Collection collection : BUILT_IN.collections) {
            if (collection.dueDate.getYear() == 2026 && find(collection.id) == null) {
                return false;
            }
        }
        for (String id : completed) {
            Collection original = current.find(id);
            Collection replacement = find(id);
            if (replacement == null || (original != null && !original.dueDate.equals(replacement.dueDate))) {
                return false;
            }
        }
        return true;
    }

    private int lastYear() {
        return collections.get(collections.size() - 1).dueDate.getYear();
    }

    Collection find(String id) {
        for (Collection collection : collections) {
            if (collection.id.equals(id)) {
                return collection;
            }
        }
        return null;
    }

    LocalDate today() {
        return LocalDate.now(zone);
    }

    static boolean isAcceptanceTarget(Collection collection) {
        return BuildConfig.ACCEPTANCE_TEST_MODE && ACCEPTANCE_COLLECTION_ID.equals(collection.id);
    }

    int cursor(Set<String> completed, LocalDate enrolledOn) {
        // The server skips every entry through last_completed, so the phone must do the same.
        for (int i = collections.size() - 1; i >= 0; i--) {
            Collection collection = collections.get(i);
            if (completed.contains(collection.id)
                    || (enrolledOn != null && collection.dueDate.isBefore(enrolledOn)
                    && !isAcceptanceTarget(collection))) {
                return i;
            }
        }
        return -1;
    }

    int cursor(Context context) {
        Instant enrolledAt = EnrollmentStore.enrolledAt(context);
        LocalDate enrolledOn = enrolledAt == null ? null : enrolledAt.atZone(zone).toLocalDate();
        return cursor(completedIds(prefs(context)), enrolledOn);
    }

    Collection nextAfter(int cursor) {
        int next = cursor + 1;
        return next < collections.size() ? collections.get(next) : null;
    }

    Collection dueAfter(int cursor, LocalDate today) {
        Collection next = nextAfter(cursor);
        return next != null && !next.dueDate.isAfter(today) ? next : null;
    }

    static Collection getPendingDueCollection(Context context) {
        CollectionSchedule schedule = load(context);
        return schedule.dueAfter(schedule.cursor(context), schedule.today());
    }

    static Collection getNextIncompleteCollection(Context context) {
        CollectionSchedule schedule = load(context);
        return schedule.nextAfter(schedule.cursor(context));
    }

    static void markCompleted(Context context, String id) {
        prefs(context).edit().putBoolean(COMPLETE_PREFIX + id, true).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static Set<String> completedIds(SharedPreferences prefs) {
        Set<String> completed = new HashSet<>();
        prefs.getAll().forEach((key, value) -> {
            if (key.startsWith(COMPLETE_PREFIX) && Boolean.TRUE.equals(value)) {
                completed.add(key.substring(COMPLETE_PREFIX.length()));
            }
        });
        return completed;
    }
}
