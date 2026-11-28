package dev.taskhandler;

import android.app.*;
import android.content.*;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.*;
import android.os.*;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;

/** The owner of the external upload and trash requests. Only one request is on screen at a time. */
public final class ArchiveActivity extends Activity {
    static final String AUTO = "dev.taskhandler.ARCHIVE_AUTO";
    private static final int PERMS=10, SHARE=11, FOLDER=12, TRASH=13;
    private static final int PINE=0xff182b49, INK=0xff17253c, MINT=0xff9ee6c5, PAPER=0xfff3f5f9;
    private static ArchiveActivity front;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable next = this::pump;
    private SharedPreferences prefs;
    private String shareToken, trashToken;
    private boolean busy, visible, scanning, wantsStart, serviceRequested, auto, hadFocus;
    private TextView status, counts, accountText, cleanupText, accessText, deepText, foldersText;
    private Button primary;
    private ProgressBar scanBar;
    private Button resetTracking;
    private TextView scanDetail,coverageText,receiptText,notificationText;
    private final Runnable renderProgress=new Runnable() {
        @Override public void run() {
            if (!visible) return;
            ScanProgress.Sample sample=ScanProgress.latest;
            boolean active=scanning || sample!=null;
            scanBar.setVisibility(active ? View.VISIBLE : View.GONE);
            scanDetail.setVisibility(active ? View.VISIBLE : View.GONE);
            counts.setVisibility(active ? View.GONE : View.VISIBLE);
            if (active) {
                status.setText(sample==null ? "Opening media library…" : sample.phase);
                boolean measured=sample!=null && sample.total>0;
                scanBar.setIndeterminate(!measured);
                if (measured) { scanBar.setMax(sample.total); scanBar.setProgress(sample.position); }
                if (sample==null) scanDetail.setText("Waiting for Android storage");
                else {
                    long sec=(SystemClock.elapsedRealtime()-sample.start)/1000;
                    scanDetail.setText((measured ? sample.position+" of "+sample.total+" collection entries\n" : "")+
                        sample.folders+" folders visited  ·  "+sample.checked+" entries checked  ·  "+sec+"s");
                }
            }
            ui.postDelayed(this,300);
        }
    };
    private TextView cleanupMode,batchText;
    private boolean permanentRequest;
    private long readRequest;

