package dev.taskhandler;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import java.util.Arrays;

/** Runs only inside the disposable integration APK, with an independently installed simulated receiver. */
public final class QueueDeviceTest extends Instrumentation {
    private static final String EMAIL="backup@example.invalid";
    private void check(boolean ok,String reason) { if (!ok) throw new AssertionError(reason); }
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            Context c=getTargetContext();
            MediaQueue db=MediaQueue.get(c); db.scan(c,EMAIL);
            int[] initial=db.counts(EMAIL); check(initial[0]==8,"expected 8 old photos, found "+Arrays.toString(initial));
            db.scan(c,EMAIL); check(db.counts(EMAIL)[0]==8,"rescan duplicated media");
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
            MediaQueue.prefs(c).edit().putBoolean(MediaQueue.RUN,true).putBoolean(MediaQueue.AFTER,true)
                .putBoolean(MediaQueue.PENDING,true).putString(MediaQueue.ACCOUNT,EMAIL).commit();
            check(MediaStore.canManageMedia(c),"media management access is missing");
            long end=SystemClock.elapsedRealtime()+180000;
            while (!CleanupService.available() && SystemClock.elapsedRealtime()<end) SystemClock.sleep(300);
            check(CleanupService.available(),"accessibility service unavailable");
            c.startActivity(new Intent(c,ArchiveActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            int[] state=db.counts(EMAIL);
            while (state[4]<8 && state[3]+state[5]==0 && SystemClock.elapsedRealtime()<end) {
                SystemClock.sleep(400); state=db.counts(EMAIL);
            }
            String note=MediaQueue.prefs(c).getString(MediaQueue.NOTE,"");
            check(state[4]==8,"queue outcome "+Arrays.toString(state)+" — "+note);
            Bundle args=new Bundle(); args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED,MediaStore.MATCH_ONLY);
            try (Cursor rows=c.getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,new String[]{"_display_name"},args,null)) {
                check(rows!=null && rows.getCount()==8,"system Trash must contain the 8 files");
            }
            result.putString("stream","Bulk device checks passed: historical scan, bulk error, split retry, targeted read grants, completion and Android Trash.");
            finish(Activity.RESULT_OK,result);
        } catch(Throwable t) {
            result.putString("stream",android.util.Log.getStackTraceString(t)); finish(Activity.RESULT_CANCELED,result);
        }
    }
}
