package de.hsan.kameratest;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Startet den Rückwärtsgang-Wächter nach dem Einschalten des Radios. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context.getSharedPreferences("rueckcam", Context.MODE_PRIVATE).getBoolean("autoOpen", true)) {
            ReverseWatchService.start(context);
        }
    }
}
