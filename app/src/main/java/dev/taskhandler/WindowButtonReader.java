package dev.taskhandler;

import android.accessibilityservice.AccessibilityService;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.os.*;
import android.view.accessibility.*;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.Executor;

/** Reads only the verified Photos window. Never saves or transmits pixels. Android 14+. */
final class WindowButtonReader {
    interface Result { void read(Point point,String detail); }
    private static final Executor worker=Executors.newSingleThreadExecutor();
    private static final Handler main=new Handler(Looper.getMainLooper());
    static void find(CleanupService service,int id,Rect window,Rect cancel,String upload,String cancelText,Locale locale,Result done) {
        try {
            service.takeScreenshotOfWindow(id,worker,new AccessibilityService.TakeScreenshotCallback() {
                @Override public void onFailure(int error) { main.post(() -> done.read(null,"Android declined the Photos window image ("+error+").")); }
                @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    String status="The window image and accessibility bounds did not align.";
                    Point point=null; Bitmap wrapped=null,strip=null,copy=null;
                    try (HardwareBuffer buffer=result.getHardwareBuffer()) {
                        wrapped=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
                        if (wrapped!=null && wrapped.getWidth()==window.width() && wrapped.getHeight()==window.height() &&
                                window.contains(cancel) && cancel.height()>0 && cancel.height()<=window.height()/4) {
                            strip=Bitmap.createBitmap(wrapped,0,cancel.top-window.top,window.width(),cancel.height());
                            copy=strip.copy(Bitmap.Config.ARGB_8888,false);
                            Rect anchor=new Rect(cancel); anchor.offset(-window.left,-cancel.top);
                            status="The Upload label could not be distinguished in the button row.";
                            point=VisualButton.locate(copy,anchor,upload,cancelText,locale);
                            if (point!=null) point.offset(window.left,cancel.top);
                        }
                    } catch (RuntimeException unavailable) { point=null; }
                    finally {
                        if (copy!=null) copy.recycle();
                        if (strip!=null && strip!=wrapped) strip.recycle();
                        if (wrapped!=null) wrapped.recycle();
                    }
                    Point located=point; String detail=status; main.post(() -> done.read(located,detail));
                }
            });
        } catch (SecurityException | IllegalStateException unavailable) { main.post(() -> done.read(null,"The accessibility service cannot read this window.")); }
    }
    static boolean unobscured(CleanupService service,int id,Point p) {
        boolean seen=false;
        for (AccessibilityWindowInfo w:service.getWindows()) {
            if (w.getId()==id) { seen=w.isActive() && w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION; break; }
            Region region=new Region(); w.getRegionInScreen(region);
            if (region.contains(p.x,p.y)) return false;
        }
        return seen;
    }
}
