package dev.taskhandler;

import android.content.*;
import android.content.res.Resources;
import android.os.*;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;

/** One account-checked, package-scoped Photos activity and one batch in flight. */
final class ShareSession {
    static final String SCREEN="com.google.android.apps.photos.upload.intent.UploadContentActivity";
    private static final String ORIGINAL_RES="com.google.android.apps.photos";
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static ShareSession current;
    final MediaQueue.Batch batch;
    private final Context app;
    private final String account,success,error,loadError,upload,quantity,title,progressTitle,cancelLabel;
    private final Resources resources;
    private final int quantityId;
    private final ShareEvidence evidence=new ShareEvidence();
    private final Runnable poll=this::poll;
    private final Runnable finishReceipt=this::finishReceipt;
    private final long started=SystemClock.uptimeMillis();
    private int window=-1,popupWindow=-1,visualAttempts;
    private boolean inspectionQueued;
    private static final String FENCE="unresolvedPhotosReceipt", IN_FLIGHT="pendingPhotosSubmission";
    static boolean fenced(Context c) { return MediaQueue.prefs(c).getBoolean(FENCE,false); }
    static void resetFence(Context c) { MediaQueue.prefs(c).edit().remove(FENCE).remove(IN_FLIGHT).apply(); }
    private boolean windowSuccess,unboundResult,formChecked,readingPixels;
    private long visualAt,visualGestureAt,formAt;
    private String activation="unobserved", visualDetail="";
    private boolean matchedForm,receivedToast,receivedError;
    private String lastGate="The verified upload form was never seen.";
    private boolean clickSeen, progressSeen, retried;
    private boolean returned,closing,loadFailed,manualEligible,pendingGesture;
    private long checkedAt,lastAction,returnedAt;
    private String waiting="Waiting for the verified Photos upload screen.";
    private String shown="";
    private int smaller;
    private long countChangedAt;

    private ShareSession(Context c,MediaQueue.Batch batch,String account,Resources r) {
        app=c.getApplicationContext(); this.batch=batch; this.account=account; resources=r;
        success=string("photos_uploadtoalbum_upload_complete");
        error=string("photos_uploadtoalbum_upload_error");
        loadError=string("photos_uploadtoalbum_load_error");
        upload=string("photos_uploadtoalbum_upload");
        title=string("photos_uploadtoalbum_title");
        progressTitle=string("photos_uploadtoalbum_progress_title");
        cancelLabel=r.getString(android.R.string.cancel);
        quantityId=resource("plurals","photos_uploadtoalbum_upload_media_num_files");
        quantity=quantityId==0 ? "" : r.getQuantityString(quantityId,batch.items.size(),batch.items.size());
    }
    private int resource(String type,String name) {
        int id=resources.getIdentifier(name,type,CleanupService.PHOTOS);
        return id!=0 ? id : resources.getIdentifier(name,type,ORIGINAL_RES);
    }
    private String string(String name) { int id=resource("string",name); return id==0 ? "" : resources.getString(id); }

