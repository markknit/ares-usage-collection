package org.areseducation.sync;

import android.content.Context;
import android.net.Network;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.IOException;

public final class CollectionAttemptWorker extends Worker {
    public CollectionAttemptWorker(
            @NonNull Context appContext,
            @NonNull WorkerParameters workerParams) {
        super(appContext, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        String collectionId = getInputData().getString(CollectionReminderReceiver.EXTRA_COLLECTION_ID);
        CollectionSchedule.Collection due = CollectionSchedule.getPendingDueCollection(context);
        if (!EnrollmentStore.isEnrolled(context) || due == null || !due.id.equals(collectionId)) {
            return Result.success();
        }

        AresWifiConnector connector = new AresWifiConnector(context);
        try {
            boolean reachedServer = false;
            for (Network wifi : connector.getWifiNetworks()) {
                if (tryDownload(context, wifi, due.id)) {
                    reachedServer = true;
                    break;
                }
            }
            if (!reachedServer && AresWifiProvisioner.isComplete(context)) {
                Network aresNetwork = connector.requestPreferredAresNetworkBlocking(30_000L);
                reachedServer = tryDownload(context, aresNetwork, due.id);
            }
            if (reachedServer) {
                // A reachable server may still have an older schedule. Keep the cursor and retry.
                CollectionNotification.cancel(context, due.id);
            } else {
                CollectionNotification.show(context, due);
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException error) {
            CollectionNotification.show(context, due);
        } finally {
            connector.close();
        }

        CollectionSchedule.Collection remaining = CollectionSchedule.getPendingDueCollection(context);
        return remaining != null && remaining.id.equals(collectionId) ? Result.retry() : Result.success();
    }

    private boolean tryDownload(Context context, Network network, String collectionId) {
        if (network == null) {
            return false;
        }
        try {
            AresServerClient.downloadBlocking(context, network, collectionId);
            return true;
        } catch (IOException error) {
            return false;
        }
    }
}
