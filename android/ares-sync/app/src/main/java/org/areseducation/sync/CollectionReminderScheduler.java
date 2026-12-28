package org.areseducation.sync;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import java.time.Instant;
import java.time.LocalTime;

public final class CollectionReminderScheduler {
    private static final LocalTime REMINDER_TIME = LocalTime.of(8, 0);

    private CollectionReminderScheduler() {
    }

    public static synchronized void reschedule(Context context, CollectionSchedule previous) {
        CollectionSchedule current = CollectionSchedule.load(context);
        for (CollectionSchedule.Collection old : previous.collections) {
            CollectionSchedule.Collection updated = current.find(old.id);
            if (updated == null || (updated.dueDate.isAfter(current.today())
                    && (!old.dueDate.equals(updated.dueDate) || !previous.zone.equals(current.zone)))) {
                cancel(context, old.id);
                CollectionNotification.cancel(context, old.id);
                CollectionAttemptScheduler.cancel(context, old.id);
            }
        }
        scheduleAll(context);
    }

    public static synchronized void scheduleAll(Context context) {
        AlarmManager alarmManager = context.getSystemService(AlarmManager.class);
        CollectionSchedule schedule = CollectionSchedule.load(context);
        boolean enrolled = EnrollmentStore.isEnrolled(context);
        int cursor = schedule.cursor(context);
        long now = System.currentTimeMillis();

        for (int i = 0; i < schedule.collections.size(); i++) {
            CollectionSchedule.Collection collection = schedule.collections.get(i);
            if (!enrolled || i <= cursor) {
                cancel(context, collection.id);
                CollectionNotification.cancel(context, collection.id);
                continue;
            }

            long triggerAt = collection.dueDate.atTime(REMINDER_TIME).atZone(schedule.zone)
                    .toInstant().toEpochMilli();
            if (triggerAt > now && alarmManager != null) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt,
                        reminderPendingIntent(context, collection.id, PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                cancel(context, collection.id);
            }
        }

        CollectionSchedule.Collection due = schedule.nextAfter(cursor);
        if (enrolled && due != null && (CollectionSchedule.isAcceptanceTarget(due)
                || !due.dueDate.atTime(REMINDER_TIME).atZone(schedule.zone)
                .toInstant().isAfter(Instant.ofEpochMilli(now)))) {
            CollectionAttemptScheduler.enqueue(context, due.id);
        }
    }

    private static void cancel(Context context, String collectionId) {
        AlarmManager alarmManager = context.getSystemService(AlarmManager.class);
        if (alarmManager != null) {
            PendingIntent pending = reminderPendingIntent(context, collectionId, PendingIntent.FLAG_NO_CREATE);
            if (pending != null) {
                alarmManager.cancel(pending);
                pending.cancel();
            }
        }
    }

    private static PendingIntent reminderPendingIntent(Context context, String collectionId, int flags) {
        Intent intent = new Intent(context, CollectionReminderReceiver.class);
        intent.putExtra(CollectionReminderReceiver.EXTRA_COLLECTION_ID, collectionId);
        return PendingIntent.getBroadcast(
                context,
                collectionId.hashCode(),
                intent,
                flags | PendingIntent.FLAG_IMMUTABLE);
    }
}
