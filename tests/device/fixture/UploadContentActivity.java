package com.google.android.apps.photos.upload.intent;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.view.*;
import android.widget.*;
import app.revanced.android.photos.R;
import java.io.*;
import java.util.*;

public final class UploadContentActivity extends Activity {
    /** Simulates a receiver that continues a transfer after its submission Activity returns. */
    public static final class TransferService extends android.app.Service {
        @Override public void onCreate() {
            super.onCreate();
            android.app.NotificationManager notifications=getSystemService(android.app.NotificationManager.class);
            notifications.createNotificationChannel(new android.app.NotificationChannel("test-transfer","Test transfer",
                android.app.NotificationManager.IMPORTANCE_LOW));
            startForeground(1,new android.app.Notification.Builder(this,"test-transfer")
                .setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("Fixture transfer").build());
        }
        @Override public android.os.IBinder onBind(Intent i) { return null; }
        @Override public int onStartCommand(Intent i,int flags,int startId) { return START_NOT_STICKY; }
    }
    private static final String EMAIL="backup@example.invalid";
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if ("dev.taskhandler.PICK_TEST_ARCHIVE".equals(getIntent().getAction())) {
            Uri tree=android.provider.DocumentsContract.buildTreeDocumentUri("fixture.local.archive","archive");
            Intent result=new Intent().setData(tree).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            result.setClipData(ClipData.newRawUri("Test archive",tree));
            setResult(RESULT_OK,result); finish(); return;
        }
        if ("dev.taskhandler.SEED".equals(getIntent().getAction())) { seed(); finish(); return; }
        boolean multi=Intent.ACTION_SEND_MULTIPLE.equals(getIntent().getAction());
        ArrayList<Uri> uris=multi ? getIntent().getParcelableArrayListExtra(Intent.EXTRA_STREAM) :
            new ArrayList<>(Collections.singletonList(getIntent().getParcelableExtra(Intent.EXTRA_STREAM)));
        LinearLayout layout=new LinearLayout(this); layout.setOrientation(1); layout.setPadding(40,120,40,40);
        TextView heading=new TextView(this); heading.setText(R.string.photos_uploadtoalbum_title); layout.addView(heading);
        TextView count=new TextView(this);
        count.setText(getResources().getQuantityString(R.plurals.photos_uploadtoalbum_upload_media_num_files,uris.size(),uris.size())); layout.addView(count);
        Spinner spinner=new Spinner(this); 
        spinner.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,new String[]{EMAIL}){
            @Override public View getView(int p,View old,ViewGroup group) {
                LinearLayout row=new LinearLayout(UploadContentActivity.this); TextView email=new TextView(UploadContentActivity.this);
                email.setId(R.id.account_email); email.setText(EMAIL); row.addView(email); return row;
            }
        }); layout.addView(spinner);
        boolean first=multi && !getPreferences(0).getBoolean("failed",false);
        boolean early=getPreferences(0).getBoolean("failed",false) && !getPreferences(0).getBoolean("early",false);
        Button button=new Button(this) {
            @Override public boolean performAccessibilityAction(int action,android.os.Bundle args) {
                if (first && action==android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) return false;
                return super.performAccessibilityAction(action,args);
            }
        }; button.setText(R.string.photos_uploadtoalbum_upload); layout.addView(button);
        Button cancel=new Button(this); cancel.setText(android.R.string.cancel); layout.addView(cancel);
        boolean visual=!getPreferences(0).getBoolean("visual",false);
        if (visual) {
            layout.removeView(button); layout.removeView(cancel);
            LinearLayout actions=new LinearLayout(this); layout.addView(actions);
            actions.setGravity(android.view.Gravity.END);
            cancel.setAllCaps(false); cancel.setPadding(0,0,0,0);
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xff435a92); bg.setCornerRadius(25); cancel.setBackground(bg); cancel.setTextColor(-1);
            actions.addView(cancel,140,56);
            View pixels=new View(this) {
                final android.graphics.Paint p=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(android.graphics.Canvas c) {
                    p.setColor(0xff435a92); c.drawRoundRect(0,0,getWidth(),getHeight(),25,25,p);
                    p.setColor(-1); p.setTextSize(23); p.setTextAlign(android.graphics.Paint.Align.CENTER);
                    c.drawText("Upload",getWidth()/2f,getHeight()/2f-(p.ascent()+p.descent())/2,p);
                }
            };
            LinearLayout.LayoutParams pad=new LinearLayout.LayoutParams(140,56); pad.leftMargin=8;
            actions.addView(pixels,pad);
            pixels.setOnClickListener(v -> {
                getPreferences(0).edit().putBoolean("visual",true).commit();
                layout.removeAllViews(); TextView progress=new TextView(this);
                progress.setText(R.string.photos_uploadtoalbum_progress_title); layout.addView(progress);
                new android.os.Handler(getMainLooper()).postDelayed(button::performClick,1700);
            });
        }
        button.setOnClickListener(v -> {
            button.setEnabled(false);
            if (early) { startForegroundService(new Intent(this,TransferService.class)); getPreferences(0).edit().putBoolean("early",true).commit(); finish(); }
            new Thread(() -> {
                boolean success=true, silent=false, inline=false;
                try {
                    if (early) android.os.SystemClock.sleep(9500);
                    Log.i("SimulatedPhotos","Opening "+uris.size()+" test files, delayed="+early);
                    for (Uri uri:uris) {
                        try (android.database.Cursor row=getContentResolver().query(uri,new String[]{"_display_name"},null,null,null);
                             InputStream in=getContentResolver().openInputStream(uri)) {
                            if (row==null || !row.moveToFirst() || in==null) throw new IOException("missing original");
                            silent|="old-camera".equals(row.getString(0));
                            inline|="next-window.mp4".equals(row.getString(0)) || "permanent-fixture.png".equals(row.getString(0));
                            byte[] buffer=new byte[1024]; int n; long size=0;
                            while ((n=in.read(buffer))!=-1) size+=n;
                            if (size==0) throw new IOException("empty original");
                        }
                    }
                    if (first) {
                        if (!multi) throw new AssertionError("First share must be bulk");
                        getPreferences(0).edit().putBoolean("failed",true).commit(); success=false;
                    }
                } catch(Exception e) { Log.e("SimulatedPhotos","read failed",e); success=false; }
                int msg=success ? R.string.photos_uploadtoalbum_upload_complete : R.string.photos_uploadtoalbum_upload_error;
                final boolean noPopup=silent,ownWindow=inline;
                runOnUiThread(() -> {
                    if (noPopup) { finish(); return; }
                    if (ownWindow) {
                        TextView message=new TextView(this);
                        message.setText("Upload Successful!"); message.setGravity(android.view.Gravity.BOTTOM);
                        layout.addView(message,new LinearLayout.LayoutParams(-1,0,1));
                        message.announceForAccessibility("Upload Successful!");
                        new android.os.Handler(getMainLooper()).postDelayed(this::finish,200); return;
                    }
                    Log.i("SimulatedPhotos","Reporting test result: "+getString(msg));
                    Toast.makeText(getApplicationContext(),msg,Toast.LENGTH_SHORT).show();
                    if (early) stopService(new Intent(this,TransferService.class)); else finish();
                });
            }).start();
        });
        if (first || early) {
            button.setEnabled(false);
            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                button.setEnabled(true);
                if (early) button.performClick(); // A person tapping before the service's next poll.
            },first ? 30000 : 1000);
        }
        setContentView(layout);
    }
    private void seed() {
        for (int i=0;i<10;i++) {
            boolean video=i>=8;
            ContentValues values=new ContentValues();
            values.put("_display_name","task-handler-old-"+i+(video ? ".mp4" : ".png")); values.put("mime_type",video ? "video/mp4" : "image/png");
            values.put("datetaken",1325376000000L+i); values.put("relative_path",video ? "Movies/TaskHandlerTest/" : "Pictures/TaskHandlerTest/"); values.put("is_pending",1);
            Uri uri=getContentResolver().insert(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
            try (OutputStream out=getContentResolver().openOutputStream(uri)) {
                if (video) {
                    try (InputStream clip=new android.util.Base64InputStream(getResources().openRawResource(R.raw.test_clip),android.util.Base64.DEFAULT)) {
                        byte[] bytes=new byte[1024]; int n;
                        while ((n=clip.read(bytes))!=-1) out.write(bytes,0,n);
                    }
                } else {
                    android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(2,2,android.graphics.Bitmap.Config.ARGB_8888);
                    b.eraseColor(0xff987602+i); b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out); b.recycle();
                }
            } catch(IOException e) { throw new RuntimeException(e); }
            values.clear(); values.put("is_pending",0); getContentResolver().update(uri,values,null,null);
        }
    }
}
