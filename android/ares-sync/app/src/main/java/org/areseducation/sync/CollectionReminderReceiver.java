package org.areseducation.sync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class CollectionReminderReceiver extends BroadcastReceiver {
    public static final String EXTRA_COLLECTION_ID = "collection_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        CollectionReminderScheduler.scheduleAll(context);
    }
}
