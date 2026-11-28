package dev.taskhandler;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.content.res.AssetFileDescriptor;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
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
        try {
            Uri source=source(uri); if (source==null) return null;
            if (SharedMedia.SCHEME.equals(source.getScheme())) {
                java.io.File f=SharedMedia.resolve(getContext(),source);
                try { return f==null ? null : SharedMedia.type(f); } catch (java.io.IOException unavailable) { return null; }
            }
            String mime=getContext().getContentResolver().getType(source);
            if (DeepScan.isMedia(mime)) return mime;
            try (Cursor row=getContext().getContentResolver().query(source,new String[]{"_display_name"},null,null,null)) {
                return row!=null && row.moveToFirst() ? DeepScan.type(getContext(),source,row.getString(0),mime) : mime;
            }
        }
        finally { Binder.restoreCallingIdentity(identity); }
    }
    @Override public Cursor query(Uri uri,String[] fields,String selection,String[] args,String order) {
        if (!photosCaller()) throw new SecurityException("Photos only");
        long identity=Binder.clearCallingIdentity();
        try {
            Uri source=source(uri);
            if (source==null) return null;
            if (SharedMedia.SCHEME.equals(source.getScheme())) {
                java.io.File file=SharedMedia.resolve(getContext(),source);
                if (file==null) return null;
                String[] projection=fields==null ? new String[]{"_display_name","_size"} : fields;
                android.database.MatrixCursor cursor=new android.database.MatrixCursor(projection,1);
                android.database.MatrixCursor.RowBuilder row=cursor.newRow();
                for (String field:projection) {
                    if ("_display_name".equals(field)) row.add(file.getName());
                    else if ("_size".equals(field)) row.add(file.length());
                    else if ("mime_type".equals(field)) {
                        try { row.add(SharedMedia.type(file)); } catch (java.io.IOException unavailable) { row.add(null); }
                    }
                    else row.add(null);
                }
                return cursor;
            }
            // Only the one bound URI can be queried. Do not forward a caller-controlled selection.
            return getContext().getContentResolver().query(source,fields,null,null,null);
        } finally { Binder.restoreCallingIdentity(identity); }
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if (!"r".equals(mode) || !photosCaller()) throw new SecurityException("Photos read access only");
        long identity=Binder.clearCallingIdentity();
        try {
            List<String> path=uri.getPathSegments();
            if (path.size()!=2 || !path.get(1).matches("[0-9]{1,18}")) throw new FileNotFoundException("Invalid grant");
            long id=Long.parseLong(path.get(1));
            MediaQueue db=MediaQueue.get(getContext());
            MediaQueue.Item item=db.activeItem(path.get(0),id);
            if (item==null || !MediaQueue.unchanged(getContext(),item)) throw new FileNotFoundException("Original changed or share expired");
            boolean original=true;
            ParcelFileDescriptor fd;
            try { fd=openOriginal(item.uri); }
            catch (SecurityException | UnsupportedOperationException restricted) {
                original=false;
                fd=getContext().getContentResolver().openFileDescriptor(item.uri,"r");
            }
            if (fd==null) throw new FileNotFoundException("Source unavailable");
            db.opened(path.get(0),id,original);
            return fd;
        } finally { Binder.restoreCallingIdentity(identity); }
    }
    private ParcelFileDescriptor openOriginal(Uri source) throws FileNotFoundException {
        if (SharedMedia.SCHEME.equals(source.getScheme())) {
            java.io.File f=SharedMedia.resolve(getContext(),source);
            if (f==null) throw new FileNotFoundException("Shared media unavailable");
            return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
        }
        if (!"media".equals(source.getAuthority()) || Build.VERSION.SDK_INT<29)
            return getContext().getContentResolver().openFileDescriptor(source,"r");
        Uri exact=MediaStore.setRequireOriginal(source);
        if (Build.VERSION.SDK_INT<31) return getContext().getContentResolver().openFileDescriptor(exact,"r");
        Bundle options=new Bundle();
        options.putBoolean(MediaStore.EXTRA_ACCEPT_ORIGINAL_MEDIA_FORMAT,true);
        try (AssetFileDescriptor asset=getContext().getContentResolver().openTypedAssetFileDescriptor(exact,"*/*",options)) {
            if (asset==null || asset.getStartOffset()!=0) throw new FileNotFoundException("Whole original unavailable");
            return ParcelFileDescriptor.dup(asset.getFileDescriptor());
        } catch (java.io.IOException unavailable) { throw new FileNotFoundException("Whole original unavailable"); }
    }
    @Override public Uri insert(Uri uri,ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri,String selection,String[] args) { throw new UnsupportedOperationException(); }
}
