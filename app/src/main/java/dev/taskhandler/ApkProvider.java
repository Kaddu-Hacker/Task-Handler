package dev.taskhandler;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.ArrayList;
import java.util.List;

/** Only the versioned, verified APK named in a temporary Android URI grant can be read. */
public final class ApkProvider extends ContentProvider {
    static final String MIME = "application/vnd.android.package-archive";
    @Override public boolean onCreate() { return true; }

    private File file(Uri uri) {
        List<String> parts = uri.getPathSegments();
        if (parts.size() != 1 || !parts.get(0).matches("update-[1-9][0-9]{0,8}\\.apk")) throw new IllegalArgumentException("Unknown APK");
        return new File(getContext().getFilesDir(), parts.get(0));
    }

    @Override public String getType(Uri uri) { file(uri); return MIME; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read only");
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        File file = file(uri);
        List<String> columns = new ArrayList<>();
        if (projection == null) projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        for (String name : projection)
            if (OpenableColumns.DISPLAY_NAME.equals(name) || OpenableColumns.SIZE.equals(name)) columns.add(name);
        MatrixCursor result = new MatrixCursor(columns.toArray(new String[0]));
        MatrixCursor.RowBuilder row = result.newRow();
        for (String name : columns) row.add(OpenableColumns.SIZE.equals(name) ? file.length() : file.getName());
        return result;
    }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
}
