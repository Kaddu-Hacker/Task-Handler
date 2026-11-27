package dev.taskhandler;

import android.content.Context;
import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;

/** One outstanding upload activity per process, with only a read grant to the requested original. */
final class ShareSession {
    static final String SCREEN = "com.google.android.apps.photos.upload.intent.UploadContentActivity";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static ShareSession current;
    final MediaQueue.Batch batch;
    private final Context app;
    private final String account, success, error, loadError, quantity, upload;
    private final Resources resources;
    private final int quantityId;
    private int accepted;
    private final ShareEvidence evidence = new ShareEvidence();
    private int window = -1;
    private String waiting = "Waiting for the verified upload activity.";
    private long expires;
    private final android.graphics.Rect spinnerBounds=new android.graphics.Rect();
    private boolean returned, closing, wrongCount, loadFailed;
    private Runnable abandonScreen;
    private final Runnable timeout = this::timeout;

    private ShareSession(Context c, MediaQueue.Batch batch, String account, Resources r) {
        app = c.getApplicationContext(); this.batch = batch; this.account = account; resources=r;
        success = string(r,"photos_uploadtoalbum_upload_complete");
        error = string(r,"photos_uploadtoalbum_upload_error");
        loadError = string(r,"photos_uploadtoalbum_load_error");
        upload = string(r,"photos_uploadtoalbum_upload");
        quantityId = r.getIdentifier("photos_uploadtoalbum_upload_media_num_files","plurals",CleanupService.PHOTOS);
        quantity = quantityId == 0 ? "" : r.getQuantityString(quantityId,batch.items.size(),batch.items.size());
    }
    private static String string(Resources r, String name) {
        int id = r.getIdentifier(name,"string",CleanupService.PHOTOS);
        return id == 0 ? "" : r.getString(id);
    }

    static ShareSession begin(Context c, MediaQueue.Batch batch, String account, Resources resources, Runnable cancelScreen) {
        if (current != null) throw new IllegalStateException("Another upload is open");
        ShareSession session = new ShareSession(c,batch,account,resources);
        if (session.quantity.isEmpty() || session.upload.isEmpty() || session.success.isEmpty() || session.error.isEmpty())
            throw new IllegalStateException("Photos upload resources unavailable");
        current = session;
        CleanupService.observeShare(true);
        session.abandonScreen = cancelScreen;
        session.expires=SystemClock.uptimeMillis()+25000;
        main.postDelayed(session.timeout,350);
        return session;
    }
    static String token() { return current == null ? null : current.batch.token; }
    static void reattach(String token, Runnable cancelScreen) {
        if (current != null && current.batch.token.equals(token)) current.abandonScreen = cancelScreen;
    }
    static void launchFailed() { if (current != null) current.complete(ShareEvidence.UNKNOWN); }
    static void disconnected() { if (current != null) current.evidence.invalidate(); }

    private void timeout() {
        if (current != this || returned || evidence.pressed()) return;
        if (!ArchiveJob.unlocked(app)) { expires=SystemClock.uptimeMillis()+25000; main.postDelayed(timeout,1000); return; }
        CleanupService service=CleanupService.activeService();
        if (window>=0 && service!=null) inspect(service);
        if (evidence.pressed()) return;
        if (SystemClock.uptimeMillis()<expires) { main.postDelayed(timeout,400); return; }
        if (wrongCount) {
            if (accepted>0) MediaQueue.prefs(app).edit().putInt("batchCeiling",accepted).apply();
            if (abandonScreen != null) abandonScreen.run();
            complete(ShareEvidence.ERROR);
            return;
        }
        MediaQueue.prefs(app).edit().putBoolean(MediaQueue.RUN,false)
            .putString(MediaQueue.NOTE,"Paused. "+waiting+" The originals are held for review.").apply();
        if (abandonScreen != null) abandonScreen.run();
        complete(ShareEvidence.UNKNOWN);
    }