    static boolean inFront() { return front != null && front.visible; }
    static void changed() { if (inFront()) { front.refresh(); front.later(80); } }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=MediaQueue.prefs(this);
        auto=AUTO.equals(getIntent().getAction());
        if (state!=null) {
            shareToken=state.getString("share"); trashToken=state.getString("trash"); permanentRequest=state.getBoolean("permanentRequest");
            wantsStart=state.getBoolean("start"); serviceRequested=state.getBoolean("settings");
            auto=state.getBoolean("auto");
        }
        draw();
    }
    @Override public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("share",shareToken); out.putString("trash",trashToken); out.putBoolean("permanentRequest",permanentRequest);
        out.putBoolean("start",wantsStart); out.putBoolean("settings",serviceRequested); out.putBoolean("auto",auto);
    }
    @Override public void onResume() { super.onResume(); front=this; visible=true; refresh(); ui.removeCallbacks(renderProgress); renderProgress.run(); later(100); }
    @Override public void onPause() {
        visible=false; ui.removeCallbacks(renderProgress); if (front==this) front=null; ui.removeCallbacks(next); super.onPause();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus); hadFocus=focus;
        if (focus && visible && prefs!=null) later(100);
    }
    @Override public void onBackPressed() {
        if (MediaQueue.running(this) && prefs.getBoolean(MediaQueue.PENDING,false)) pause();
        super.onBackPressed();
    }
    private boolean ready() { return visible && hadFocus && !isFinishing() && !isDestroyed() && ArchiveJob.unlocked(this); }
    private void later(long delay) { ui.removeCallbacks(next); if (visible) ui.postDelayed(next,delay); }

    private void draw() {
        ScrollView scroll=new ScrollView(this); scroll.setBackgroundColor(PAPER);
        if (Build.VERSION.SDK_INT>=35) scroll.setOnApplyWindowInsetsListener((v,i) -> {
            android.graphics.Insets bars=i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom); return i;
        });
        LinearLayout page=column(); page.setPadding(dp(22),dp(22),dp(22),dp(32)); scroll.addView(page);
        LinearLayout nav=new LinearLayout(this); nav.setGravity(Gravity.CENTER_VERTICAL); page.addView(nav);
        ImageView logo=new ImageView(this); logo.setImageResource(R.drawable.ic_task); nav.addView(logo,dp(34),dp(34));
        TextView brand=label("  Task Handler",20,INK,true); nav.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        nav.addView(button("Back",PAPER,INK,this::onBackPressed));
        add(page,label("Device backup",32,INK,true),26);
        LinearLayout hero=panel(PINE); add(page,hero,18);
        add(hero,label("BACKUP ACTIVITY",12,MINT,true),0);
        status=label("",23,-1,true); add(hero,status,12);
        scanBar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        scanBar.setProgressTintList(android.content.res.ColorStateList.valueOf(MINT));
        scanBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(MINT));
        add(hero,scanBar,16);
        scanDetail=label("",14,0xffe4edfa,false); add(hero,scanDetail,6);
        counts=label("",15,0xffe4edfa,false); add(hero,counts,10);
        primary=button("Start backup",MINT,PINE,() -> { if (MediaQueue.running(this)) pause(); else { wantsStart=true; serviceRequested=false; setup(); } });
        add(hero,primary,18);
        receiptText=label("",15,INK,false); add(page,receiptText,18);
        add(page,label("Scan & destination",22,INK,true),28);
        LinearLayout settings=panel(-1); add(page,settings,12);
        deepText=row(settings,"Priority folders",this::pickFolder);
        coverageText=row(settings,"Device coverage",this::storageAccess);
        accountText=row(settings,"Upload account",() -> account(false));
        if (Build.VERSION.SDK_INT>=34) {
            CheckBox visual=new CheckBox(this); visual.setText("Read the visible Upload button on this device");
            visual.setChecked(prefs.getBoolean("visualUpload",false));
            visual.setOnCheckedChangeListener((b,v) -> prefs.edit().putBoolean("visualUpload",v).apply());
            add(settings,visual,6);
        }
        notificationText=row(settings,"Photos completion messages",this::photosNotifications);
        accessText=row(settings,"Media access",this::requestMedia);
        foldersText=row(settings,"Manage priority folders",this::folders);
        cleanupText=row(settings,"Cleanup permission",() -> manageMedia(this,getPackageName()));
        batchText=row(settings,"Batch size",this::chooseBatch);
        cleanupMode=row(settings,"After a confirmed upload",this::chooseCleanup);
        add(page,button("Scan again",MINT,PINE,() -> { if (MediaQueue.running(this)) scan(); else { wantsStart=true; setup(); } }),15);
        resetTracking=button("Review unresolved upload tracking",PAPER,PINE,() -> {
            if (MediaQueue.running(this) || ShareSession.token()!=null) { info("Upload results","Pause backup and wait for the current transfer to finish first."); return; }
            new AlertDialog.Builder(this).setTitle("Have all previous Photos uploads finished?")
                .setMessage("A previous batch had no attributable result. After you verify all prior transfers have ended in ReVanced Photos, new batches can use its completion pop-up again. Previously held originals stay on your phone.")
                .setPositiveButton("Previous transfers finished",(d,w) -> { ShareSession.resetFence(this); refresh(); })
                .setNegativeButton("Keep protection",null).show();
        });
        add(page,resetTracking,5);
        add(page,button("Retry held items",PAPER,PINE,this::retry),5);
        add(page,label("Made By Kaddu@Anshu",13,0xff52637b,true),26);
        setContentView(scroll);
    }
    private void refresh() {
        if (isDestroyed()) return;
        boolean run=MediaQueue.running(this);
        String account=MediaQueue.account(this);
        resetTracking.setVisibility(ShareSession.fenced(this) ? View.VISIBLE : View.GONE);
        boolean hasReceipt=account.equals(prefs.getString("receiptAccount",null)) && prefs.contains("receiptTime");
        receiptText.setVisibility(hasReceipt ? View.VISIBLE : View.GONE);
        if (hasReceipt) {
            String when=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                .format(new java.util.Date(prefs.getLong("receiptTime",0)));
            String checks=prefs.getString("receiptChecks","");
            receiptText.setText("Last upload result  ·  "+when+"\n"+prefs.getString("receiptSummary","")+
                (checks.isEmpty()?"":"\n"+checks));
        }
        notificationText.setText(photosMessagesAllowed() ? "Notification settings for ReVanced Photos." :
            "Notifications are disabled for ReVanced Photos. Android can suppress its upload result after the screen closes.");
        primary.setText(run ? "Pause backup" : "Start backup");
        status.setText(scanning ? "Scanning device…" : prefs.getString(MediaQueue.NOTE,"Ready to scan"));
        accountText.setText(account.isEmpty() ? "Set the email shown in ReVanced Photos." : account);
        accessText.setText(MediaQueue.full(this) ? "All shared photos and videos, including older files." :
            MediaQueue.readable(this) ? "Limited access. Tap to include more photos and videos." : "Allow access to photos and videos on this device.");
        int n=prefs.getStringSet(MediaQueue.TREES,Collections.emptySet()).size();
        foldersText.setText(n==0 ? "No priority folders selected." : n+" selected. Tap to manage.");
        deepText.setText("Choose a folder to scan first. Its subfolders are included.");
        String scope=SharedMedia.allowed() ? "Shared phone storage and mounted SD cards" :
            Build.VERSION.SDK_INT>=30 ? "Android media library. Tap for all shared folders." : "Android media library and selected folders";
        long oldest=prefs.getLong("oldestMedia",0);
        int failed=prefs.getInt("unreadableFolders",0);
        String roots=prefs.getString("sharedCoverage","");
        coverageText.setText(scope+(roots.isEmpty()?"":"\n"+roots)+(prefs.contains(MediaQueue.SCANNED) ? "\n"+
            prefs.getInt("scanVolumes",0)+" media volumes · "+prefs.getInt("scanFolders",0)+" folders visited · "+
            prefs.getInt("scanExtra",0)+" additional files"+
            (oldest>0 ? "\nOldest file: "+android.text.format.DateFormat.getDateFormat(this).format(oldest) : "")+
            (failed>0 ? "\n"+failed+" folders unavailable." : "") : ""));
        int custom=prefs.getInt("customBatchSize",0);
        batchText.setText(custom==0 ? "Automatic · 35–125 files per batch" : custom+" files per batch");
        cleanupMode.setText(!prefs.getBoolean(MediaQueue.AFTER,true) ? "Keep on device" :
            prefs.getBoolean(MediaQueue.PERMANENT,false) ? "Permanently delete newly confirmed files" : "Move to Android Trash");
        cleanupText.setText(Build.VERSION.SDK_INT<31 ? "Android media-management access requires Android 12 or later." :
            canTrash() ? "Android can apply your chosen cleanup to confirmed media." : "Allow Android to apply the selected cleanup to confirmed batches.");
        if (account.isEmpty()) { counts.setText("Old photos and videos are included. Files are sent in batches."); return; }
        long stamp=++readRequest;
        MediaQueue.IO.execute(() -> {
            int[] c=MediaQueue.get(this).counts(account);
            ui.post(() -> { if (!isDestroyed() && stamp==readRequest) counts.setText(
                c[0]+" queued  ·  "+c[1]+" uploading\n"+c[2]+" confirmed, on device  ·  "+c[4]+" moved to Trash · "+c[7]+" deleted\n"+
                c[3]+" uploads to review  ·  "+c[5]+" cleanup holds"); });
        });
    }
    private void pause() {
        wantsStart=false;
        prefs.edit().putBoolean(MediaQueue.RUN,false).putString(MediaQueue.NOTE,"Backup paused.").apply();
        ArchiveJob.schedule(this); refresh(); ui.removeCallbacks(next);
    }
    private void note(String text) { prefs.edit().putString(MediaQueue.NOTE,text).apply(); if (visible) status.setText(text); }
    private void account(boolean start) {
        if (MediaQueue.running(this)) { info("Upload account","Pause backup before changing the destination account."); return; }
        wantsStart=false;
        EditText value=new EditText(this); value.setSingleLine(true); value.setText(MediaQueue.account(this));
        value.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS); value.setHint("Email in ReVanced Photos");
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Upload account").setMessage("Task Handler checks this email in the ReVanced copy before every batch.")
            .setView(value).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        d.setOnShowListener(v -> d.getButton(-1).setOnClickListener(w -> {
            String email=value.getText().toString().trim().toLowerCase(Locale.ROOT);
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) { value.setError("Enter the full email address."); return; }
            if (!email.equals(MediaQueue.account(this))) prefs.edit().putString(MediaQueue.ACCOUNT,email).remove(MediaQueue.SCANNED)
                .putBoolean(MediaQueue.PENDING,false).remove(MediaQueue.NOTE).apply();
            wantsStart=start; d.dismiss(); refresh(); if (start) later(300);
        })); d.show();
    }
    private void chooseBatch() {
        EditText field=new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_NUMBER); field.setSingleLine(true); field.setHint("1–256 files");
        int custom=prefs.getInt("customBatchSize",0);
        if (custom>0) field.setText(String.valueOf(custom));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Batch size").setView(field)
            .setMessage("Automatic picks a new target from 35 to 125 for each batch. Smaller queues, retries and Android sharing limits can reduce it.")
            .setNegativeButton("Cancel",null).setNeutralButton("Automatic",(d,w) -> {
                prefs.edit().remove("customBatchSize").apply(); refresh();
            }).setPositiveButton("Save",null).create();
        dialog.setOnShowListener(d -> dialog.getButton(-1).setOnClickListener(v -> {
            int size;
            try { size=Integer.parseInt(field.getText().toString().trim()); }
            catch (NumberFormatException e) { size=0; }
            if (size<1 || size>256) { field.setError("Enter 1 to 256"); return; }
            prefs.edit().putInt("customBatchSize",size).apply(); dialog.dismiss(); refresh();
        }));
        dialog.show();
    }
    private void chooseCleanup() {
        int mode=!prefs.getBoolean(MediaQueue.AFTER,true) ? 0 : prefs.getBoolean(MediaQueue.PERMANENT,false) ? 2 : 1;
        new AlertDialog.Builder(this).setTitle("After a confirmed upload").setSingleChoiceItems(
            new String[]{"Keep on device","Move to Android Trash","Permanently delete"},mode,(dialog,choice) -> {
                dialog.dismiss();
                if (choice==2 && mode!=2) {
                    new AlertDialog.Builder(this).setTitle("Delete future confirmed originals permanently?")
                        .setMessage("Android will delete eligible local originals after Photos reports completion and opens the whole batch. These files skip Trash and cannot be restored from this phone. Older confirmations keep their Trash treatment.")
                        .setPositiveButton("Enable permanent deletion",(d,w) -> saveCleanup(2))
                        .setNegativeButton("Cancel",null).show();
                } else saveCleanup(choice);
            }).setNegativeButton("Close",null).show();
    }
    private void saveCleanup(int choice) {
        prefs.edit().putBoolean(MediaQueue.AFTER,choice!=0).putBoolean(MediaQueue.PERMANENT,choice==2).apply();
        refresh(); later(80);
    }
    static int batchTarget(int custom) {
        return custom>=1 && custom<=256 ? custom : java.util.concurrent.ThreadLocalRandom.current().nextInt(35,126);
    }
    private void storageAccess() {
        if (Build.VERSION.SDK_INT>=30) {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName()))); return; }
            catch (ActivityNotFoundException | SecurityException unavailable) {
                try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); return; }
                catch (ActivityNotFoundException | SecurityException ignored) {}
            }
        }
        requestMedia();
    }
    private boolean photosMessagesAllowed() {
        return Build.VERSION.SDK_INT<33 || getPackageManager().checkPermission(android.Manifest.permission.POST_NOTIFICATIONS,
            CleanupService.PHOTOS)==android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    private void photosNotifications() {
        try {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,CleanupService.PHOTOS));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            info("Photos notifications","Open Android Settings → Apps → ReVanced Photos → Notifications.");
        }
    }
    private void requestMedia() { requestPermissions(MediaQueue.permissions(),PERMS); }
    private void setup() {
        if (!wantsStart || !visible) return;
        if (MediaQueue.account(this).isEmpty()) { account(true); return; }
        if (CleanupService.verifiedResources(this)==null) { wantsStart=false; info("Photos build unavailable","Device backup requires the supplied signed build of app.revanced.android.photos, version 7.84.0.948508402."); return; }
        if (Build.VERSION.SDK_INT>=30 && !SharedMedia.allowed() && !prefs.getBoolean("explainedSharedCoverage",false)) {
            prefs.edit().putBoolean("explainedSharedCoverage",true).apply();
            new AlertDialog.Builder(this).setTitle("Search all shared folders")
                .setMessage("Android’s All files access grants read and write access to shared storage. Task Handler uses it to search for photos and videos outside the gallery, including on mounted SD cards. After confirmation, cleanup follows your selected setting.")
                .setPositiveButton("Open storage access",(d,w) -> storageAccess()).setNegativeButton("Use media library",(d,w) -> later(350))
                .setOnCancelListener(d -> wantsStart=false).show(); return;
        }
        if (SharedMedia.allowed() && Build.VERSION.SDK_INT>=29 &&
                !MediaQueue.granted(this,android.Manifest.permission.ACCESS_MEDIA_LOCATION) &&
                !prefs.getBoolean("requestedOriginalMedia",false)) {
            prefs.edit().putBoolean("requestedOriginalMedia",true).apply();
            requestMedia(); return;
        }
        if (!SharedMedia.allowed() && !MediaQueue.readable(this) && prefs.getStringSet(MediaQueue.TREES,Collections.emptySet()).isEmpty()) { requestMedia(); return; }
        if (MediaQueue.readable(this) && !MediaQueue.full(this) && !prefs.getBoolean("explainedPartialLibrary",false)) {
            prefs.edit().putBoolean("explainedPartialLibrary",true).apply();
            new AlertDialog.Builder(this).setTitle("Only part of your media library is visible")
                .setMessage("Android granted access to a selection of photos or videos. Choose full photo and video access to include your older library. Your selected folders are scanned separately.")
                .setPositiveButton("Choose media access",(d,w) -> requestMedia()).setNegativeButton("Keep current access",(d,w) -> later(350))
                .setOnCancelListener(d -> wantsStart=false).show(); return;
        }
        if (Build.VERSION.SDK_INT>=34 && !prefs.getBoolean("askedVisualUpload",false) && !prefs.getBoolean("visualUpload",false)) {
            prefs.edit().putBoolean("askedVisualUpload",true).apply();
            new AlertDialog.Builder(this).setTitle("Find Upload when its control is hidden")
                .setMessage("Task Handler can inspect the button row in the ReVanced Photos window after verifying the upload account and file count. Screen images are discarded on this device.")
                .setPositiveButton("Enable visual detection",(d,w) -> { prefs.edit().putBoolean("visualUpload",true).apply(); draw(); refresh(); later(350); })
                .setNegativeButton("Use accessibility only",(d,w) -> later(350)).setOnCancelListener(d -> wantsStart=false).show();
            return;
        }
        if (!photosMessagesAllowed() && !prefs.getBoolean("explainedPhotosMessages",false)) {
            prefs.edit().putBoolean("explainedPhotosMessages",true).apply();
            new AlertDialog.Builder(this).setTitle("Receive the upload result")
                .setMessage("Allow notifications for ReVanced Photos so Android can show its completion message after the upload screen closes. Missing results keep the originals on your device.")
                .setPositiveButton("Open Photos settings",(d,w) -> photosNotifications())
                .setNegativeButton("Continue",(d,w) -> later(350)).setOnCancelListener(d -> wantsStart=false).show();
            return;
        }
        if (!CleanupService.available()) {
            if (serviceRequested) { wantsStart=false; note("Enable Task Handler photo automation in Accessibility, then start backup."); return; }
            serviceRequested=true;
            new AlertDialog.Builder(this).setTitle("Enable photo automation").setMessage("Task Handler checks the account and file count on the ReVanced Photos upload screen. It presses Upload and reads the completion or error message for each batch.")
                .setPositiveButton("Open Accessibility",(d,w) -> { try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                    catch (ActivityNotFoundException e) { wantsStart=false; note("Open Android Accessibility settings to enable photo automation."); } })
                .setNegativeButton("Cancel",(d,w) -> wantsStart=false).setOnCancelListener(d -> wantsStart=false).show();
            return;
        }
        if (Build.VERSION.SDK_INT>=31 && prefs.getBoolean(MediaQueue.AFTER,true) && !canTrash() &&
                !prefs.getBoolean("explainedArchiveTrash",false)) {
            prefs.edit().putBoolean("explainedArchiveTrash",true).apply();
            new AlertDialog.Builder(this).setTitle("Allow automatic cleanup")
                .setMessage("Android can apply your chosen cleanup to confirmed media without asking about each file. You can grant this access once, or back up now and keep the local files.")
                .setPositiveButton("Open media management",(d,w) -> manageMedia(this,getPackageName()))
                .setNegativeButton("Back up now",(d,w) -> later(350)).setOnCancelListener(d -> wantsStart=false).show();
            return;
        }
        wantsStart=false;
        prefs.edit().putBoolean(MediaQueue.RUN,true).putBoolean(MediaQueue.PENDING,true).apply();
        ArchiveJob.schedule(this); scan();
    }
    private void scan() {
        if (scanning) return;
        scanning=true; status.setText("Scanning device…");
        ArchiveJob.scan(this,() -> { scanning=false; if (!isDestroyed()) { refresh(); later(350); } });
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] result) {
        super.onRequestPermissionsResult(code,permissions,result);
        if (code==PERMS) {
            if (!SharedMedia.allowed() && !MediaQueue.readable(this)) { wantsStart=false; note("Allow media access or include a local folder."); }
            refresh(); later(400);
        }
    }
    private void retry() {
        if (MediaQueue.account(this).isEmpty()) { account(false); return; }
        MediaQueue.IO.execute(() -> {
            MediaQueue.get(this).retry(MediaQueue.account(this));
            ui.post(() -> { if (!isDestroyed()) { prefs.edit().putBoolean(MediaQueue.PENDING,true).apply();
                if (!MediaQueue.running(this)) { wantsStart=true; serviceRequested=false; }
                refresh(); later(400); } });
        });
    }
    private void pickFolder() {
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY,true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),FOLDER); }
        catch (ActivityNotFoundException unavailable) { info("Folders","This device has no local folder picker."); }
    }
    private void folders() {
        Set<String> grants=prefs.getStringSet(MediaQueue.TREES,Collections.emptySet());
        String[] entries=grants.toArray(new String[0]);
        String[] labels=new String[entries.length];
        for (int n=0;n<entries.length;n++) labels[n]=android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(entries[n]));
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Manage priority folders")
            .setPositiveButton("Add folder",(d,w) -> pickFolder())
            .setNegativeButton("Close",null);
        if (entries.length==0) dialog.setMessage("Priority folders are checked first. The rest of the accessible device library is included automatically.");
        else dialog.setItems(labels,(d,index) -> new AlertDialog.Builder(this).setTitle("Remove this folder’s priority?")
            .setNegativeButton("Cancel",null).setPositiveButton("Remove",(dd,w) -> {
                Uri u=Uri.parse(entries[index]); Set<String> updated=new HashSet<>(grants); updated.remove(entries[index]);
                prefs.edit().putStringSet(MediaQueue.TREES,updated).apply();
                try { getContentResolver().releasePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (SecurityException ignored) {}
                if (MediaQueue.running(this)) scan(); refresh();
            }).show());
        dialog.show();
    }
    static void manageMedia(Activity activity,String pkg) {
        if (Build.VERSION.SDK_INT>=31) {
            try { activity.startActivity(new Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA,Uri.parse("package:"+pkg))); return; }
            catch (ActivityNotFoundException | SecurityException ignored) {
                try { activity.startActivity(new Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA)); return; }
                catch (ActivityNotFoundException | SecurityException unavailable) { /* Explain below. */ }
            }
        }
        new AlertDialog.Builder(activity).setTitle("Media-management access").setMessage("This Android version or device cannot open the media-management panel. Confirmed files stay on the device if Android cannot apply the selected cleanup.")
            .setPositiveButton("Close",null).show();
    }
    private boolean canTrash() {
        return Build.VERSION.SDK_INT>=31 && MediaStore.canManageMedia(this);
    }
    private boolean online() {
        ConnectivityManager cm=getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps!=null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void pump() {
        if (!ready() || busy || scanning || ScanProgress.latest!=null || trashToken!=null || ShareSession.token()!=null) return;
        if (wantsStart) { setup(); return; }
        if (!MediaQueue.running(this)) return;
        if (!CleanupService.available()) { note("Waiting for the Android photo automation service."); later(5000); return; }
        String acct=MediaQueue.account(this);
        boolean clean=prefs.getBoolean(MediaQueue.AFTER,true) && canTrash(), network=online();
        int limit=Math.min(batchTarget(prefs.getInt("customBatchSize",0)),prefs.getInt("batchCeiling",256));
        busy=true;
        MediaQueue.IO.execute(() -> {
            try {
                MediaQueue db=MediaQueue.get(this);
                if (clean) {
                    ArrayList<MediaQueue.Item> safe=new ArrayList<>();
                    ArrayList<Uri> uris=new ArrayList<>();
                    boolean permanent=prefs.getBoolean(MediaQueue.PERMANENT,false);
                    List<MediaQueue.Item> items=db.nextCleanup(acct,permanent);
                    if (permanent && items.isEmpty()) { permanent=false; items=db.nextCleanup(acct,false); }
                    final boolean delete=permanent;
                    for (MediaQueue.Item item:items) {
                        if (!MediaQueue.unchanged(this,item)) { db.cleaned(acct,item,MediaQueue.HELD); continue; }
                        Uri uri=MediaQueue.trashUri(this,item);
                        if (uri==null || !"media".equals(uri.getAuthority())) { db.cleaned(acct,item,MediaQueue.HELD); continue; }
                        safe.add(item); uris.add(uri);
                    }
                    if (!safe.isEmpty()) {
                        String token=UUID.randomUUID().toString(); db.claimTrash(acct,safe,token);
                        ui.post(() -> launchCleanup(token,uris,delete)); return;
                    }
                }
                MediaQueue.Batch batch=network ? db.reserve(acct,System.currentTimeMillis(),limit,getPackageName()) : null;
                if (batch!=null) {
                    for (MediaQueue.Item item:batch.items) if (!MediaQueue.unchanged(this,item)) {
                        db.finish(batch.token,MediaQueue.QUEUED);
                        db.getWritableDatabase().execSQL("UPDATE item SET state=3 WHERE rowid=? AND state=0",new Object[]{item.id});
                        ui.post(() -> { busy=false; refresh(); later(300); }); return;
                    }
                    ui.post(() -> launchShare(batch,acct)); return;
                }
                long due=db.nextDue(acct);
                int[] tally=db.counts(acct);
                ui.post(() -> idle(network,due,tally));
            } catch (RuntimeException e) {
                ui.post(() -> { busy=false; pause(); note("Device backup paused. Check storage and media access."); });
            }
        });
    }
    private void idle(boolean network,long due,int[] tally) {
        busy=false;
        if (!ready() || !MediaQueue.running(this)) return;
        if (due!=Long.MAX_VALUE) {
            note(network ? "Waiting to retry a batch…" : "Waiting for an internet connection…");
            later(network ? Math.max(1000,Math.min(30000,due-System.currentTimeMillis())) : 20000); return;
        }
        prefs.edit().putBoolean(MediaQueue.PENDING,false).apply();
        note(tally[3]>0 || tally[5]>0 ? prefs.getString("lastUploadHold","Scan finished with items to review.") : tally[2]>0 && prefs.getBoolean(MediaQueue.AFTER,true)
            ? "Uploads complete. Cleanup awaits media-management access." : "Up to date. New files will be scanned automatically.");
        refresh();
        if (auto) finish();
    }
    private void launchShare(MediaQueue.Batch batch,String account) {
        busy=false;
        Resources resources=CleanupService.verifiedResources(this);
        if (!ready() || !MediaQueue.running(this) || !account.equals(MediaQueue.account(this)) || resources==null) {
            MediaQueue.IO.execute(() -> MediaQueue.get(this).finish(batch.token,MediaQueue.QUEUED));
            if (resources==null) { pause(); note("The installed Photos build has changed. Uploads are paused."); }
            return;
        }
        shareToken=batch.token;
        try {
            ShareSession.begin(this,batch,account,resources);
            note("Sending "+batch.items.size()+" files to ReVanced Photos…");
            startActivityForResult(batch.share(),SHARE);
        } catch (RuntimeException failure) {
            if (ShareSession.token()!=null) ShareSession.launchFailed();
            else MediaQueue.IO.execute(() -> MediaQueue.get(this).finish(batch.token,MediaQueue.REVIEW));
            shareToken=null; pause(); note("Android could not open the verified Photos share screen. Originals are on the device.");
        }
    }
    private void launchCleanup(String token,ArrayList<Uri> uris,boolean delete) {
        busy=false;
        if (!ready() || !MediaQueue.running(this) || !prefs.getBoolean(MediaQueue.AFTER,true) || (delete && !prefs.getBoolean(MediaQueue.PERMANENT,false)) || !canTrash()) {
            MediaQueue.IO.execute(() -> MediaQueue.get(this).finishTrash(token,MediaQueue.REPORTED)); return;
        }
        trashToken=token; permanentRequest=delete;
        try {
            PendingIntent action=delete ? MediaStore.createDeleteRequest(getContentResolver(),uris) : MediaStore.createTrashRequest(getContentResolver(),uris,true);
            startIntentSenderForResult(action.getIntentSender(),TRASH,null,0,0,0);
        } catch (Exception e) {
            trashToken=null;
            MediaQueue.IO.execute(() -> MediaQueue.get(this).finishTrash(token,MediaQueue.HELD));
            note("Android held the cleanup request. The originals are on the device."); later(500);
        }
    }
    @Override public void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        if (code==SHARE) { ShareSession.returned(shareToken); shareToken=null; }
        if (code==TRASH && trashToken!=null) {
            String token=trashToken; trashToken=null;
            int finished=permanentRequest ? MediaQueue.DELETED : MediaQueue.TRASHED;
            MediaQueue.IO.execute(() -> { MediaQueue.get(this).finishTrash(token,result==RESULT_OK ? finished : MediaQueue.HELD);
                ui.post(ArchiveActivity::changed); });
        }
        if (code==FOLDER && result==RESULT_OK && data!=null && data.getData()!=null) {
            try {
                Uri uri=data.getData(); getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Set<String> grants=new HashSet<>(prefs.getStringSet(MediaQueue.TREES,Collections.emptySet()));
                grants.add(uri.toString()); prefs.edit().putStringSet(MediaQueue.TREES,grants).apply();
                if (MediaQueue.running(this)) scan();
            } catch (SecurityException e) { note("This folder provider did not grant persistent read access."); }
        }
        if (visible) { refresh(); later(100); }
    }
    private void info(String title,String body) { new AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("Close",null).show(); }
    private int dp(int x) { return Math.round(x*getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout v=new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private LinearLayout panel(int color) { LinearLayout v=column(); v.setPadding(dp(18),dp(18),dp(18),dp(18)); v.setBackground(shape(color,20)); return v; }
    private GradientDrawable shape(int color,int radius) { GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d; }
    private TextView label(String text,int size,int color,boolean bold) {
        TextView v=new TextView(this); v.setText(text); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); return v;
    }
    private Button button(String text,int bg,int fg,Runnable action) {
        Button b=new Button(this); b.setText(text); b.setAllCaps(false); b.setTextColor(fg); b.setStateListAnimator(null); b.setMinHeight(dp(46));
        b.setBackground(shape(bg,22)); b.setOnClickListener(v -> action.run()); return b;
    }
    private TextView row(LinearLayout parent,String name,Runnable click) {
        LinearLayout r=column(); add(parent,r,0); r.setPadding(0,dp(8),0,dp(13)); r.setFocusable(true); r.setOnClickListener(v -> click.run());
        add(r,label(name,17,INK,true),0); TextView detail=label("",14,0xff52637b,false); add(r,detail,5); return detail;
    }
    private void add(LinearLayout p,View v,int top) { LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(top); p.addView(v,lp); }
}
