package dev.autologin.portal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;

/** Woken by Android on Wi-Fi changes (and on boot / app update, to re-register). */
public class NetReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            AutoLogin.register(ctx);
        }
        Network n = intent.getParcelableExtra(ConnectivityManager.EXTRA_NETWORK, Network.class);
        final Context app = ctx.getApplicationContext();
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                AutoLogin.onNetworkEvent(app, n, false);
            } catch (Exception e) {
                android.util.Log.w(AutoLogin.TAG, "network event failed", e);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
