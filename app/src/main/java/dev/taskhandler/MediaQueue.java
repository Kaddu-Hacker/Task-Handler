package dev.taskhandler;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.*;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import java.util.*;
import java.util.concurrent.*;

/** Durable inventory and receipts, scoped to one account and one exact set of source files. */
final class MediaQueue extends SQLiteOpenHelper {
    static final int QUEUED = 0, ACTIVE = 1, REPORTED = 2, REVIEW = 3, TRASHED = 4, HELD = 5, TRASHING = 6, DELETED = 7;
    static final String RUN = "archiveOn", ACCOUNT = "archiveAccount", AFTER = "archiveCleanup", PERMANENT = "deleteConfirmed",
        NOTE = "archiveNote", PENDING = "archivePending", SCANNED = "archiveScanned", TREES = "archiveTrees";
    static final long INTERVAL = TimeUnit.HOURS.toMillis(6);
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static MediaQueue instance;

    static synchronized MediaQueue get(Context c) {
        if (instance == null) instance = new MediaQueue(c.getApplicationContext());
        return instance;
    }

    private MediaQueue(Context c) { super(c, "device-media.db", null, 3); setWriteAheadLoggingEnabled(true); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE item(account TEXT NOT NULL,uri TEXT NOT NULL,fingerprint TEXT NOT NULL," +
            "priority INTEGER NOT NULL DEFAULT 0,taken INTEGER NOT NULL,kind TEXT NOT NULL,location TEXT,available INTEGER NOT NULL," +
            "permanent_ok INTEGER NOT NULL DEFAULT 0,state INTEGER NOT NULL,batch TEXT,opened INTEGER NOT NULL DEFAULT 0,cap INTEGER NOT NULL DEFAULT 256,attempts INTEGER NOT NULL DEFAULT 0,due INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(account,uri))");
        db.execSQL("CREATE INDEX todo ON item(account,available,state,taken)");
        db.execSQL("CREATE INDEX location ON item(account,available,location)");
        db.execSQL("CREATE INDEX batch_items ON item(batch)");
    }
    @Override public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        // This singleton opens once per process. An interrupted external upload has an unknown outcome.
        if (!db.isReadOnly()) {
            db.execSQL("UPDATE item SET state=3,batch=NULL WHERE state=1");
            db.execSQL("UPDATE item SET state=5,batch=NULL WHERE state=6");
        }
    }
    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        if (from<2) db.execSQL("ALTER TABLE item ADD COLUMN priority INTEGER NOT NULL DEFAULT 0");
        if (from<3) db.execSQL("ALTER TABLE item ADD COLUMN permanent_ok INTEGER NOT NULL DEFAULT 0");
    }

    static SharedPreferences prefs(Context c) { return CleanupService.prefs(c); }
    static boolean running(Context c) { return prefs(c).getBoolean(RUN, false); }
    static String account(Context c) { return prefs(c).getString(ACCOUNT, ""); }
    static boolean granted(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }
    static boolean full(Context c) {
        if (Build.VERSION.SDK_INT < 33) return granted(c, Manifest.permission.READ_EXTERNAL_STORAGE);
        return granted(c, Manifest.permission.READ_MEDIA_IMAGES) && granted(c, Manifest.permission.READ_MEDIA_VIDEO);
    }
    static boolean partial(Context c) {
        return Build.VERSION.SDK_INT >= 34 && granted(c, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    }
    static boolean readable(Context c) {
        return full(c) || partial(c) || (Build.VERSION.SDK_INT >= 33 &&
            (granted(c, Manifest.permission.READ_MEDIA_IMAGES) || granted(c, Manifest.permission.READ_MEDIA_VIDEO)));
    }

    static String[] permissions() {
        if (Build.VERSION.SDK_INT >= 34) return new String[]{Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION};
        if (Build.VERSION.SDK_INT >= 33) return new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION};
        if (Build.VERSION.SDK_INT>=29) return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,Manifest.permission.ACCESS_MEDIA_LOCATION};
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    private static final String UPDATE_ITEM = "UPDATE item SET state=CASE WHEN state IN (4,7) THEN 3 WHEN fingerprint=? THEN state WHEN state IN (1,6) THEN 3 ELSE 0 END," +
        "batch=CASE WHEN fingerprint=? THEN batch ELSE NULL END,attempts=CASE WHEN fingerprint=?1 THEN attempts ELSE 0 END,due=CASE WHEN fingerprint=?1 THEN due ELSE 0 END,fingerprint=?,taken=?,kind=?,location=?,available=1 WHERE account=? AND uri=?";
    private static final String INSERT_ITEM = "INSERT INTO item(fingerprint,taken,kind,location,account,uri,available,state) VALUES(?,?,?,?,?,?,1,0)";

    private static void seen(SQLiteStatement update, SQLiteStatement insert, String acct, Uri uri, String fp,
                             long taken, String kind, String location) {
        String link = uri.toString();
        update.bindString(1,fp); update.bindString(2,fp); update.bindString(3,fp); update.bindLong(4,taken);
        update.bindString(5,kind); update.bindString(6,location); update.bindString(7,acct); update.bindString(8,link);
        if (update.executeUpdateDelete() == 0) {
            insert.bindString(1,fp); insert.bindLong(2,taken); insert.bindString(3,kind); insert.bindString(4,location);
            insert.bindString(5,acct); insert.bindString(6,link); insert.executeInsert();
        }
    }

    // Clear and rebuild visibility atomically. An interrupted scan keeps the previous complete inventory.
    DeepScan.Coverage scan(Context c, String acct) throws Exception {
        SQLiteDatabase db = getWritableDatabase();
        DeepScan.Coverage coverage=new DeepScan.Coverage();
        db.beginTransactionNonExclusive();
        try (SQLiteStatement update = db.compileStatement(UPDATE_ITEM); SQLiteStatement insert = db.compileStatement(INSERT_ITEM)) {
            db.execSQL("UPDATE item SET available=0,priority=0 WHERE account=?", new Object[]{acct});
            db.execSQL("CREATE TEMP TABLE IF NOT EXISTS priority_source(location TEXT PRIMARY KEY, uri TEXT, fp TEXT, taken INTEGER, kind TEXT)");
            db.execSQL("DELETE FROM priority_source");
            List<String> grants=new ArrayList<>(prefs(c).getStringSet(TREES,Collections.emptySet()));
            Collections.sort(grants);
            coverage.progress.phase("Searching priority folders",-1);
            for (String grant:grants) {
                try { scanFolder(c,db,acct,Uri.parse(grant),update,insert,coverage); }
                catch (SecurityException | IllegalArgumentException missing) { coverage.unavailable++; }
            }
            Set<String> volumes = Build.VERSION.SDK_INT >= 29 ? MediaStore.getExternalVolumeNames(c) : Collections.singleton("external");
            for (String volume : volumes) {
                if (!readable(c) && !SharedMedia.allowed()) break;
                coverage.volumes++;
                String version;
                try { version=Build.VERSION.SDK_INT>=30 ? MediaStore.getVersion(c,volume) : MediaStore.getVersion(c); }
                catch (SecurityException | IllegalArgumentException unmounted) { coverage.unavailable++; continue; }
                boolean images=SharedMedia.allowed() || Build.VERSION.SDK_INT<33 || partial(c) || granted(c,Manifest.permission.READ_MEDIA_IMAGES);
                boolean videos=SharedMedia.allowed() || Build.VERSION.SDK_INT<33 || partial(c) || granted(c,Manifest.permission.READ_MEDIA_VIDEO);
                for (String kind:new String[]{"image","video"}) {
                    if (("image".equals(kind) && !images) || ("video".equals(kind) && !videos)) continue;
                    try { scanKind(c,acct,volume,version,kind,update,insert,coverage); }
                    catch (SecurityException | IllegalArgumentException | java.io.IOException inaccessible) { coverage.unavailable++; }
                }
                try { scanOtherMedia(c,db,acct,volume,version,images,videos,update,insert,coverage); }
                catch (SecurityException | IllegalArgumentException unavailable) { coverage.unavailable++; }
            }
            coverage.progress.phase("Matching priority files",-1);
            try (Cursor rows=db.rawQuery("SELECT location,uri,fp,taken,kind FROM priority_source",null)) {
                while (rows.moveToNext()) {
                    String location=rows.getString(0);
                    if (!listed(db,acct,location)) {
                        seen(update,insert,acct,Uri.parse(rows.getString(1)),rows.getString(2),rows.getLong(3),rows.getString(4),location);
                        coverage.extra++;
                    }
                }
            }
            db.execSQL("UPDATE item SET priority=1 WHERE account=? AND available=1 AND location IN (SELECT location FROM priority_source)",new Object[]{acct});
            SharedMedia.walk(c,coverage,(uri,location,file,mime) -> {
                if (!listed(db,acct,location)) {
                    seen(update,insert,acct,uri,SharedMedia.fingerprint(file),file.lastModified(),mime.startsWith("image/")?"image":"video",location);
                    coverage.extra++;
                }
            });
            try (Cursor oldest=db.rawQuery("SELECT MIN(taken) FROM item WHERE account=? AND available=1 AND taken>0",new String[]{acct})) {
                if (oldest.moveToFirst()) coverage.oldest=oldest.getLong(0);
            }
            db.setTransactionSuccessful();
        } finally { try { db.endTransaction(); } finally { ScanProgress.latest=null; } }
        return coverage;
    }

    private static void scanKind(Context c, String acct, String volume, String version, String kind,
                                 SQLiteStatement update, SQLiteStatement insert,DeepScan.Coverage report) throws Exception {
        Uri collection = kind.equals("image") ? MediaStore.Images.Media.getContentUri(volume) : MediaStore.Video.Media.getContentUri(volume);
        String filter = "_size>0";
        if (Build.VERSION.SDK_INT >= 29) filter += " AND is_pending=0";
        if (Build.VERSION.SDK_INT >= 30) filter += " AND is_trashed=0";
        try (Cursor row = c.getContentResolver().query(collection, columns(), filter, null, null)) {
            if (row == null) throw new java.io.IOException("Media index unavailable");
            report.progress.phase(kind.equals("image")?"Scanning photos":"Scanning videos",row.getCount());
            while (row.moveToNext()) {
                report.progress.entry();
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                long taken = row.getLong(2);
                if (taken <= 0) taken = 1000L * (row.getLong(3) > 0 ? row.getLong(3) : row.getLong(4));
                String location = Build.VERSION.SDK_INT >= 29 ? volume + ":" + row.getString(6) + row.getString(5) : "";
                seen(update, insert, acct, ContentUris.withAppendedId(collection, row.getLong(0)),
                    fingerprint(row, version), taken, kind, location);
            }
        }
    }

    private static String[] columns() {
        List<String> columns = new ArrayList<>(Arrays.asList("_id", "_size", "datetaken", "date_modified", "date_added", "_display_name"));
        if (Build.VERSION.SDK_INT >= 29) columns.add("relative_path");
        if (Build.VERSION.SDK_INT >= 30) { columns.add("generation_added"); columns.add("generation_modified"); }
        return columns.toArray(new String[0]);
    }

    private static String fingerprint(Cursor row, String version) {
        String fp = version + "/" + row.getLong(1) + "/" + row.getLong(3) + "/" + row.getString(5);
        if (Build.VERSION.SDK_INT >= 30) fp += "/" + row.getLong(7) + "/" + row.getLong(8);
        return fp;
    }

    static boolean unchanged(Context c, Item item) {
        try {
            if (SharedMedia.SCHEME.equals(item.uri.getScheme())) {
                java.io.File file=SharedMedia.resolve(c,item.uri);
                return file!=null && item.fingerprint.equals(SharedMedia.fingerprint(file));
            }
            if ("media".equals(item.uri.getAuthority())) {
                String volume = Build.VERSION.SDK_INT >= 29 ? MediaStore.getVolumeName(item.uri) : "external";
                String version = Build.VERSION.SDK_INT >= 30 ? MediaStore.getVersion(c,volume) : MediaStore.getVersion(c);
                try (Cursor row = c.getContentResolver().query(item.uri, columns(), null, null, null)) {
                    return row != null && row.moveToFirst() && item.fingerprint.equals(fingerprint(row,version));
                }
            }
            try (Cursor row = c.getContentResolver().query(item.uri, new String[]{"_size","last_modified","_display_name"},null,null,null)) {
                return row != null && row.moveToFirst() && item.fingerprint.equals(row.getLong(0)+"/"+row.getLong(1)+"/"+row.getString(2));
            }
        } catch (RuntimeException unavailable) { return false; }
    }

    private static boolean listed(SQLiteDatabase db,String account,String location) {
        if (location.isEmpty()) return false;
        try (Cursor match=db.rawQuery("SELECT 1 FROM item WHERE account=? AND available=1 AND location=? LIMIT 1",
                new String[]{account,location})) { return match.moveToFirst(); }
    }
    private static void scanOtherMedia(Context c,SQLiteDatabase db,String acct,String volume,String version,boolean images,
            boolean videos,SQLiteStatement update,SQLiteStatement insert,DeepScan.Coverage report) throws InterruptedException {
        List<String> columns=new ArrayList<>(Arrays.asList(columns())); columns.add("mime_type");
        String filter="_size>0 AND (media_type IS NULL OR media_type NOT IN (1,3)) AND (mime_type LIKE 'image/%' OR mime_type LIKE 'video/%' "+
            "OR ((mime_type IS NULL OR mime_type='application/octet-stream') AND "+
            "(_display_name LIKE '%.heic' OR _display_name LIKE '%.dng' OR _display_name LIKE '%.jpg' OR _display_name LIKE '%.jpeg' OR "+
            "_display_name LIKE '%.png' OR _display_name LIKE '%.mp4' OR _display_name LIKE '%.mov' OR _display_name LIKE '%.mkv')))";
        if (Build.VERSION.SDK_INT>=29) filter+=" AND is_pending=0";
        if (Build.VERSION.SDK_INT>=30) filter+=" AND is_trashed=0";
        Uri collection=MediaStore.Files.getContentUri(volume);
        try (Cursor row=c.getContentResolver().query(collection,columns.toArray(new String[0]),filter,null,null)) {
            if (row==null) { report.unavailable++; return; }
            report.progress.phase("Checking other indexed media",row.getCount());
            while (row.moveToNext()) {
                report.progress.entry();
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                String mime=row.getString(columns.size()-1);
                if (!DeepScan.isMedia(mime)) mime=DeepScan.typeFromName(row.getString(5));
                if (!DeepScan.isMedia(mime)) continue;
                boolean image=mime.startsWith("image/");
                if ((image && !images) || (!image && !videos)) continue;
                String location=Build.VERSION.SDK_INT>=29 ? volume+":"+row.getString(6)+row.getString(5) : "";
                if (listed(db,acct,location)) continue;
                long taken=row.getLong(2);
                if (taken<=0) taken=1000L*(row.getLong(3)>0 ? row.getLong(3) : row.getLong(4));
                seen(update,insert,acct,ContentUris.withAppendedId(collection,row.getLong(0)),fingerprint(row,version),taken,image?"image":"video",location);
                report.extra++;
            }
        }
    }
    private static void scanFolder(Context c,SQLiteDatabase db,String acct,Uri tree,SQLiteStatement update,
                                   SQLiteStatement insert,DeepScan.Coverage report) throws InterruptedException {
        final String[] fields={"document_id","mime_type","_size","last_modified","_display_name"};
        Set<String> visited=new HashSet<>();
        ArrayDeque<String> dirs=new ArrayDeque<>(); dirs.add(DocumentsContract.getTreeDocumentId(tree));
        while (!dirs.isEmpty()) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            String dir=dirs.removeLast(); if (!visited.add(dir)) continue;
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,dir);
            try (Cursor rows=c.getContentResolver().query(children,fields,null,null,null)) {
                if (rows==null) { report.unavailable++; continue; }
                report.directories++; report.progress.folder();
                if (rows.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING,false)) report.unavailable++;
                while (rows.moveToNext()) {
                    String id=rows.getString(0), mime=rows.getString(1), name=rows.getString(4);
                    if (id==null || name==null) continue;
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        if (!DeepScan.excluded(name)) dirs.add(id);
                        continue;
                    }
                    report.progress.entry();
                    if (DeepScan.excluded(name) || (!rows.isNull(2) && rows.getLong(2)==0)) continue;
                    String location="document:"+tree.getAuthority()+":"+id;
                    if ("com.android.externalstorage.documents".equals(tree.getAuthority()) && id.contains(":")) {
                        int split=id.indexOf(':');
                        String volume=id.substring(0,split).toLowerCase(Locale.ROOT);
                        if ("primary".equals(volume)) volume=Build.VERSION.SDK_INT>=29?"external_primary":"external";
                        location=volume+id.substring(split);
                    }
                    if (listed(db,acct,location)) continue;
                    Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,id);
                    mime=DeepScan.type(c,uri,name,mime);
                    if (!DeepScan.isMedia(mime)) continue;
                    String fp=rows.getLong(2)+"/"+rows.getLong(3)+"/"+name;
                    // Re-granting the same document through a different parent keeps a verified receipt.
                    try (Cursor previous=db.rawQuery("SELECT uri,state FROM item WHERE account=? AND location=? AND fingerprint=? AND available=0 LIMIT 1",
                            new String[]{acct,location,fp})) {
                        if (previous.moveToFirst() && previous.getInt(1)!=ACTIVE && previous.getInt(1)!=TRASHING) {
                            Uri old=Uri.parse(previous.getString(0));
                            if (Objects.equals(old.getAuthority(),uri.getAuthority()) && DocumentsContract.isDocumentUri(c,old) &&
                                    id.equals(DocumentsContract.getDocumentId(old)) && !old.equals(uri))
                                db.execSQL("UPDATE OR IGNORE item SET uri=? WHERE account=? AND uri=?",new Object[]{uri.toString(),acct,old.toString()});
                        }
                    }
                    db.execSQL("INSERT OR IGNORE INTO priority_source VALUES(?,?,?,?,?)",new Object[]{location,uri.toString(),fp,rows.getLong(3),mime.startsWith("image/")?"image":"video"});
                }
            } catch (SecurityException | IllegalArgumentException unavailable) { report.unavailable++; }
        }
    }

    static Uri trashUri(Context c,Item item) {
        if (Build.VERSION.SDK_INT<31) return null;
        Uri uri=item.uri;
        if (SharedMedia.SCHEME.equals(uri.getScheme())) return null;
        try {
            if (!"media".equals(uri.getAuthority())) uri=MediaStore.getMediaUri(c,uri);
            if (uri==null || !"media".equals(uri.getAuthority())) return null;
            List<String> path=uri.getPathSegments();
            if (path.size()==4 && ("images".equals(path.get(1)) || "video".equals(path.get(1))) && "media".equals(path.get(2))) return uri;
            try (Cursor row=c.getContentResolver().query(uri,new String[]{"_id","media_type"},null,null,null)) {
                if (row==null || !row.moveToFirst()) return null;
                int kind=row.getInt(1);
                Uri type=kind==1 ? MediaStore.Images.Media.getContentUri(MediaStore.getVolumeName(uri)) :
                    kind==3 ? MediaStore.Video.Media.getContentUri(MediaStore.getVolumeName(uri)) : null;
                return type==null ? null : ContentUris.withAppendedId(type,row.getLong(0));
            }
        } catch (RuntimeException unavailable) { return null; }
    }

    int[] counts(String acct) {
        int[] counts = new int[8];
        try (Cursor rows=getReadableDatabase().rawQuery("SELECT state,COUNT(*) FROM item WHERE account=? AND (available=1 OR state IN (4,7)) GROUP BY state",new String[]{acct})) {
            while(rows.moveToNext()) counts[rows.getInt(0)]=rows.getInt(1);
        }
        return counts;
    }

    static final class Item {
        final String kind, fingerprint;
        final long id;
        final Uri uri;
        final int attempts;
        Item(Cursor row) {
            id = row.getLong(4);
            uri = Uri.parse(row.getString(0));
            kind = row.getString(1);
            fingerprint = row.getString(2);
            attempts = row.getInt(3);
        }
    }

    static final class Batch {
        final String token = UUID.randomUUID().toString();
        final ArrayList<Item> items = new ArrayList<>();
        final String authority, kind;
        Batch(String appId, String kind) { this.authority = appId + ".archive"; this.kind = kind; }
        Uri grant(Item item) { return new Uri.Builder().scheme("content").authority(authority)
            .appendPath(token).appendPath(Long.toString(item.id)).build(); }
        Intent share() {
            ArrayList<Uri> links = new ArrayList<>();
            for (Item item:items) links.add(grant(item));
            boolean single = links.size() == 1;
            String mime = kind + "/*";
            Intent intent = new Intent(single ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
                .setClassName(CleanupService.PHOTOS, ShareSession.SCREEN).setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (single) intent.putExtra(Intent.EXTRA_STREAM,links.get(0));
            else intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM,links);
            ClipData clip = new ClipData("Media",new String[]{mime},new ClipData.Item(links.get(0)));
            for (int n=1;n<links.size();n++) clip.addItem(new ClipData.Item(links.get(n)));
            intent.setClipData(clip);
            return intent;
        }
        int parcelBytes() {
            android.os.Parcel parcel = android.os.Parcel.obtain();
            try { share().writeToParcel(parcel,0); return parcel.dataSize(); } finally { parcel.recycle(); }
        }
    }

    Batch reserve(String account, long now, int preferred, String appId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            try (Cursor active = db.rawQuery("SELECT 1 FROM item WHERE state=1 LIMIT 1", null)) {
                if (active.moveToFirst()) return null;
            }
            String kind;
            int cap,priority;
            try (Cursor first = db.rawQuery("SELECT kind,cap,priority FROM item WHERE account=? AND available=1 AND state=0 " +
                    "AND due<=? ORDER BY priority DESC,taken,uri LIMIT 1",new String[]{account,Long.toString(now)})) {
                if (!first.moveToFirst()) return null;
                kind=first.getString(0); cap=first.getInt(1); priority=first.getInt(2);
            }
            Batch batch = new Batch(appId,kind);
            int limit = Math.max(1,Math.min(cap,preferred));
            try (Cursor rows = db.rawQuery("SELECT uri,kind,fingerprint,attempts,rowid FROM item WHERE account=? AND available=1 " +
                    "AND state=0 AND due<=? AND kind=? AND cap=? AND priority=? ORDER BY taken,uri LIMIT ?",
                    new String[]{account,Long.toString(now),kind,Integer.toString(cap),Integer.toString(priority),Integer.toString(limit)})) {
                while(rows.moveToNext()) batch.items.add(new Item(rows));
            }
            // The binder carries URI grants only. Leave headroom for the enclosing Android transaction.
            while (batch.items.size() > 1 && batch.parcelBytes() > 48*1024)
                batch.items.subList((batch.items.size()+1)/2,batch.items.size()).clear();
            for (Item item:batch.items)
                db.execSQL("UPDATE item SET state=1,batch=?,opened=0 WHERE rowid=?",new Object[]{batch.token,item.id});
            db.setTransactionSuccessful();
            return batch;
        } finally { db.endTransaction(); }
    }

    Uri source(String token, long id) {
        try (Cursor row=getReadableDatabase().rawQuery("SELECT uri FROM item WHERE state=1 AND batch=? AND rowid=?",
                new String[]{token,Long.toString(id)})) { return row.moveToFirst() ? Uri.parse(row.getString(0)) : null; }
    }
    Item activeItem(String token,long id) {
        try (Cursor row=getReadableDatabase().rawQuery("SELECT uri,kind,fingerprint,attempts,rowid FROM item WHERE state=1 AND batch=? AND rowid=?",
                new String[]{token,Long.toString(id)})) { return row.moveToFirst() ? new Item(row) : null; }
    }
    void opened(String token,long id,boolean original) {
        getWritableDatabase().execSQL("UPDATE item SET opened=MAX(opened,?) WHERE state=1 AND batch=? AND rowid=?",new Object[]{original ? 1 : 2,token,id});
    }
    boolean confirm(Batch batch,boolean permanent) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try (Cursor row=db.rawQuery("SELECT COUNT(*),COUNT(CASE WHEN opened>0 THEN 1 END) FROM item WHERE state=1 AND batch=?",new String[]{batch.token})) {
            row.moveToFirst();
            boolean all = row.getInt(0)==batch.items.size() && row.getInt(1)==batch.items.size();
            if (all) db.execSQL("UPDATE item SET state=CASE opened WHEN 1 THEN 2 ELSE 3 END,permanent_ok=?,batch=NULL WHERE state=1 AND batch=?",
                new Object[]{permanent ? 1 : 0,batch.token});
            else finish(batch.token,REVIEW);
            db.setTransactionSuccessful();
            return all;
        } finally { db.endTransaction(); }
    }

    long nextDue(String account) {
        try (Cursor row = getReadableDatabase().rawQuery("SELECT MIN(due) FROM item WHERE account=? AND available=1 AND state=0",
                new String[]{account})) { return row.moveToFirst() && !row.isNull(0) ? row.getLong(0) : Long.MAX_VALUE; }
    }

    List<Item> nextCleanup(String account,boolean permanentOnly) {
        try (Cursor row = getReadableDatabase().rawQuery("SELECT uri,kind,fingerprint,attempts,rowid FROM item WHERE account=? " +
                "AND available=1 AND state=2 "+(permanentOnly ? "AND permanent_ok=1 " : "")+"ORDER BY priority DESC,taken,uri LIMIT 128",new String[]{account})) {
            ArrayList<Item> items = new ArrayList<>();
            while (row.moveToNext()) items.add(new Item(row));
            return items;
        }
    }

    void finish(String token, int state) {
        getWritableDatabase().execSQL("UPDATE item SET state=?,batch=NULL WHERE batch=? AND state=1",new Object[]{state,token});
    }
    void error(Batch batch, long now) {
        int size=batch.items.size();
        if (size > 1) {
            getWritableDatabase().execSQL("UPDATE item SET state=0,cap=?,due=?,batch=NULL WHERE state=1 AND batch=?",
                new Object[]{Math.max(1,size/2),now+5000,batch.token});
        } else {
            int tries=batch.items.get(0).attempts+1;
            getWritableDatabase().execSQL("UPDATE item SET state=?,attempts=?,due=?,batch=NULL WHERE state=1 AND batch=?",
                new Object[]{tries>=3 ? REVIEW : QUEUED,tries,now+(tries==1 ? 5000L : 30000L),batch.token});
        }
    }
    void cleaned(String account, Item item, int outcome) {
        getWritableDatabase().execSQL("UPDATE item SET state=? WHERE account=? AND uri=? AND fingerprint=? AND state=2",
            new Object[]{outcome,account,item.uri.toString(),item.fingerprint});
    }
    void claimTrash(String account, List<Item> items, String token) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            for (Item item:items) db.execSQL("UPDATE item SET state=6,batch=? WHERE account=? AND rowid=? AND state=2 AND fingerprint=?",
                new Object[]{token,account,item.id,item.fingerprint});
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    void finishTrash(String token,int state) {
        getWritableDatabase().execSQL("UPDATE item SET state=?,batch=NULL WHERE state=6 AND batch=?",new Object[]{state,token});
    }
    void retry(String account) {
        getWritableDatabase().execSQL("UPDATE item SET state=CASE state WHEN 3 THEN 0 ELSE 2 END,attempts=0,due=0,cap=256 " +
            "WHERE account=? AND state IN (3,5)",new Object[]{account});
    }
}
