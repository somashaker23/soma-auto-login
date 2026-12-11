package dev.autologin.portal;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Runs every ~15 minutes: checks the portal session and signs in again if it was dropped. */
public class KeepAliveJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            try {
                AutoLogin.keepAlive(getApplicationContext());
            } catch (Exception e) {
                android.util.Log.w(AutoLogin.TAG, "keep-alive failed", e);
            } finally {
                jobFinished(params, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
