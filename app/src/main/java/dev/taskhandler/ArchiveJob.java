package dev.taskhandler;

import android.app.KeyguardManager;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

public final class ArchiveJob extends JobService {
    private static final int JOB = 7624;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private volatile JobParameters active;

    static boolean unlocked(Context c) {
        return c.getSystemService(PowerManager.class).isInteractive() && !c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    static void schedule(Context c) {
        JobScheduler scheduler = c.getSystemService(JobScheduler.class);
        if (!MediaQueue.running(c)) { scheduler.cancel(JOB); return; }
        if (scheduler.getPendingJob(JOB) == null) scheduler.schedule(new JobInfo.Builder(JOB,new ComponentName(c,ArchiveJob.class))
            .setPeriodic(MediaQueue.INTERVAL).setPersisted(true).build());
    }
    static void scan(Context c, Runnable done) {
        Context app = c.getApplicationContext();
        SharedPreferences prefs = MediaQueue.prefs(app);
        String account = MediaQueue.account(app);
        MediaQueue.IO.execute(() -> {
            if (!account.isEmpty() && MediaQueue.running(app)) {
                try {
                    MediaQueue db = MediaQueue.get(app);
                    if (!SharedMedia.allowed() && !MediaQueue.readable(app) && prefs.getStringSet(MediaQueue.TREES,java.util.Collections.emptySet()).isEmpty())
                        throw new SecurityException();
                    DeepScan.Coverage report = db.scan(app,account);
                    if (account.equals(MediaQueue.account(app)) && MediaQueue.running(app)) {
                        int[] counts = db.counts(account);
                        prefs.edit().putLong(MediaQueue.SCANNED,System.currentTimeMillis())
                            .putBoolean(MediaQueue.PENDING,counts[MediaQueue.QUEUED]+counts[MediaQueue.REPORTED]>0)
                            .putInt("scanVolumes",report.volumes).putInt("scanFolders",report.directories)
                            .putString("sharedCoverage",android.text.TextUtils.join("\n",report.roots))
                            .putInt("scanExtra",report.extra).putInt("unreadableFolders",report.unavailable).putLong("oldestMedia",report.oldest)
                            .putString(MediaQueue.NOTE,"Device scan finished.").apply();
                    }
                } catch (Exception e) {
                    prefs.edit().putString(MediaQueue.NOTE,"Scan paused. Check media access and the selected folders.")
                        .putBoolean(MediaQueue.RUN,false).putBoolean(MediaQueue.PENDING,false).apply();
                }
            }
            main.post(() -> { ArchiveActivity.changed(); if (done != null) done.run(); });
        });
    }
    @Override public boolean onStartJob(JobParameters params) {
        if (!MediaQueue.running(this)) return false;
        active = params;
        scan(this,() -> { if (active == params) { active = null; jobFinished(params,false); } });
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { active = null; return MediaQueue.running(this); }
}
