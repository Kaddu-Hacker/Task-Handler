package com.google.android.apps.photos.upload.intent;

import android.database.*;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import app.revanced.android.photos.R;
import java.io.*;

/** Synthetic SD-card-style tree. Only the archive subtree is granted to the test companion. */
public final class ArchiveDocuments extends DocumentsProvider {
    static final String ROOT="archive",PHOTO="photo",VIDEO="video";
    static String deepest() {
        String path=ROOT;
        for(int i=1;i<=24;i++) path+="/level"+i;
        return path;
    }
    @Override public boolean onCreate() { return true; }
    @Override public Cursor queryRoots(String[] projection) {
        return new MatrixCursor(projection==null ? new String[]{"root_id","document_id","title","flags"} : projection);
    }
    private static MatrixCursor cursor(String[] p) {
        return new MatrixCursor(p==null ? new String[]{"document_id","mime_type","_size","last_modified","_display_name","flags"} : p);
    }
    private void emit(MatrixCursor c,String id) {
        String name=id.substring(id.lastIndexOf('/')+1);
        boolean item=name.equals(PHOTO) || name.equals(VIDEO);
        MatrixCursor.RowBuilder row=c.newRow();
        for(String col:c.getColumnNames()) {
            switch(col) {
                case "document_id": row.add(id); break;
                case "_display_name": row.add(name.equals(PHOTO) ? "2010-camera-original" : name.equals(VIDEO) ? "holiday-2010.MP4" : name.equals("level20") ? ".old-album" : name); break;
                case "mime_type": row.add(item ? "application/octet-stream" : DocumentsContract.Document.MIME_TYPE_DIR); break;
                case "last_modified": row.add(1262304000000L); break;
                case "_size": row.add(item ? sample(name).length() : null); break;
                case "flags": row.add(0); break;
                default: row.add(null);
            }
        }
    }
    @Override public Cursor queryDocument(String id,String[] projection) { MatrixCursor c=cursor(projection); emit(c,id); return c; }
    @Override public Cursor queryChildDocuments(String parent,String[] projection,String order) throws FileNotFoundException {
        MatrixCursor c=cursor(projection);
        if (parent.equals(ROOT+"/offline")) throw new FileNotFoundException("Synthetic offline folder");
        if (parent.equals(deepest())) { emit(c,parent+"/"+PHOTO); emit(c,parent+"/"+VIDEO); return c; }
        if (!parent.equals(ROOT) && !deepest().startsWith(parent+"/")) throw new FileNotFoundException();
        int level=parent.split("/").length;
        emit(c,parent+"/level"+level);
        if (parent.equals(ROOT)) emit(c,ROOT+"/offline");
        return c;
    }
    @Override public boolean isChildDocument(String parent,String doc) { return doc.startsWith(parent+"/"); }
    private synchronized File sample(String name) {
        File file=new File(getContext().getFilesDir(),"sample-"+name);
        if (file.exists()) return file;
        try (OutputStream out=new FileOutputStream(file)) {
            if (name.equals(PHOTO)) {
                android.graphics.Bitmap png=android.graphics.Bitmap.createBitmap(2,2,android.graphics.Bitmap.Config.ARGB_8888);
                png.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out); png.recycle();
            } else try(InputStream in=new android.util.Base64InputStream(getContext().getResources().openRawResource(R.raw.test_clip),android.util.Base64.DEFAULT)) {
                byte[] b=new byte[1024]; int n; while ((n=in.read(b))!=-1) out.write(b,0,n);
            }
            return file;
        } catch(IOException e) { throw new IllegalStateException(e); }
    }
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal) throws FileNotFoundException {
        if (!mode.equals("r") || !(id.equals(deepest()+"/"+PHOTO) || id.equals(deepest()+"/"+VIDEO))) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(sample(id.substring(id.lastIndexOf('/')+1)),ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
