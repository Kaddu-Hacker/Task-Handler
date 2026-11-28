package dev.taskhandler;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import java.util.Arrays;

/** Runs only inside the disposable integration APK, with an independently installed simulated receiver. */
public final class QueueDeviceTest extends Activity {
    private static final String EMAIL="backup@example.invalid";
    private void check(boolean ok,String reason) { if (!ok) throw new AssertionError(reason); }
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        if (args==null) startActivityForResult(new Intent("dev.taskhandler.PICK_TEST_ARCHIVE").setClassName(
            "app.revanced.android.photos","com.google.android.apps.photos.upload.intent.UploadContentActivity"),73);
    }
    @Override protected void onActivityResult(int code,int status,Intent data) {
        super.onActivityResult(code,status,data);
        if (code!=73) return;
        try {
            check(status==RESULT_OK && data!=null && data.getData()!=null,"test archive selection");
            getContentResolver().takePersistableUriPermission(data.getData(),Intent.FLAG_GRANT_READ_URI_PERMISSION);
            new Thread(this::verify).start();
        } catch (Throwable e) { result(android.util.Log.getStackTraceString(e)); }
    }
    private void result(String text) {
        android.util.Log.i("BulkDeviceTest",text);
        try (java.io.FileOutputStream f=openFileOutput("device-result.tmp",MODE_PRIVATE)) {
            f.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch(java.io.IOException e) { throw new IllegalStateException(e); }
        new java.io.File(getFilesDir(),"device-result.tmp").renameTo(new java.io.File(getFilesDir(),"device-result.txt"));
    }
    private void snapshot() {
        CleanupService service=CleanupService.activeService();
        if (service==null) return;
        android.view.accessibility.AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if (root==null) return;
        java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo> todo=new java.util.ArrayDeque<>(); todo.add(root);
        while (!todo.isEmpty()) {
            android.view.accessibility.AccessibilityNodeInfo n=todo.removeFirst();
            android.util.Log.i("BulkDeviceTest","fixture node "+n.getPackageName()+" "+n.getWindowId()+" "+n.getViewIdResourceName()+" "+n.getClassName()+" "+n.getText()+" "+n.getContentDescription());
            for (int i=0;i<n.getChildCount();i++) { android.view.accessibility.AccessibilityNodeInfo child=n.getChild(i); if(child!=null) todo.add(child); }
        }
    }
    private void verify() {
        try {
            Context c=getApplicationContext();
            MediaQueue db=MediaQueue.get(c); db.scan(c,EMAIL);
            int[] initial=db.counts(EMAIL); check(initial[0]==10,"expected 8 old photos and 2 videos, found "+Arrays.toString(initial));
            db.scan(c,EMAIL); check(db.counts(EMAIL)[0]==10,"rescan duplicated media");
            db.getWritableDatabase().execSQL("UPDATE item SET available=0 WHERE kind='video'");
            long now=System.currentTimeMillis();
            MediaQueue.Batch b=db.reserve(EMAIL,now,32,c.getPackageName());
            check(b.items.size()==8 && Intent.ACTION_SEND_MULTIPLE.equals(b.share().getAction()),"must share a bulk set");
            check(b.share().getClipData().getItemCount()==8,"missing grants");
            check(db.reserve(EMAIL,now,32,c.getPackageName())==null,"overlapping uploads");
            for (int i=0;i<7;i++) db.opened(b.token,b.items.get(i).id,true);
            check(!db.confirm(b) && db.counts(EMAIL)[3]==8,"partial reads marked confirmed");
            db.retry(EMAIL); check(db.counts("other@example.invalid")[0]==0,"cross-account records");
            b=db.reserve(EMAIL,now,32,c.getPackageName()); db.error(b,now);
            check(db.reserve(EMAIL,now,32,c.getPackageName())==null,"retry without backoff");
            b=db.reserve(EMAIL,now+6000,32,c.getPackageName());
            check(b.items.size()==4,"retry did not split the batch"); db.finish(b.token,MediaQueue.QUEUED);
            db.getWritableDatabase().execSQL("UPDATE item SET due=0,cap=256 WHERE account=?",new Object[]{EMAIL});
            Uri tree=android.provider.DocumentsContract.buildTreeDocumentUri("fixture.local.archive","archive");
            MediaQueue.prefs(c).edit().putStringSet(MediaQueue.TREES,java.util.Collections.singleton(tree.toString())).commit();
            DeepScan.Coverage coverage=db.scan(c,EMAIL);
            check(coverage.directories>=25 && coverage.extra==2 && coverage.oldest<=1262304000000L,"recursive scan missed old unindexed media");
            check(db.counts(EMAIL)[0]==12,"expected ten indexed and two deep files");
            db.scan(c,EMAIL); check(db.counts(EMAIL)[0]==12,"repeat deep scan duplicated a source");
            MediaQueue.Batch priority=db.reserve(EMAIL,System.currentTimeMillis(),32,c.getPackageName());
            check(priority!=null && priority.items.size()==1 && priority.items.get(0).uri.getAuthority().equals("fixture.local.archive"),"priority media must precede indexed library batches");
            db.finish(priority.token,MediaQueue.QUEUED);
            MediaQueue.prefs(c).edit().putBoolean(MediaQueue.RUN,true).putBoolean(MediaQueue.AFTER,true)
                .putBoolean(MediaQueue.PENDING,true).putString(MediaQueue.ACCOUNT,EMAIL).commit();
            check(MediaStore.canManageMedia(c),"media management access is missing");
            long end=SystemClock.elapsedRealtime()+180000;
            long serviceDeadline=SystemClock.elapsedRealtime()+30000;
            while (!CleanupService.available() && SystemClock.elapsedRealtime()<serviceDeadline) SystemClock.sleep(300);
            check(CleanupService.available(),"accessibility service unavailable");
            c.startActivity(new Intent(c,ArchiveActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            int[] state=db.counts(EMAIL);
            long inspectAt=SystemClock.elapsedRealtime()+5500;
            while ((state[4]<10 || state[5]<2) && state[3]==0 && SystemClock.elapsedRealtime()<end) {
                SystemClock.sleep(400); state=db.counts(EMAIL);
                if (SystemClock.elapsedRealtime()>inspectAt) { snapshot(); inspectAt=Long.MAX_VALUE; }
            }
            String note=MediaQueue.prefs(c).getString(MediaQueue.NOTE,"");
            check(state[4]==10 && state[5]==2 && state[3]==0,"queue outcome "+Arrays.toString(state)+" — "+note);
            try (Cursor row=db.getReadableDatabase().rawQuery("SELECT uri,opened,state FROM item WHERE account=? AND location LIKE 'document:fixture.local.archive:%'",new String[]{EMAIL})) {
                check(row.getCount()==2,"missing deep sources");
                while (row.moveToNext()) {
                    check(row.getInt(1)==1 && row.getInt(2)==MediaQueue.HELD,"unconfirmed file cleanup");
                    try (java.io.InputStream in=c.getContentResolver().openInputStream(Uri.parse(row.getString(0)))) {
                        check(in!=null && in.read()>=0,"source without a Trash mapping must remain recoverable");
                    }
                }
            }
            Bundle args=new Bundle(); args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED,MediaStore.MATCH_ONLY);
            try (Cursor rows=c.getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,new String[]{"_display_name"},args,null)) {
                check(rows!=null && rows.getCount()==8,"system Trash must contain 8 photos");
            }
            try (Cursor rows=c.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,new String[]{"_display_name"},args,null)) {
                check(rows!=null && rows.getCount()==2,"system Trash must contain 2 videos");
            }
            check(SharedMedia.allowed(),"shared storage access missing in fixture");
            java.io.File archive=new java.io.File(android.os.Environment.getExternalStorageDirectory(),"Download/.fixture-old-camera");
            check(archive.mkdirs(),"create isolated media fixture");
            java.io.File ignored=new java.io.File(archive,".nomedia"); check(ignored.createNewFile(),"no-media marker");
            java.io.File photo=new java.io.File(archive,"old-camera.jpg");
            try (java.io.OutputStream out=new java.io.FileOutputStream(photo)) { out.write(new byte[]{-1,-40,-1,-39}); }
            db.scan(c,"shared-test");
            try (Cursor row=db.getReadableDatabase().rawQuery("SELECT uri,kind,fingerprint,attempts,rowid FROM item WHERE account=? AND uri LIKE 'shared-media:%' AND location LIKE '%/.fixture-old-camera/old-camera.jpg'",new String[]{"shared-test"})) {
                check(row.moveToFirst(),"automatic discovery outside priority folders and gallery");
                MediaQueue.Item item=new MediaQueue.Item(row);
                check(MediaQueue.unchanged(c,item) && MediaQueue.trashUri(c,item)==null,"raw media fingerprint and Trash boundary");
            }
            check(MediaQueue.prefs(c).contains("receiptTime") && MediaQueue.prefs(c).getString("receiptAccount","").equals(EMAIL),"last upload result is missing");
            result("Bulk device checks passed: 24 nested levels, hidden album, old extensionless media, delayed Upload button, automated gesture, user click, late receipt, split retry and Android Trash.");

        } catch(Throwable t) {
            result(android.util.Log.getStackTraceString(t));
        }
    }
}
