package dev.taskhandler;

import android.Manifest;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import java.io.*;
import java.util.HashMap;
import java.util.concurrent.*;

public final class UpdateJob extends JobService {
    private static final int PERIODIC = 10, CHECK = 11, FETCH = 12, NOTICE = 18;
    private static final String CHANNEL = "releases";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final HashMap<Integer, JobParameters> active = new HashMap<>();
    private final HashMap<Integer, Future<?>> tasks = new HashMap<>();

    private static JobInfo.Builder job(Context c, int id) {
        return new JobInfo.Builder(id, new ComponentName(c, UpdateJob.class))
            .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
    }

    static void schedule(Context c) {
        if (!Access.prefs(c).contains("access")) return;
        JobScheduler scheduler = c.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(PERIODIC) == null)
            scheduler.schedule(job(c, PERIODIC).setPeriodic(15 * 60_000L).build());
        int approved = Access.prefs(c).getInt("approved", 0);
        if (approved > 0 && Access.prefs(c).getInt("ready", 0) != approved && scheduler.getPendingJob(FETCH) == null)
            queue(c, FETCH);
    }

    static void check(Context c) { queue(c, CHECK); }

    static void approve(Context c, int version) {
        Access.prefs(c).edit().putInt("approved", version).putString("status", "Waiting for a connection…").apply();
        queue(c, FETCH);
    }

    private static void queue(Context c, int id) {
        int result = c.getSystemService(JobScheduler.class).schedule(job(c, id).setMinimumLatency(0).build());
        if (result == JobScheduler.RESULT_FAILURE)
            Access.prefs(c).edit().putString("status", "Android could not schedule this check. Try again.").apply();
    }

    static void notifyUser(Context c, String title, String body, int version, boolean ready) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT));
        if (!nm.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= 33 &&
                c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return;
        if (!ready && Access.prefs(c).getInt("notified", 0) == version) return;
        Intent open = new Intent(c, MainActivity.class).setAction(MainActivity.UPDATES)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(c, NOTICE, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTICE, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_update)
            .setContentTitle(title).setContentText(body).setContentIntent(tap).setAutoCancel(true).build());
        Access.prefs(c).edit().putInt("notified", version).apply();
    }

    static void disconnect(Context c) {
        JobScheduler scheduler = c.getSystemService(JobScheduler.class);
        for (int id : new int[]{PERIODIC, CHECK, FETCH}) scheduler.cancel(id);
        Access.prefs(c).edit().clear().apply();
        c.getSystemService(NotificationManager.class).cancel(NOTICE);
        File[] old = c.getFilesDir().listFiles((dir, name) -> name.matches("update-[0-9]+\\.apk"));
        if (old != null) for (File file : old) file.delete();
    }

    @Override public boolean onStartJob(JobParameters p) {
        active.put(p.getJobId(), p);
        tasks.put(p.getJobId(), worker.submit(() -> {
            boolean retry = runJob(p.getJobId());
            new android.os.Handler(getMainLooper()).post(() -> {
                if (active.get(p.getJobId()) != p) return;
                active.remove(p.getJobId());
                tasks.remove(p.getJobId());
                jobFinished(p, retry && p.getJobId() != PERIODIC);
            });
        }));
        return true;
    }

    private boolean runJob(int jobId) {
        SharedPreferences prefs = Access.prefs(this);
        String credential = prefs.getString("access", "");
        if (credential.isEmpty()) return false;
        int approved = prefs.getInt("approved", 0);
        boolean fetch = jobId == FETCH;
        if (fetch && approved == 0) return false;
        try {
            String token = Access.token(this);
            Release r = ReleaseClient.latest(token);
            if (!current(credential)) return false;
            long installed = ReleaseClient.installed(this);
            prefs.edit().putInt("latest", r.version).putLong("checked", System.currentTimeMillis())
                .putString("status", r.version > installed ? "A newer signed APK is available." : "You’re running the latest release.").apply();
            if (r.version <= installed) {
                prefs.edit().remove("approved").remove("ready").apply();
                return false;
            }
            if (!fetch) {
                if (prefs.getInt("ready", 0) != r.version && approved != r.version)
                    notifyUser(this, "Task Handler update available", "Version 1." + r.version + " is ready to download.", r.version, false);
                return false;
            }
            if (approved != r.version) throw new ReleaseClient.Rejected("A newer release is available. Review it before downloading.");
            prefs.edit().putString("status", "Downloading and verifying the APK…").apply();
            ReleaseClient.download(this, token, r);
            if (!current(credential) || prefs.getInt("approved", 0) != r.version) return false;
            prefs.edit().putInt("ready", r.version).putString("status", "Verified and ready to install.").apply();
            notifyUser(this, "Task Handler update downloaded", "Tap to finish installation.", r.version, true);
            return false;
        } catch (Exception ex) {
            if (!current(credential)) return false;
            boolean retry = ex instanceof IOException && !(ex instanceof ReleaseClient.Rejected);
            String message = ex instanceof ReleaseClient.Rejected ? ex.getMessage() :
                retry ? "Connection interrupted. Android will retry." : "Release check failed. Reconnect the repository and try again.";
            SharedPreferences.Editor edit = prefs.edit().putString("status", message);
            if (fetch && !retry) edit.remove("approved");
            edit.apply();
            return retry;
        }
    }

    private boolean current(String credential) {
        return !Thread.currentThread().isInterrupted() && credential.equals(Access.prefs(this).getString("access", ""));
    }

    @Override public boolean onStopJob(JobParameters p) {
        if (active.get(p.getJobId()) != p) return false;
        active.remove(p.getJobId());
        Future<?> task = tasks.remove(p.getJobId());
        if (task != null) task.cancel(true);
        return true;
    }
    @Override public void onDestroy() { worker.shutdownNow(); super.onDestroy(); }
}
