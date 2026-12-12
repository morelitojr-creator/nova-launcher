package com.novaos.launcher;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;

/**
 * Periodic safety net for the over-apps island. Vivo sometimes kills background services and
 * its Auto-start list may not offer NOVA at all; this job brings the island back within
 * ~15 minutes (the smallest interval JobScheduler allows) without a foreground notification.
 */
public final class IslandKeepAliveJobService extends JobService {
    private static final int JOB_ID = 4711;
    private static final long INTERVAL_MS = 15L * 60L * 1000L;

    static void schedule(Context context) {
        try {
            JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (scheduler == null) return;
            JobInfo job = new JobInfo.Builder(JOB_ID,
                    new ComponentName(context, IslandKeepAliveJobService.class))
                    .setPeriodic(INTERVAL_MS)
                    .setPersisted(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    .build();
            scheduler.schedule(job);
        } catch (RuntimeException ignored) { }
    }

    static void cancel(Context context) {
        try {
            JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (scheduler != null) scheduler.cancel(JOB_ID);
        } catch (RuntimeException ignored) { }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        boolean on = getSharedPreferences(IslandOverlayService.PREFS, MODE_PRIVATE)
                .getBoolean(IslandOverlayService.KEY_OVERLAY_ON, false);
        if (on && Settings.canDrawOverlays(this)) IslandOverlayService.start(this);
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) { return true; }
}
