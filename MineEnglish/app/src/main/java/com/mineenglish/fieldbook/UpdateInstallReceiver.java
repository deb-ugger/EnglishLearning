package com.mineenglish.fieldbook;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class UpdateInstallReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            AppUpdates.get(context).packageReplaced();
        } else if (AppUpdates.INSTALL_RESULT.equals(intent.getAction())) {
            AppUpdates.get(context).onInstallerResult(intent);
        }
    }
}
