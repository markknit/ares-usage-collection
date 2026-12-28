package org.areseducation.sync;

import android.content.Context;
import android.net.Network;

import androidx.annotation.NonNull;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import androidx.work.WorkManager;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

public final class CollectionScheduleWorker extends Worker {
    public CollectionScheduleWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    static void schedulePeriodic(Context context) {
        if (EnrollmentStore.isEnrolled(context)) {
            // School Wi-Fi can be a local-only network, so use the explicit Wi-Fi Network.
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    "ares-schedule-periodic", ExistingPeriodicWorkPolicy.KEEP,
                    new PeriodicWorkRequest.Builder(CollectionScheduleWorker.class, 15, TimeUnit.MINUTES)
                            .build());
        }
    }

    static void refreshSoon(Context context) {
        if (EnrollmentStore.isEnrolled(context)) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                    "ares-schedule-refresh", ExistingWorkPolicy.KEEP,
                    new OneTimeWorkRequest.Builder(CollectionScheduleWorker.class).build());
        }
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        if (EnrollmentStore.isEnrolled(context)) {
            CollectionReminderScheduler.scheduleAll(context);
            for (Network wifi : new AresWifiConnector(context).getWifiNetworks()) {
                try {
                    AresServerClient.refreshScheduleBlocking(context, wifi);
                    return Result.success();
                } catch (IOException ignored) {
                    // The school server may be unavailable on this Wi-Fi.
                }
            }
        }
        return Result.success();
    }
}
