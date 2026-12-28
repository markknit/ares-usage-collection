package org.areseducation.sync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        CollectionReminderScheduler.scheduleAll(context);
        CollectionScheduleWorker.schedulePeriodic(context);
        CollectionScheduleWorker.refreshSoon(context);
        CentralUploadScheduler.enqueuePending(context);
    }
}
