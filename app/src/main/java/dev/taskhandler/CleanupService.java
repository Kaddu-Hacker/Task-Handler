package dev.taskhandler;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.*;
import android.content.pm.*;
import android.content.res.Resources;
import android.os.*;
import android.text.Html;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Reads only the requested Photos build and launcher, scoped to active user-enabled operations. */
public final class CleanupService extends AccessibilityService implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final String PHOTOS = "app.revanced.android.photos";
    private static final String SCREEN = "com.google.android.apps.photos.devicemanagement.activity.FreeUpSpaceActivity";
    private static final String SIGNER = "5d87c9bdc8e368dcf80971f33455db4c2e7dd754e1f288f1162c04b2a4811708";
    private static final long DAY = TimeUnit.DAYS.toMillis(1), HOME_DELAY = 8000L;
    private static final String NEXT = "next", ENABLED = "enabled";
    private static volatile CleanupService connected;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences state;
    private String home = "";
    private boolean watching, clicked;
    private int window = -1;
    private Resources photosResources;
    private final Runnable scheduled = () -> launch(false);
    private final Runnable archive = () -> {
        if (watching || !awake() || !MediaQueue.running(this) || !state.getBoolean(MediaQueue.PENDING,false) ||
                ShareSession.token()!=null || ArchiveActivity.inFront()) return;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if (root==null || home.isEmpty() || !home.contentEquals(String.valueOf(root.getPackageName()))) return;
        try { startActivity(new Intent(this,ArchiveActivity.class).setAction(ArchiveActivity.AUTO)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)); }
        catch (RuntimeException unavailable) { status("Open Device backup to resume the pending queue."); }
    };
    private final Runnable inspect = this::inspectWindow;
    private final Runnable timeout = () -> {
        if (!clicked) status("Photos did not present a verified cleanup action. Check the Photos screen.");
        endSession();
    };
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                if (watching && !clicked) {
                    state.edit().remove(NEXT).apply();
                    status("Cleanup paused until the phone is unlocked and at Home.");
                }
                endSession();
                handler.removeCallbacks(scheduled); handler.removeCallbacks(archive);
            } else { refreshHome(); schedule(); }
        }
    };

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("photo-cleanup", MODE_PRIVATE); }
    static boolean optedIn(Context c) { return prefs(c).getBoolean(ENABLED, false); }
    static void enable(Context c, boolean enabled) { prefs(c).edit().putBoolean(ENABLED, enabled).apply(); }
    static void runNow(Context c) {
        if (connected != null) connected.launch(true);
        else prefs(c).edit().putString("status", "Waiting for Android to connect the cleanup service. Try Run now again.").apply();
    }
    static String status(Context c) { return prefs(c).getString("status", "Daily check when the phone is unlocked and at Home."); }
    private void status(String value) { state.edit().putString("status", value).apply(); }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        if (state != null) return;
        connected = this;
        state = prefs(this);
        state.registerOnSharedPreferenceChangeListener(this);
        refreshHome();
        IntentFilter events = new IntentFilter(Intent.ACTION_USER_PRESENT);
        events.addAction(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, events, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen, events);
        ArchiveJob.schedule(this); schedule();
    }

    private void refreshHome() {
        Intent homeIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo app = getPackageManager().resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY);
        home = app != null && app.activityInfo != null && !"android".equals(app.activityInfo.packageName) ? app.activityInfo.packageName : "";
        routeEvents(ShareSession.token()!=null);
    }

    static void observeShare(boolean active) {
        if (connected!=null) connected.routeEvents(active);
    }
    private void routeEvents(boolean active) {
        AccessibilityServiceInfo info=getServiceInfo();
        java.util.ArrayList<String> packages=new java.util.ArrayList<>();
        packages.add(PHOTOS);
        if (!home.isEmpty()) packages.add(home);
        // SystemUI emits modern text toasts on behalf of the originating app. Android filters
        // the presenter process before it sends a Photos-attributed event to the service.
        if (active) { packages.add("com.android.systemui"); packages.add("android"); }
        info.packageNames=packages.toArray(new String[0]);
        setServiceInfo(info);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (ENABLED.equals(key) && !optedIn(this) && watching) endSession();
        if (ENABLED.equals(key) || MediaQueue.RUN.equals(key) || MediaQueue.PENDING.equals(key) || MediaQueue.NOTE.equals(key)) schedule();
    }

    static CleanupService activeService() { return connected; }
    static boolean available() { return connected != null; }

    private void schedule() {
        handler.removeCallbacks(scheduled);
        handler.removeCallbacks(archive);
        if (watching || !awake()) return;
        if (MediaQueue.running(this) && state.getBoolean(MediaQueue.PENDING,false)) {
            handler.postDelayed(archive,HOME_DELAY);
            return;
        }
        if (!optedIn(this)) return;
        long remaining = state.getLong(NEXT, 0) - System.currentTimeMillis();
        handler.postDelayed(scheduled, Math.max(HOME_DELAY, Math.min(DAY, remaining)));
    }

    private boolean awake() {
        return getSystemService(PowerManager.class).isInteractive() && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    static Resources verifiedResources(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            byte[] cert = new byte[SIGNER.length() / 2];
            for (int i = 0; i < cert.length; i++) cert[i] = (byte) Integer.parseInt(SIGNER.substring(i*2, i*2+2), 16);
            if (pm.getPackageInfo(PHOTOS, 0).getLongVersionCode() != 52052032 ||
                !pm.hasSigningCertificate(PHOTOS, cert, PackageManager.CERT_INPUT_SHA256)) return null;
            return pm.getResourcesForApplication(PHOTOS);
        } catch (PackageManager.NameNotFoundException | SecurityException e) { return null; }
    }

    private void launch(boolean manual) {
        if (!optedIn(this) || !awake() || watching || ShareSession.token()!=null) return;
        if (!manual && state.getLong(NEXT, 0) > System.currentTimeMillis()) { schedule(); return; }
        if (!manual) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || home.isEmpty() || !home.contentEquals(String.valueOf(root.getPackageName()))) return;
        }
        photosResources = verifiedResources(this);
        if (photosResources==null) {
            status("Automatic cleanup requires the inspected ReVanced Photos build (7.84.0.948508402).");
            state.edit().putLong(NEXT, System.currentTimeMillis() + DAY).apply();
            schedule(); return;
        }
        watching = true; clicked = false; window = -1;
        // Reserve the daily run before opening another app, including across process death.
        state.edit().putLong(NEXT, System.currentTimeMillis() + DAY).apply();
        handler.postDelayed(timeout, TimeUnit.MINUTES.toMillis(2));
        try {
            startActivity(MainActivity.photosLink("freeupspace").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            status("Waiting for Photos to identify backed-up items.");
        } catch (ActivityNotFoundException | SecurityException e) {
            status("Android could not open Photos. Use Run now while unlocked.");
            endSession();
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (state == null) return;
        ShareSession.event(this,event);
        if (!optedIn(this) && !MediaQueue.running(this)) return;
        String pkg = String.valueOf(event.getPackageName());
        if (!home.isEmpty() && home.equals(pkg)) {
            if (!watching && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) schedule();
            return;
        }
        if (!watching || !PHOTOS.equals(pkg) || !awake()) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            window = SCREEN.contentEquals(String.valueOf(event.getClassName())) ? event.getWindowId() : -1;
        }
        if (window >= 0 && event.getWindowId() == window) {
            handler.removeCallbacks(inspect);
            handler.post(inspect);
        }
    }

    private void inspectWindow() {
        if (!watching || !optedIn(this) || !awake() || window < 0) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !PHOTOS.contentEquals(String.valueOf(root.getPackageName())) || root.getWindowId() != window) return;
        if (node(root, "free_up_space_completed_title") != null) {
            finishPhotos(root, "done_button", "Photos reported that cleanup finished."); return;
        }
        if (matches(root, "title", "photos_devicemanagement_activity_nothing_to_free_up_title")) {
            finishPhotos(root, "close_button", "Photos reported nothing to free up."); return;
        }
        if (clicked) return;
        AccessibilityNodeInfo button = node(root, "free_up_button");
        if (button == null || !readyButton(button.getViewIdResourceName(), button.getClassName(), button.isEnabled(), button.isClickable())) return;
        if (!matches(root, "safetyTip", "photos_devicemanagement_activity_ready_to_free_up_safety_tip")) return;
        if (!button.refresh() || !button.isVisibleToUser() || !button.isEnabled() || !button.isClickable() || !awake()) return;
        clicked = true;
        if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            status("Cleanup requested in Photos. Android may ask for a system permission.");
        } else {
            status("Photos did not accept the cleanup action."); endSession();
        }
    }

    private void finishPhotos(AccessibilityNodeInfo root, String control, String result) {
        AccessibilityNodeInfo close = node(root, control);
        status(result);
        endSession();
        if (close != null && close.refresh() && close.isVisibleToUser() && close.isEnabled() && close.isClickable() && awake())
            close.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private AccessibilityNodeInfo node(AccessibilityNodeInfo root, String id) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(PHOTOS + ":id/" + id);
        if (nodes.size() != 1) return null;
        AccessibilityNodeInfo n = nodes.get(0);
        return n.getWindowId() == window && n.isVisibleToUser() && PHOTOS.contentEquals(String.valueOf(n.getPackageName())) ? n : null;
    }

    private boolean matches(AccessibilityNodeInfo root, String view, String resource) {
        AccessibilityNodeInfo n = node(root, view);
        int id = photosResources.getIdentifier(resource, "string", PHOTOS);
        if (id == 0 || n == null || n.getText() == null) return false;
        String visible = n.getText().toString();
        String resourceText = photosResources.getText(id).toString();
        return sameMessage(visible, resourceText) ||
            sameMessage(visible, Html.fromHtml(resourceText, Html.FROM_HTML_MODE_LEGACY).toString());
    }

    static boolean readyButton(String id, CharSequence type, boolean enabled, boolean clickable) {
        return (PHOTOS + ":id/free_up_button").equals(id) && "android.widget.Button".equals(String.valueOf(type))
            && enabled && clickable;
    }

    static boolean sameMessage(String visible, String expected) {
        String key = expected.replaceAll("[\\s\\p{Z}]+", " ").trim();
        return !key.isEmpty() && key.equals(visible.replaceAll("[\\s\\p{Z}]+", " ").trim());
    }

    private void endSession() {
        watching = false; clicked = false; window = -1;
        handler.removeCallbacks(inspect); handler.removeCallbacks(timeout);
        if (state != null) schedule();
    }

    @Override public void onInterrupt() { ShareSession.disconnected(); endSession(); }
    @Override public void onDestroy() {
        ShareSession.disconnected();
        if (connected == this) connected = null;
        if (state != null) { state.unregisterOnSharedPreferenceChangeListener(this); unregisterReceiver(screen); }
        handler.removeCallbacksAndMessages(null); state = null; super.onDestroy();
    }
}
