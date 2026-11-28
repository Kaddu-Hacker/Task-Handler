package dev.taskhandler;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.text.DateFormat;
import java.util.Date;

public final class MainActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final String UPDATES = "dev.taskhandler.SHOW_UPDATES";
    private static final String PHOTOS = CleanupService.PHOTOS;
    private static final int INK = 0xff17253c, MUTED = 0xff52637b, PINE = 0xff182b49, MINT = 0xff9ee6c5,
        PAPER = 0xfff3f5f9, WHITE = 0xffffffff;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean updates, visible, installing;
    private long version;
    private SharedPreferences prefs;
    private LinearLayout page;
    private final Runnable refresh = () -> { if (visible) { render(); autoInstall(); } };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Access.prefs(this);
        updates = state == null ? UPDATES.equals(getIntent().getAction()) : state.getBoolean("updates");
        try { version = ReleaseClient.installed(this); } catch (Exception ignored) {}
        int ready = prefs.getInt("ready", 0);
        if (ready > 0 && ready <= version) {
            ReleaseClient.apk(this, ready).delete();
            prefs.edit().remove("ready").remove("approved").putString("status", "Update installed.").apply();
        }
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        UpdateJob.schedule(this);
        if (prefs.contains("access") && System.currentTimeMillis() - prefs.getLong("checked", 0L) > 900_000) UpdateJob.check(this);
    }

    @Override public void onResume() {
        super.onResume(); visible = true; prefs.registerOnSharedPreferenceChangeListener(this);
        CleanupService.prefs(this).registerOnSharedPreferenceChangeListener(this); render(); autoInstall();
    }
    @Override public void onPause() {
        visible = false; prefs.unregisterOnSharedPreferenceChangeListener(this);
        CleanupService.prefs(this).unregisterOnSharedPreferenceChangeListener(this); ui.removeCallbacks(refresh); super.onPause();
    }
    @Override public void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putBoolean("updates", updates); }
    @Override public void onNewIntent(Intent i) { super.onNewIntent(i); if (UPDATES.equals(i.getAction())) { updates = true; render(); } }
    @Override public void onBackPressed() { if (updates) { updates = false; render(); } else super.onBackPressed(); }
    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) { ui.removeCallbacks(refresh); ui.post(refresh); }

    private boolean preview() { return getPackageName().endsWith(".preview"); }

    private Intent photos() { return getPackageManager().getLaunchIntentForPackage(PHOTOS); }

    private void openPhotos() {
        Intent target = photos();
        if (target == null) { message("Photos unavailable", "Install or enable " + PHOTOS + " in this Android profile."); return; }
        try { startActivity(target.setPackage(PHOTOS)); }
        catch (ActivityNotFoundException | SecurityException e) { message("Photos unavailable", "Android could not open the selected Photos app."); }
    }

    private void render() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(PAPER); scroll.setFillViewport(true);
        if (Build.VERSION.SDK_INT >= 35) scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        page = column(); pad(page, 22, 24, 22, 36); scroll.addView(page);
        LinearLayout nav = new LinearLayout(this); nav.setGravity(Gravity.CENTER_VERTICAL); page.addView(nav);
        ImageView mark = new ImageView(this); mark.setImageResource(R.drawable.ic_task); nav.addView(mark, dp(34), dp(34));
        TextView brand = label("Task Handler", 20, INK, true); pad(brand, 12, 0, 0, 0);
        nav.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        Button switchPage = button(updates ? "Backup" : "Updates", PAPER, PINE, () -> { updates = !updates; render(); });
        nav.addView(switchPage);
        add(page, label(updates ? "App updates" : "Photo backup", 36, INK, true), 36);
        LinearLayout hero = panel(PINE, 22); add(page, hero, 22);
        if (updates) updateHero(hero); else backupHero(hero);
        add(page, label(updates ? "Update settings" : "On this device", 22, INK, true), 38);
        LinearLayout settings = panel(WHITE, 18); add(page, settings, 14);
        if (updates) {
            section(settings, "Private repository", "Kaddu-Hacker/Task-Handler", null);
            if (!preview()) {
                divider(settings);
                section(settings, "Release access", prefs.contains("access") ? "Manage the read-only GitHub credential on this device." :
                "Connect a read-only GitHub credential on this device.", this::credentials);
            }
            if (prefs.contains("access")) {
                divider(settings);
                String last = prefs.contains("checked") ? DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(new Date(prefs.getLong("checked", 0))) : "No completed check yet";
                section(settings, "Check for updates", last, this::check);
            }
        } else {
            section(settings, "Photos background backup", "Choose device folders for backup while the screen is locked.", () ->
                openPhotosLink("backup", "Set up backup", "Open your profile → Photos settings → Backup. Check the backup account, then enable Back up all device folders."));
            divider(settings);
            section(settings, "Free up space", "Review and confirm cleanup of backed-up items in ReVanced Photos.", () ->
                openPhotosLink("freeupspace", "Free up space", "Open your Photos profile → Free up space on this device to review eligible items."));
            divider(settings);
            String cleanup = !CleanupService.optedIn(this) ? "Off · Set up daily cleanup of backed-up items." :
                cleanupAccess() ? CleanupService.status(this) : "Setup incomplete · Enable the batch cleanup service in Android settings.";
            section(settings, "Daily Photos cleanup", cleanup, this::cleanupSettings);
            if (Build.VERSION.SDK_INT >= 31) {
                divider(settings);
                section(settings, "Photos cleanup permission", "Manage Android’s cleanup approval for the ReVanced copy.", () ->
                    ArchiveActivity.manageMedia(this,PHOTOS));
            }
        }
        add(page,label("Made By Kaddu@Anshu",13,MUTED,true),28);
        setContentView(scroll);
    }

    private void backupHero(LinearLayout hero) {
        boolean present = photos() != null;
        add(hero, label("BACKUP APP", 12, MINT, true), 0);
        add(hero, label(present ? "ReVanced Photos" : "Photos unavailable", 29, WHITE, true), 16);
        add(hero, label(PHOTOS, 15, 0xffd6e5dd, false), 8);
        add(hero, button(present ? "Open backup queue" : "Check installation", MINT, PINE, present ? this::openArchive : this::openPhotos), 26);
    }

    private void openArchive() { startActivity(new Intent(this,ArchiveActivity.class)); }

    private void updateHero(LinearLayout hero) {
        boolean connected = prefs.contains("access");
        int latest = prefs.getInt("latest", 0), ready = prefs.getInt("ready", 0), approved = prefs.getInt("approved", 0);
        boolean installable = ready > version && ReleaseClient.apk(this, ready).isFile();
        boolean preview = preview();
        add(hero, label("PRIVATE RELEASES", 12, MINT, true), 0);
        String title = preview ? "Preview build" : !connected ? "Connect releases" : installable ? "Ready to install" :
            latest > version ? "Update available" : latest > 0 ? "Release status" : "Check releases";
        add(hero, label(title, 29, WHITE, true), 16);
        String status = preview ? "Install the signed release build to receive in-place updates." :
            connected ? prefs.getString("status", "Ready to check for a release.") : "Use read-only access to your private GitHub repository.";
        add(hero, label(status, 15, 0xffd6e5dd, false), 8);
        String action = preview ? "Open releases" : !connected ? "Connect repository" : installable ? "Install update" :
            approved > 0 ? "Download queued" : latest > version ? "Download v1." + latest : "Check now";
        Button b = button(action, MINT, PINE, () -> {
            if (preview) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Kaddu-Hacker/Task-Handler/releases"))); }
                catch (ActivityNotFoundException e) { message("Open GitHub", "Visit Kaddu-Hacker/Task-Handler → Releases."); }
            } else if (!connected) credentials();
            else if (installable) install(ready);
            else if (latest > version) { requestNotifications(); UpdateJob.approve(this, latest); }
            else check();
        });
        b.setEnabled(preview || installable || approved == 0);
        add(hero, b, 24);
    }

    private void check() {
        requestNotifications();
        prefs.edit().putString("status", "Checking for a release…").apply(); UpdateJob.check(this);
    }

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
    }

    private void credentials() {
        EditText field = new EditText(this);
        field.setSingleLine(true); field.setHint("Fine-grained access token");
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO); field.setSaveEnabled(false);
        LinearLayout wrap = column(); pad(wrap, 24, 10, 24, 0); wrap.addView(field);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Release access")
            .setMessage("Use a fine-grained GitHub token limited to Task-Handler with Contents: Read-only. It is encrypted on this device.")
            .setView(wrap).setNegativeButton("Cancel", null).setPositiveButton("Connect", null);
        if (prefs.contains("access")) b.setNeutralButton("Disconnect", (d,w) -> UpdateJob.disconnect(this));
        AlertDialog dialog = b.create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String token = field.getText().toString().trim();
            if (token.isEmpty() || token.matches(".*\\s.*")) { field.setError("Enter a GitHub access token."); return; }
            try {
                Access.save(this, token); field.setText(""); dialog.dismiss(); UpdateJob.schedule(this); check();
            } catch (Exception e) { field.setError("Could not save access in the Android Keystore."); }
        }));
        dialog.show();
    }

    private void autoInstall() {
        int ready = prefs.getInt("ready", 0);
        if (visible && !getSystemService(KeyguardManager.class).isKeyguardLocked() && !installing && ready > version && prefs.getInt("approved", 0) == ready) install(ready);
    }

    private void install(int code) {
        if (installing) return;
        installing = true;
        try {
            File apk = ReleaseClient.apk(this, code);
            ReleaseClient.verify(this, apk, code);
            if (!getPackageManager().canRequestPackageInstalls()) {
                prefs.edit().remove("approved").apply();
                new AlertDialog.Builder(this).setTitle("Allow this update source")
                    .setMessage("Allow Task Handler to install apps in Android settings, then return to finish this update.")
                    .setNegativeButton("Later", null).setPositiveButton("Open settings", (d,w) -> {
                        try { startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())), 8); }
                        catch (ActivityNotFoundException e) { message("Android settings", "Enable Install unknown apps for Task Handler in Settings."); }
                    }).show();
                return;
            }
            prefs.edit().remove("approved").apply();
            Uri uri = Uri.parse("content://" + getPackageName() + ".updates/" + apk.getName());
            Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
        } catch (ReleaseClient.Rejected e) {
            prefs.edit().remove("approved").remove("ready").putString("status", e.getMessage()).apply();
        } catch (Exception e) {
            prefs.edit().remove("approved").putString("status", "Android could not start the package installer.").apply();
        } finally { installing = false; }
    }

    @Override public void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 8 && getPackageManager().canRequestPackageInstalls()) {
            int ready = prefs.getInt("ready", 0); if (ready > version) install(ready);
        }
    }

    static Intent photosLink(String page) {
        Uri link = Uri.parse("https://photos.google.com/link/").buildUpon().appendPath(page).build();
        return new Intent(Intent.ACTION_VIEW, link)
            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(PHOTOS);
    }

    private boolean cleanupAccess() {
        android.view.accessibility.AccessibilityManager manager = getSystemService(android.view.accessibility.AccessibilityManager.class);
        for (android.accessibilityservice.AccessibilityServiceInfo service : manager.getEnabledAccessibilityServiceList(
                android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            android.content.pm.ServiceInfo info = service.getResolveInfo().serviceInfo;
            if (getPackageName().equals(info.packageName) && CleanupService.class.getName().equals(info.name)) return true;
        }
        return false;
    }

    private void cleanupSettings() {
        boolean enabled = CleanupService.optedIn(this);
        boolean access = cleanupAccess();
        AlertDialog.Builder prompt = new AlertDialog.Builder(this).setTitle("Automatic cleanup").setNegativeButton("Close", null);
        if (enabled) prompt.setNeutralButton("Turn off", (dialog, which) -> CleanupService.enable(this, false));
        if (enabled && access) {
            prompt.setMessage(CleanupService.status(this) + "\n\nA daily check opens Photos when the phone is unlocked and at Home. Run now starts a check immediately.")
                .setPositiveButton("Run now", (dialog, which) -> CleanupService.runNow(this));
        } else {
            prompt.setMessage("Once a day, Task Handler can open ReVanced Photos after your phone is unlocked and at Home. It reads the cleanup screen and presses Free up space when Photos says the batch is backed up. This removes local copies without asking you about each file. Android may show its own permission prompt.\n\nEnable Task Handler photo automation in Android Accessibility settings. You can turn it off here at any time.")
                .setPositiveButton(enabled ? "Open settings" : "Enable", (dialog, which) -> {
                    CleanupService.enable(this, true);
                    if (!access) {
                        try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                        catch (ActivityNotFoundException e) { message("Accessibility settings", "Open Android Settings → Accessibility → Task Handler photo automation."); }
                    }
                });
        }
        prompt.show();
    }

    private void openPhotosLink(String page, String title, String fallback) {
        try {
            startActivity(photosLink(page));
        } catch (ActivityNotFoundException | SecurityException e) {
            if (photos() == null) {
                openPhotos();
                return;
            }
            new AlertDialog.Builder(this).setTitle(title).setMessage(fallback).setNegativeButton("Close", null)
                .setPositiveButton("Open Photos", (d,w) -> openPhotos()).show();
        }
    }
    private void message(String title, String body) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("Close", null).show();
    }
    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private LinearLayout panel(int color, int radius) {
        LinearLayout box = column(); box.setBackground(shape(color, radius)); pad(box, 20, 22, 20, 22); return box;
    }
    private void section(LinearLayout parent, String title, String body, Runnable tap) {
        LinearLayout row = column(); parent.addView(row); add(row, label(title, 17, INK, true), 0); add(row, label(body, 14, MUTED, false), 8);
        if (tap != null) { row.setFocusable(true); row.setOnClickListener(v -> tap.run()); }
    }
    private void divider(LinearLayout p) {
        View v = new View(this); v.setBackgroundColor(0xffdde6df);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, dp(1)); l.setMargins(0, dp(22), 0, dp(22)); p.addView(v, l);
    }
    private TextView label(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(value); t.setTextColor(color); t.setTextSize(size);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL)); return t;
    }
    private Button button(String name, int color, int text, Runnable tap) {
        Button b = new Button(this); b.setText(name); b.setAllCaps(false); b.setTextSize(15); b.setTextColor(text);
        b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48)); b.setStateListAnimator(null); pad(b, 16, 0, 16, 0);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x20335748), shape(color, 24), null));
        b.setOnClickListener(v -> tap.run()); return b;
    }
    private GradientDrawable shape(int c, int r) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(dp(r)); return g; }
    private void add(LinearLayout p, View v, int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2); l.topMargin = dp(top); p.addView(v, l);
    }
    private void pad(View v, int a, int b, int c, int d) { v.setPadding(dp(a), dp(b), dp(c), dp(d)); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