    static void event(CleanupService service, AccessibilityEvent e) {
        ShareSession s = current;
        if (s == null || s.closing || !CleanupService.PHOTOS.contentEquals(String.valueOf(e.getPackageName()))) return;
        if (e.getEventType() == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            for (CharSequence text : e.getText()) if (text != null) {
                if (!s.evidence.pressed() && "android.widget.Toast".contentEquals(String.valueOf(e.getClassName())) &&
                        CleanupService.sameMessage(text.toString(),s.loadError)) s.loadFailed=true;
                s.evidence.toast(String.valueOf(e.getPackageName()),String.valueOf(e.getClassName()),
                    text.toString(),s.success,s.error,e.getEventTime());
            }
            return;
        }
        if (s.returned || !MediaQueue.running(service) || !ArchiveJob.unlocked(service)) return;
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && SCREEN.contentEquals(String.valueOf(e.getClassName()))) {
            if (s.evidence.pressed() && s.window != e.getWindowId()) s.evidence.invalidate();
            s.window = e.getWindowId();
            s.waiting = "Waiting for the ReVanced upload controls.";
        }
        if (s.window >= 0 && e.getWindowId() == s.window && !s.evidence.pressed()) s.inspect(service);
    }

    private static AccessibilityNodeInfo node(AccessibilityNodeInfo root, String id) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(CleanupService.PHOTOS+":id/"+id);
        if (nodes.size() != 1) return null;
        AccessibilityNodeInfo n = nodes.get(0);
        return n.isVisibleToUser() && n.getWindowId() == root.getWindowId() &&
            CleanupService.PHOTOS.contentEquals(String.valueOf(n.getPackageName())) ? n : null;
    }
    private boolean selectedEmail(AccessibilityNodeInfo root,AccessibilityNodeInfo spinner) {
        AccessibilityNodeInfo email=node(root,"account_email");
        if (email!=null) {
            android.graphics.Rect bounds=new android.graphics.Rect();
            spinner.getBoundsInScreen(spinnerBounds); email.getBoundsInScreen(bounds);
            return spinnerBounds.contains(bounds) && ShareEvidence.accountMatches(account,email.getText());
        }
        // Android may expose selected Spinner children as merged text or a content description.
        java.util.ArrayDeque<AccessibilityNodeInfo> todo=new java.util.ArrayDeque<>(); todo.add(spinner);
        for (int n=0;n<32 && !todo.isEmpty();n++) {
            AccessibilityNodeInfo child=todo.removeFirst();
            if (child.getWindowId()!=window || !CleanupService.PHOTOS.contentEquals(String.valueOf(child.getPackageName()))) continue;
            for (CharSequence value:new CharSequence[]{child.getText(),child.getContentDescription()}) {
                if (value==null) continue;
                for (String piece:value.toString().split("[,;\\n\\r]+"))
                    if (ShareEvidence.accountMatches(account,piece)) return true;
            }
            for (int i=0;i<child.getChildCount();i++) { AccessibilityNodeInfo c=child.getChild(i); if (c!=null) todo.add(c); }
        }
        return false;
    }
    private void inspect(CleanupService service) {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null || root.getWindowId() != window || !CleanupService.PHOTOS.contentEquals(String.valueOf(root.getPackageName()))) {
            waiting="The upload window could not be verified."; return;
        }
        AccessibilityNodeInfo spinner = node(root,"account_spinner"), count = node(root,"media_num_items"), button = node(root,"upload_button");
        if (spinner==null) { waiting="The upload account selector was unavailable."; return; }
        if (count==null || count.getText()==null) { waiting="Photos did not expose the selected file count."; return; }
        if (button==null || button.getText()==null) { waiting="The Upload button was unavailable."; return; }
        if (!selectedEmail(root,spinner)) { waiting="The selected account could not be matched to the saved email."; return; }
        waiting="The verified Upload button did not become available.";
        wrongCount = !CleanupService.sameMessage(count.getText().toString(),quantity);
        if (wrongCount) {
            accepted=0;
            for (int n=1;n<batch.items.size();n++) {
                if (CleanupService.sameMessage(count.getText().toString(),resources.getQuantityString(quantityId,n,n))) { accepted=n; break; }
            }
            return;
        }
        if (
            !ShareEvidence.buttonMatches(button.getText().toString(),upload,resources.getConfiguration().getLocales().get(0)) ||
            !"android.widget.Button".contentEquals(String.valueOf(button.getClassName())) ||
            !button.refresh() || !button.isClickable() || !button.isEnabled() || !button.isVisibleToUser()) return;
        long time = SystemClock.uptimeMillis();
        if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            evidence.submit(time);
            main.removeCallbacks(timeout);
        }
    }

    static void returned(String token) {
        ShareSession s = current;
        if (s == null || !s.batch.token.equals(token) || s.returned) return;
        s.returned = true;
        s.evidence.returned(SystemClock.uptimeMillis());
        main.removeCallbacks(s.timeout);
        // Android may dispatch the toast after the result. Collect it before the next share is opened.
        main.postDelayed(() -> { if (current == s) s.complete(s.loadFailed ? ShareEvidence.ERROR : s.evidence.outcome()); }, ShareEvidence.GRACE);
    }

    private void complete(int outcome) {
        if (closing) return;
        closing = true; abandonScreen = null; main.removeCallbacks(timeout);
        MediaQueue.IO.execute(() -> {
            MediaQueue db = MediaQueue.get(app);
            if (outcome == ShareEvidence.ERROR) db.error(batch,System.currentTimeMillis());
            boolean confirmed = outcome == ShareEvidence.SUCCESS && db.confirm(batch);
            if (outcome == ShareEvidence.UNKNOWN) db.finish(batch.token,MediaQueue.REVIEW);
            main.post(() -> {
                if (current == this) { current = null; CleanupService.observeShare(false); }
                if (MediaQueue.running(app)) {
                    android.content.SharedPreferences p=MediaQueue.prefs(app);
                    if (confirmed) p.edit().putInt("batchSize",Math.min(p.getInt("batchCeiling",256),
                        Math.max(p.getInt("batchSize",32),batch.items.size()*2))).putInt("uncertainBatches",0).apply();
                    if (outcome==ShareEvidence.ERROR && batch.items.size()>1)
                        p.edit().putInt("batchSize",Math.max(1,batch.items.size()/2)).apply();
                    String note = confirmed ? "Photos reported completion of " + batch.items.size() + " files." :
                        outcome == ShareEvidence.ERROR && (batch.items.size()>1 || batch.items.get(0).attempts<2) ? "Photos reported an error. A retry is queued." :
                        outcome == ShareEvidence.ERROR ? "Three upload attempts failed. The original is held for review." :
                        "No matching completion message. The original is held for review.";
                    if (outcome==ShareEvidence.UNKNOWN || (outcome==ShareEvidence.SUCCESS && !confirmed)) {
                        int uncertain=p.getInt("uncertainBatches",0)+1;
                        p.edit().putInt("uncertainBatches",uncertain).apply();
                        if (uncertain>=2) {
                            p.edit().putBoolean(MediaQueue.RUN,false).apply();
                            note="Paused after two unconfirmed batches. Originals are on the device. Check Photos and retry held items.";
                        }
                    }
                    p.edit().putString(MediaQueue.NOTE,note).apply();
                }
                ArchiveActivity.changed();
            });
        });
    }
}
