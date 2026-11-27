package dev.taskhandler;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import java.io.FileNotFoundException;
import java.util.List;

/** Transient, read-only URI grants. Each grant belongs to one member of the current Photos share. */
public final class ShareProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    private boolean photosCaller() {
        try { return Binder.getCallingUid() == getContext().getPackageManager().getPackageUid(CleanupService.PHOTOS,0); }
        catch (PackageManager.NameNotFoundException missing) { return false; }
    }
    private Uri source(Uri uri) {
        List<String> path = uri.getPathSegments();
        if (path.size()!=2 || !path.get(1).matches("[0-9]{1,19}")) return null;
        return MediaQueue.get(getContext()).source(path.get(0),Long.parseLong(path.get(1)));
    }
    @Override public String getType(Uri uri) {
        long identity=Binder.clearCallingIdentity();
        try { Uri source=source(uri); return source==null ? null : getContext().getContentResolver().getType(source); }
        finally { Binder.restoreCallingIdentity(identity); }
    }
    @Override public Cursor query(Uri uri,String[] fields,String selection,String[] args,String order) {
        if (!photosCaller()) throw new SecurityException("Photos only");
        long identity=Binder.clearCallingIdentity();
        try {
            Uri source=source(uri);
            if (source==null) return null;
            // Only the one bound URI can be queried. Do not forward a caller-controlled selection.
            return getContext().getContentResolver().query(source,fields,null,null,null);
        } finally { Binder.restoreCallingIdentity(identity); }
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if (!"r".equals(mode) || !photosCaller()) throw new SecurityException("Photos read access only");
        long identity=Binder.clearCallingIdentity();
        try {
            Uri source=source(uri);
            if (source==null) throw new FileNotFoundException("Share expired");
            ParcelFileDescriptor fd=getContext().getContentResolver().openFileDescriptor(source,"r");
            if (fd==null) throw new FileNotFoundException("Source unavailable");
            List<String> path=uri.getPathSegments();
            MediaQueue.get(getContext()).opened(path.get(0),Long.parseLong(path.get(1)));
            return fd;
        } finally { Binder.restoreCallingIdentity(identity); }
    }
    @Override public Uri insert(Uri uri,ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri,String selection,String[] args) { throw new UnsupportedOperationException(); }
}