    static void begin(Context c,MediaQueue.Batch b,String account,Resources res) {
        if (current!=null) throw new IllegalStateException("A share is already open");
        ShareSession s=new ShareSession(c,b,account,res);
        if (s.quantity.isEmpty() || s.upload.isEmpty() || s.success.isEmpty() || s.error.isEmpty())
            throw new IllegalStateException("Missing Photos resources");
        SharedPreferences prefs=MediaQueue.prefs(c);
        // An Android process restart loses the old observer. Preserve that uncertainty across batches.
        SharedPreferences.Editor record=prefs.edit().putString(IN_FLIGHT,b.token);
        if (prefs.contains(IN_FLIGHT)) record.putBoolean(FENCE,true);
        if (!record.commit()) throw new IllegalStateException("Could not record active batch");
        current=s;
        // The activity can return before a delayed result. Keep each read grant valid until this batch settles.
        try {
            for (MediaQueue.Item item:b.items) c.grantUriPermission(CleanupService.PHOTOS,b.grant(item),Intent.FLAG_GRANT_READ_URI_PERMISSION);
            CleanupService.observeShare(true); main.post(s.poll);
        } catch (RuntimeException unavailable) { s.revoke(); current=null; throw unavailable; }
    }
    private void revoke() {
        for (MediaQueue.Item item:batch.items) try {
            app.revokeUriPermission(CleanupService.PHOTOS,batch.grant(item),Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {}
    }
    static String token() { return current==null ? null : current.batch.token; }
    static void launchFailed() { if (current!=null) current.complete(ShareEvidence.UNKNOWN); }
    static void disconnected() { if (current!=null) current.evidence.invalidate(); }

    private void hint(String text) {
        if (!text.equals(shown)) { shown=text; MediaQueue.prefs(app).edit().putString(MediaQueue.NOTE,text).apply(); }
    }
    private void poll() {
        if (current!=this || closing || returned) return;
        if (ArchiveJob.unlocked(app) && MediaQueue.running(app)) {
            CleanupService service=CleanupService.activeService();
            if (service!=null) {
                if (!evidence.pressed()) observeProgress(service.getRootInActiveWindow());
                if (evidence.pressed()) {
                    AccessibilityNodeInfo root=service.getRootInActiveWindow();
                    observeResult(root);
                    if (!clickSeen && !progressSeen && !retried && owner(root) && root.getWindowId()==window &&
                            SystemClock.uptimeMillis()-lastAction>=1100 && exact(root,title,false)!=null) {
                        // A framework can acknowledge ACTION_CLICK while leaving the enabled form untouched.
                        // Revalidate the entire form before making one additional attempt.
                        inspect(service,true);
                    }
                } else inspect(service,true);
            }
            if (!evidence.pressed() && SystemClock.uptimeMillis()-started>4000) hint(waiting);
        }
        long age=SystemClock.uptimeMillis()-started;
        schedulePoll(evidence.pressed() ? 300 : age<5000 ? 120 : 280);
    }
    private void schedulePoll(long delay) {
        main.removeCallbacks(poll);
        if (!closing && !returned) main.postDelayed(poll,delay);
    }
    static void event(CleanupService service,AccessibilityEvent e) {
        ShareSession s=current;
        if (s==null || s.closing || e.getEventTime()<s.started || !CleanupService.PHOTOS.contentEquals(String.valueOf(e.getPackageName()))) return;
        int type=e.getEventType();
        boolean notification=type==AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED;
        // OEM text toasts can carry a real window ID and a generic view class.
        // Android Notification payloads are handled by the OS and are not share receipts.
        boolean toast=ShareEvidence.textToast(String.valueOf(e.getPackageName()),String.valueOf(e.getClassName()),
            notification,e.getParcelableData()!=null);
        if (notification && !toast) return;
        boolean announcement=type==AccessibilityEvent.TYPE_ANNOUNCEMENT;
        boolean change=type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED || type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type==AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED;
        if (s.evidence.pressed() && !s.returned && type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getWindowId()!=s.window) {
            String kind=String.valueOf(e.getClassName());
            s.popupWindow=(kind.contains("PopupWindow") || kind.endsWith("Dialog")) && owner(e.getSource()) ? e.getWindowId() : -1;
        }
        if (toast || announcement || change) {
            AccessibilityNodeInfo source=e.getSource();
            boolean bound=!toast && s.formChecked && s.window>=0 && e.getWindowId()==s.window &&
                (source==null || owner(source) && source.getWindowId()==s.window);
            // Copy event payloads now. A snackbar may disappear before the next accessibility tree query.
            boolean popup=owner(source) && ((s.popupWindow>=0 && e.getWindowId()==s.popupWindow) || transientLabel(source));
            if (toast || bound || (announcement || popup) && s.formChecked && s.evidence.pressed() && owner(source)) {
                for (CharSequence part:e.getText()) s.resultPart(part,e.getEventTime(),bound);
                s.resultPart(e.getContentDescription(),e.getEventTime(),bound);
                if (owner(source)) {
                    s.resultPart(source.getText(),e.getEventTime(),bound);
                    s.resultPart(source.getContentDescription(),e.getEventTime(),bound);
                }
            }
            if (toast || announcement) return;
        }
        if (type==AccessibilityEvent.TYPE_VIEW_CLICKED) {
            // A person can tap before the first scheduled poll or while ACTION_CLICK is pending.
            if (!s.returned && !s.manualEligible && MediaQueue.running(service) && ArchiveJob.unlocked(service)) s.inspect(service,false);
            if ((s.manualEligible || s.formChecked) && e.getWindowId()==s.window && e.getEventTime()>=s.formAt-1500 &&
                    e.getEventTime()-s.formAt<=3000 && s.uploadClick(e)) {
                s.clickSeen=true; if (!s.evidence.pressed()) s.activation="Photos click event"; s.submitted(e.getEventTime());
                if (s.returned) s.scheduleReceipt();
            }
            return;
        }
        if (s.returned && type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getWindowId()!=s.window &&
                e.getEventTime()>=s.returnedAt && SCREEN.contentEquals(String.valueOf(e.getClassName()))) {
            AccessibilityNodeInfo active=service.getRootInActiveWindow();
            if (owner(active) && active.getWindowId()==e.getWindowId()) s.evidence.invalidate();
            return;
        }
        if (s.returned || !MediaQueue.running(service) || !ArchiveJob.unlocked(service)) return;
        if (type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && SCREEN.contentEquals(String.valueOf(e.getClassName()))) {
            if (s.window<0 || !s.evidence.pressed()) s.window=e.getWindowId();
            else if (s.window!=e.getWindowId()) {
                AccessibilityNodeInfo root=service.getRootInActiveWindow();
                if (owner(root) && root.getWindowId()==e.getWindowId() && s.exact(root,s.title,false)!=null &&
                        s.exact(root,s.cancelLabel,true)!=null) s.evidence.invalidate();
            }
        }
        if (s.evidence.pressed()) s.observeResult(service.getRootInActiveWindow());
        else if (!s.inspectionQueued) {
            s.inspectionQueued=true;
            main.post(() -> {
                s.inspectionQueued=false;
                if (s!=current || s.closing || s.returned || s.evidence.pressed() || !MediaQueue.running(service) || !ArchiveJob.unlocked(service)) return;
                s.inspect(service,true);
                if (!s.evidence.pressed()) s.observeProgress(service.getRootInActiveWindow());
            });
        }
    }
    private static boolean owner(AccessibilityNodeInfo n) {
        return n!=null && CleanupService.PHOTOS.contentEquals(String.valueOf(n.getPackageName()));
    }
    private static boolean transientLabel(AccessibilityNodeInfo node) {
        String viewId=node.getViewIdResourceName();
        String type=String.valueOf(node.getClassName());
        return type.contains("Snackbar") || ShareEvidence.toastClass(type) ||
            (viewId!=null && (viewId.endsWith(":id/snackbar_text") || viewId.endsWith(":id/toast_text")));
    }
    private static boolean id(AccessibilityNodeInfo n,String name) {
        if (!owner(n)) return false;
        String id=n.getViewIdResourceName();
        return (CleanupService.PHOTOS+":id/"+name).equals(id) || (ORIGINAL_RES+":id/"+name).equals(id);
    }
    private static AccessibilityNodeInfo node(AccessibilityNodeInfo root,String name) {
        for (String prefix:new String[]{CleanupService.PHOTOS,ORIGINAL_RES}) {
            List<AccessibilityNodeInfo> matches=root.findAccessibilityNodeInfosByViewId(prefix+":id/"+name);
            AccessibilityNodeInfo result=null;
            for (AccessibilityNodeInfo n:matches) if (id(n,name) && root.getWindowId()==n.getWindowId() && n.isVisibleToUser()) {
                if (result!=null) return null;
                result=n;
            }
            if (result!=null) return result;
        }
        return null;
    }
    private static CharSequence label(AccessibilityNodeInfo n) {
        if (n==null) return "";
        return n.getText()!=null && n.getText().length()>0 ? n.getText() : n.getContentDescription()==null ? "" : n.getContentDescription();
    }
    private AccessibilityNodeInfo exact(AccessibilityNodeInfo root,String expected,boolean button) {
        if (!owner(root) || expected.isEmpty()) return null;
        AccessibilityNodeInfo found=null;
        for (AccessibilityNodeInfo n:root.findAccessibilityNodeInfosByText(expected)) {
            if (!owner(n) || root.getWindowId()!=n.getWindowId() || !n.isVisibleToUser()) continue;
            
            if (!ShareEvidence.buttonMatches(label(n).toString(),expected,resources.getConfiguration().getLocales().get(0))) continue;
            AccessibilityNodeInfo action=button ? clickable(n,root.getWindowId()) : n;
            if (action==null) continue;
            if (found!=null && !found.equals(action)) return null;
            found=action;
        }
        return found;
    }
    private static AccessibilityNodeInfo clickable(AccessibilityNodeInfo n,int id) {
        for (int i=0;i<4 && owner(n) && n.getWindowId()==id;i++,n=n.getParent())
            if (n.isVisibleToUser() && (n.isClickable() || "android.widget.Button".contentEquals(String.valueOf(n.getClassName())))) return n;
        return null;
    }
    private void observeProgress(AccessibilityNodeInfo root) {
        if (!formChecked || returned || !owner(root) || SystemClock.uptimeMillis()-formAt>4500) return;
        if (exact(root,progressTitle,false)!=null && exact(root,upload,true)==null) {
            progressSeen=true; activation="Photos upload dialog"; submitted(SystemClock.uptimeMillis());
        }
    }
    private void resultPart(CharSequence part,long time,boolean bound) {
        if (part==null) return;
        String value=part.toString();
        if (!evidence.pressed() && CleanupService.sameMessage(value,loadError) && !fenced(app)) loadFailed=true;
        int result=ShareEvidence.classify(value,success,error);
        if (result==ShareEvidence.UNKNOWN) return;
        if (bound) windowSuccess|=result==ShareEvidence.SUCCESS;
        else { receivedToast=true; unboundResult=true; }
        receivedError|=result==ShareEvidence.ERROR;
        boolean attributable=bound || !fenced(app);
        evidence.record(result,time,attributable);
        if (returned && attributable) scheduleReceipt();
    }
    private void observeResult(AccessibilityNodeInfo root) {
        if (!owner(root)) return;
        boolean bound=root.getWindowId()==window;
        // Check visible labels in the upload form or a separate Photos popup. Do not search the library behind it.
        if (bound || popupWindow>=0 && root.getWindowId()==popupWindow) {
            for (String term:new LinkedHashSet<>(Arrays.asList(success,error,"Upload"))) {
                if (term.isEmpty()) continue;
                for (AccessibilityNodeInfo n:root.findAccessibilityNodeInfosByText(term)) {
                    if (!owner(n) || !n.isVisibleToUser() || n.getWindowId()!=root.getWindowId()) continue;
                    resultPart(n.getText(),SystemClock.uptimeMillis(),bound);
                    resultPart(n.getContentDescription(),SystemClock.uptimeMillis(),bound);
                }
            }
        }
        if (exact(root,progressTitle,false)!=null) {
            progressSeen=true; hint("Photos is uploading. Waiting for the result.");
        }
    }
    private boolean selectedEmail(AccessibilityNodeInfo spinner) {
        // Traverse only the selected Spinner row. Its source text can be merged and its bounds can extend beyond the parent.
        ArrayDeque<AccessibilityNodeInfo> stack=new ArrayDeque<>(); stack.add(spinner);
        boolean match=false;
        for (int i=0;i<256 && !stack.isEmpty();i++) {
            AccessibilityNodeInfo n=stack.removeFirst();
            if (!owner(n) || n.getWindowId()!=window) continue;
            for (CharSequence value:new CharSequence[]{n.getText(),n.getContentDescription()}) {
                if (value==null || !n.isVisibleToUser()) continue;
                java.util.regex.Matcher emails=android.util.Patterns.EMAIL_ADDRESS.matcher(ShareEvidence.clean(value.toString()));
                while (emails.find()) {
                    if (!ShareEvidence.accountMatches(account,emails.group())) return false;
                    match=true;
                }
            }
            for (int j=0;j<n.getChildCount();j++) { AccessibilityNodeInfo c=n.getChild(j); if (c!=null) stack.add(c); }
        }
        return match && stack.isEmpty();
    }
    private boolean uploadLabel(CharSequence text) {
        return text!=null && ShareEvidence.buttonMatches(text.toString(),upload,resources.getConfiguration().getLocales().get(0));
    }
    private boolean isButton(AccessibilityNodeInfo n) {
        if (!owner(n) || n.getWindowId()!=window) return false;
        if (uploadLabel(n.getText()) || uploadLabel(n.getContentDescription())) return true;
        return n.isClickable() && exact(n,upload,false)!=null && exact(n,cancelLabel,false)==null;
    }
    private boolean uploadClick(AccessibilityEvent e) {
        AccessibilityNodeInfo source=e.getSource();
        if (source!=null && isButton(source)) return true;
        for (CharSequence text:e.getText()) if (uploadLabel(text)) return true;
        return uploadLabel(e.getContentDescription());
    }
    private boolean accountOnForm(AccessibilityNodeInfo root,AccessibilityNodeInfo spinner,boolean full) {
        if (spinner!=null && selectedEmail(spinner)) return true;
        if (!full || !selectedEmail(root)) return false;
        AccessibilityNodeInfo email=node(root,"account_email");
        return email==null || selectedEmail(email);
    }
    private void visual(CleanupService service,AccessibilityNodeInfo root,AccessibilityNodeInfo cancel) {
        if (Build.VERSION.SDK_INT<34 || !MediaQueue.prefs(app).getBoolean("visualUpload",false) || !formChecked ||
                cancel==null || readingPixels || pendingGesture || evidence.pressed() || visualAttempts>=2) return;
        long now=SystemClock.uptimeMillis();
        if ((visualAt!=0 && now-visualAt<600) || (visualGestureAt!=0 && now-visualGestureAt<1500)) return;
        android.graphics.Rect anchor=new android.graphics.Rect(),bounds=new android.graphics.Rect();
        cancel.getBoundsInScreen(anchor);
        android.view.accessibility.AccessibilityWindowInfo w=root.getWindow();
        if (w==null || !w.isActive()) return;
        w.getBoundsInScreen(bounds);
        final int id=window;
        visualAt=now; readingPixels=true;
        WindowButtonReader.find(service,id,bounds,anchor,upload,cancelLabel,resources.getConfiguration().getLocales().get(0),(point,detail) -> {
            readingPixels=false; visualDetail=point==null ? detail : "";
            if (current!=this || closing || returned || evidence.pressed() || window!=id || point==null ||
                    SystemClock.uptimeMillis()-now>1500 || !MediaQueue.running(app) || !ArchiveJob.unlocked(app) ||
                    !MediaQueue.prefs(app).getBoolean("visualUpload",false)) return;
            AccessibilityNodeInfo active=service.getRootInActiveWindow();
            if (!owner(active) || active.getWindowId()!=id || exact(active,title,false)==null ||
                    exact(active,quantity,false)==null || !accountOnForm(active,node(active,"account_spinner"),true)) return;
            AccessibilityNodeInfo other=exact(active,cancelLabel,true);
            if (other==null) return;
            android.graphics.Rect currentAnchor=new android.graphics.Rect(); other.getBoundsInScreen(currentAnchor);
            if (!currentAnchor.equals(anchor) || !WindowButtonReader.unobscured(service,id,point)) return;
            visualGestureAt=SystemClock.uptimeMillis(); visualAttempts++;
            android.graphics.Path path=new android.graphics.Path(); path.moveTo(point.x,point.y);
            sendGesture(service,path);
            lastGate="Upload was located visually. Waiting for Photos to start the transfer.";
        });
    }
    private void inspect(CleanupService service,boolean act) {
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if (!owner(root)) { waiting="Waiting for ReVanced Photos to own the active window."; return; }
        AccessibilityNodeInfo spinner=node(root,"account_spinner"), count=node(root,"media_num_items"), button=node(root,"upload_button");
        boolean nativeForm=window==root.getWindowId() && count!=null && isButton(button) &&
            ShareEvidence.fileCount(label(count).toString())==batch.items.size() && spinner!=null && selectedEmail(spinner);
        AccessibilityNodeInfo cancel=nativeForm ? null : node(root,"cancel_button");
        if (!nativeForm && cancel==null) cancel=exact(root,cancelLabel,true);
        boolean fullForm=cancel!=null && exact(root,title,false)!=null;
        if (window!=root.getWindowId()) {
            if (evidence.pressed() || !fullForm) return;
            formChecked=false;
            window=root.getWindowId();
        }
        manualEligible=false;
        if (button==null && fullForm) button=exact(root,upload,true);
        if (count==null && fullForm) count=exact(root,quantity,false);
        if (count==null) { lastGate=waiting="The accepted file count is not visible in the Photos form."; return; }
        if (!nativeForm && !accountOnForm(root,spinner,fullForm)) {
            formChecked=false; lastGate=waiting="The saved account could not be verified on the Photos form."; return;
        }
        String visible=label(count).toString();
        int displayed=ShareEvidence.fileCount(visible);
        if (!CleanupService.sameMessage(visible,quantity) && displayed!=batch.items.size()) {
            formChecked=false;
            int accepted=displayed>0 && displayed<batch.items.size() ? displayed : 0;
            for (int n=1;n<batch.items.size();n++) if (CleanupService.sameMessage(visible,resources.getQuantityString(quantityId,n,n))) { accepted=n; break; }
            long now=SystemClock.uptimeMillis();
            if (accepted!=smaller) { smaller=accepted; countChangedAt=now; }
            waiting="Waiting for Photos to finish loading the "+batch.items.size()+" selected files.";
            // Never close the screen or submit a partial set. Cancel through the verified form only when it is
            // stable, the Upload button is ready and the package accepts fewer items than we sent.

            if (act && smaller>0 && now-countChangedAt>60000 && now-lastAction>5000 && button!=null && button.isEnabled() &&
                    !evidence.pressed() && cancel!=null && cancel.isEnabled() && cancel.isClickable()) {
                lastAction=now; if (cancel.performAction(AccessibilityNodeInfo.ACTION_CLICK)) loadFailed=true;
            }
            return;
        }
        smaller=0;
        matchedForm=true; formChecked=true; formAt=SystemClock.uptimeMillis();
        if (!isButton(button)) {
            lastGate=waiting="Account and count matched. The Upload control was unavailable to accessibility.";
            if (act && fullForm) visual(service,root,cancel);
            return;
        }
        AccessibilityNodeInfo target=clickable(button,window);
        if (target!=null) button=target;
        lastGate="The account, count and Upload label matched.";
        checkedAt=SystemClock.uptimeMillis(); manualEligible=true;
        if (!act || pendingGesture || !button.isEnabled() || !button.isVisibleToUser() || (lastAction!=0 && checkedAt-lastAction<800)) {
            waiting="Waiting for Photos to enable Upload."; return;
        }
        long time=checkedAt;
        if (evidence.pressed()) {
            if (retried || clickSeen || progressSeen) return;
            retried=true;
        }
        lastAction=time;
        if (!retried && button.isClickable() && button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { activation="Upload accessibility action"; submitted(time); return; }
        // Some manufacturers expose a button but decline ACTION_CLICK. Tap only inside that freshly verified button.
        android.graphics.Rect bounds=new android.graphics.Rect(),screen=new android.graphics.Rect();
        button.getBoundsInScreen(bounds); root.getBoundsInScreen(screen);
        if (!bounds.intersect(screen) || bounds.isEmpty() || !root.isVisibleToUser() || !ArchiveJob.unlocked(app)) return;
        AccessibilityNodeInfo active=service.getRootInActiveWindow();
        if (!owner(active) || active.getWindowId()!=window || !button.refresh() || !button.isVisibleToUser() || !button.isEnabled()) return;
        android.graphics.Path path=new android.graphics.Path(); path.moveTo(bounds.exactCenterX(),bounds.exactCenterY());
        lastAction=time; sendGesture(service,path);
    }
    private void sendGesture(CleanupService service,android.graphics.Path path) {
        android.accessibilityservice.GestureDescription gesture=new android.accessibilityservice.GestureDescription.Builder()
            .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path,0,70)).build();
        pendingGesture=true;
        boolean dispatched=service.dispatchGesture(gesture,new android.accessibilityservice.AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(android.accessibilityservice.GestureDescription g) {
                pendingGesture=false;
                // Only the button's TYPE_VIEW_CLICKED event attests a physical activation, not gesture delivery.
            }
            @Override public void onCancelled(android.accessibilityservice.GestureDescription g) { pendingGesture=false; }
        },main);
        if (!dispatched) pendingGesture=false;
    }
    private void submitted(long at) {
        evidence.submit(at); schedulePoll(150);
        hint("Photos is uploading this batch. Waiting for its completion message.");
    }
    static void returned(String token) {
        ShareSession s=current;
        if (s==null || !s.batch.token.equals(token) || s.returned) return;
        s.returned=true; s.returnedAt=SystemClock.uptimeMillis(); s.evidence.returned(s.returnedAt);
        main.removeCallbacks(s.poll);
        s.hint("Photos closed its upload screen. Waiting for the batch result.");
        s.scheduleReceipt();
    }
    private void scheduleReceipt() {
        main.removeCallbacks(finishReceipt);
        long remaining=returnedAt+ShareEvidence.GRACE-SystemClock.uptimeMillis();
        long delay=(loadFailed || evidence.outcome()!=ShareEvidence.UNKNOWN) ? 900 : Math.max(0,remaining);
        main.postDelayed(finishReceipt,delay);
    }
    private void finishReceipt() {
        if (current==this && returned) complete(loadFailed ? ShareEvidence.ERROR : evidence.outcome());
    }
    private void complete(int outcome) {
        if (closing) return;
        closing=true; main.removeCallbacks(poll); main.removeCallbacks(finishReceipt);
        MediaQueue.IO.execute(() -> {
            MediaQueue db=MediaQueue.get(app); SharedPreferences p=MediaQueue.prefs(app);
            boolean confirmed=false;
            if (outcome==ShareEvidence.ERROR) db.error(batch,System.currentTimeMillis());
            else if (outcome==ShareEvidence.SUCCESS) confirmed=db.confirm(batch,p.getBoolean(MediaQueue.AFTER,true) && p.getBoolean(MediaQueue.PERMANENT,false));
            else db.finish(batch.token,MediaQueue.REVIEW);
            revoke();
            final boolean allRead=confirmed;
            String result;
            if (outcome==ShareEvidence.SUCCESS && confirmed)
                result="Photos reported Upload complete for "+batch.items.size()+" files and opened every file.";
            else if (outcome==ShareEvidence.SUCCESS)
                result="Photos reported Upload complete, but some files were never opened. Originals kept.";
            else if (outcome==ShareEvidence.ERROR)
                result="Photos reported an error for "+batch.items.size()+" files. Originals kept.";
            else result=(fenced(app) && unboundResult && !windowSuccess) ?
                "Photos showed a result that could also belong to a previous unresolved batch. Originals kept." :
                evidence.pressed() ? evidence.reason() : lastGate+" No confirmed submission. Originals kept.";

            final String receipt=result;
            String checks="Account and count "+(matchedForm?"matched":"unverified")+" · submission "+activation+
                " · Photos message "+(windowSuccess?"in-window success":receivedToast?(receivedError?"error":"success"):"unseen");
            if (!visualDetail.isEmpty() && !evidence.pressed()) checks+="\n"+visualDetail;
            SharedPreferences.Editor record=p.edit().remove(IN_FLIGHT);
            if (outcome==ShareEvidence.UNKNOWN) record.putBoolean(FENCE,true);
            record.putString("receiptChecks",checks).putString("receiptAccount",account).putString("receiptSummary",result)
                .putLong("receiptTime",System.currentTimeMillis()).apply();
            main.post(() -> {
                if (current==this) { current=null; CleanupService.observeShare(false); }
                if (MediaQueue.running(app)) {
                    String note;
                    if (allRead) {
                        note="Photos reported completion of "+batch.items.size()+" files.";
                    } else if (outcome==ShareEvidence.ERROR) {
                        if (smaller>0) p.edit().putInt("batchCeiling",smaller).apply();
                        note=batch.items.size()==1 && batch.items.get(0).attempts>=2 ? "Three upload attempts failed. Original kept." : "Photos reported an error. A smaller batch or retry is queued.";
                    } else {
                        note=receipt;
                        p.edit().putString("lastUploadHold",note).apply();
                    }
                    p.edit().putString(MediaQueue.NOTE,note).apply();
                }
                ArchiveActivity.changed();
            });
        });
    }
}
