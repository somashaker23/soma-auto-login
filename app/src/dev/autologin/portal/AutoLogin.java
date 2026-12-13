package dev.autologin.portal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.util.Log;

/** The core logic: detect the office Wi-Fi, sign in, keep the session alive, report status. */
final class AutoLogin {
    static final String TAG = "OfficeWifiLogin";
    static final String ACTION_NET = "dev.autologin.portal.NET_EVENT";

    private static final String CHANNEL = "status";
    private static final int NOTIF_ID = 1;
    private static final int JOB_ID = 42;
    private static final long KEEPALIVE_MS = 15 * 60 * 1000L; // JobScheduler minimum period
    private static final long DEBOUNCE_MS = 20 * 1000L;

    private AutoLogin() {}

    // ---------- registration ----------

    /** Ask Android to wake NetReceiver whenever a Wi-Fi network appears or changes. Survives app exit. */
    static void register(Context ctx) {
        registerCallback(ctx);
        scheduleKeepAlive(ctx);
    }

    /**
     * (Re)attach the Wi-Fi network callback. It is lost when the phone reboots without the boot
     * broadcast reaching us (vivo and other OEMs block it unless "Autostart" is allowed) or when
     * the system force-stops the app, so every wake-up of the app calls this again.
     */
    static void registerCallback(Context ctx) {
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        PendingIntent pi = netPendingIntent(ctx);
        try {
            cm.unregisterNetworkCallback(pi);
        } catch (IllegalArgumentException ignored) {
            // was not registered
        }
        NetworkRequest req = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build();
        cm.registerNetworkCallback(req, pi);
        Log.i(TAG, "registered network callback");
    }

    /**
     * Schedule the periodic check. It has no network constraint on purpose: a job that "needs a
     * network" only runs on a validated one, and a Wi-Fi stuck behind the portal never validates.
     */
    private static void scheduleKeepAlive(Context ctx) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        JobInfo pending = js.getPendingJob(JOB_ID);
        // Re-schedule jobs from older versions that still carry a network constraint.
        if (pending == null || pending.getRequiredNetwork() != null) {
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(ctx, KeepAliveJob.class))
                    .setPeriodic(KEEPALIVE_MS)
                    .setPersisted(true)
                    .build());
            Log.i(TAG, "scheduled keep-alive job");
        }
    }

    private static PendingIntent netPendingIntent(Context ctx) {
        Intent i = new Intent(ctx, NetReceiver.class).setAction(ACTION_NET);
        // Must be mutable: the system adds the Network as an extra.
        return PendingIntent.getBroadcast(ctx, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
    }

    // ---------- detection ----------

    /** Finds the connected office Wi-Fi network, or null. */
    static Network findOfficeNetwork(Context ctx) {
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) {
            if (isOffice(ctx, n)) return n;
        }
        return null;
    }

    static boolean isOffice(Context ctx, Network n) {
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = cm.getNetworkCapabilities(n);
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return false;
        Prefs p = new Prefs(ctx);

        String ssid = currentSsid(ctx, caps);
        if (ssid != null) return ssid.equals(p.ssid());

        // SSID hidden (e.g. location turned off): fall back to the office DHCP search domain.
        LinkProperties lp = cm.getLinkProperties(n);
        String domains = lp == null ? null : lp.getDomains();
        if (domains != null && !p.domain().isEmpty()) {
            for (String d : domains.split("[ ,]+")) {
                if (d.equalsIgnoreCase(p.domain())) return true;
            }
        }
        return false;
    }

    /** SSID without quotes, or null if Android hides it from us. */
    @SuppressWarnings("deprecation")
    static String currentSsid(Context ctx, NetworkCapabilities caps) {
        String s = null;
        if (caps != null && caps.getTransportInfo() instanceof WifiInfo) {
            s = ((WifiInfo) caps.getTransportInfo()).getSSID();
        }
        if (s == null || s.equals(WifiManager.UNKNOWN_SSID)) {
            WifiInfo wi = ctx.getSystemService(WifiManager.class).getConnectionInfo();
            s = wi == null ? null : wi.getSSID();
        }
        if (s == null || s.equals(WifiManager.UNKNOWN_SSID) || s.isEmpty()) return null;
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
        return s;
    }

    // ---------- actions (call off the main thread) ----------

    /** Called on Wi-Fi events. Signs in if this is the office network and we are not already signed in. */
    static void onNetworkEvent(Context ctx, Network n, boolean force) {
        Prefs p = new Prefs(ctx);
        if (!p.enabled() && !force) return;
        if (n == null) n = findOfficeNetwork(ctx);
        if (n == null || !isOffice(ctx, n)) return;

        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = cm.getNetworkCapabilities(n);
        boolean validated = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        boolean captive = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL);
        long since = System.currentTimeMillis() - p.lastAttempt();

        if (!force) {
            if (validated && !captive) return;               // already online
            if (since < DEBOUNCE_MS && p.lastOk()) return;   // just signed in, Android is re-checking
        }
        login(ctx, n);
    }

    static PortalClient.Result login(Context ctx, Network n) {
        Prefs p = new Prefs(ctx);
        if (p.username().isEmpty() || !p.hasPassword()) {
            PortalClient.Result r = new PortalClient.Result(false, "NOCREDS", "Open the app and enter your username and password");
            report(ctx, r);
            return r;
        }
        PortalClient.Result r = new PortalClient(n, p.portal()).login(p.username(), p.password());
        Log.i(TAG, "login -> " + r.status + " / " + r.message);
        report(ctx, r);
        if (r.ok) {
            // Nudge Android to re-check now, so the "Sign in to network" screen closes and Wi-Fi becomes default.
            ctx.getSystemService(ConnectivityManager.class).reportNetworkConnectivity(n, true);
        }
        return r;
    }

    /** Periodic check: if the firewall dropped the session, sign in again. */
    static void keepAlive(Context ctx) {
        registerCallback(ctx);
        Prefs p = new Prefs(ctx);
        if (!p.enabled() || p.username().isEmpty()) return;
        Network n = findOfficeNetwork(ctx);
        if (n == null) return;

        // Trust Android's own probe first: if it sees the portal, we are not signed in,
        // whatever /live says (it answers "live_off" in that state).
        NetworkCapabilities caps = ctx.getSystemService(ConnectivityManager.class).getNetworkCapabilities(n);
        if (caps != null && (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))) {
            Log.i(TAG, "keep-alive: network not validated, signing in");
            login(ctx, n);
            return;
        }
        PortalClient.Result live = new PortalClient(n, p.portal()).live(p.username());
        Log.i(TAG, "live -> " + live.status);
        if (!live.ok) login(ctx, n);
    }

    // ---------- status ----------

    private static void report(Context ctx, PortalClient.Result r) {
        Prefs p = new Prefs(ctx);
        boolean changed = p.lastOk() != r.ok || !p.lastStatus().equals(r.message);
        p.recordResult(r.ok, r.message);
        if (changed || !r.ok) notify(ctx, r);
    }

    private static void notify(Context ctx, PortalClient.Result r) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Sign-in status",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(ctx, 0,
                new Intent(ctx, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification notif = new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_signed_in)
                .setContentTitle(r.ok ? "Office Wi-Fi: signed in ✓" : "Office Wi-Fi: sign-in failed")
                .setContentText(r.message)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(r.ok ? 10_000 : 0)
                .build();
        try {
            nm.notify(NOTIF_ID, notif);
        } catch (SecurityException ignored) {
            // notifications not permitted
        }
    }
}
