package dev.taskhandler;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import android.webkit.MimeTypeMap;
import java.io.FileInputStream;
import java.util.List;
import java.util.Locale;

/** Read-only discovery in mounted shared storage. Raw source references stay inside the queue. */
final class SharedMedia {
    static final String SCHEME="shared-media";
    interface Visitor { void media(Uri source,String location,File file,String mime); }
    static boolean allowed() { return Build.VERSION.SDK_INT>=30 && Environment.isExternalStorageManager(); }
    private static List<StorageVolume> volumes(Context c) {
        return c.getSystemService(StorageManager.class).getStorageVolumes();
    }
    private static String volumeId(StorageVolume v) {
        String name=v.getMediaStoreVolumeName();
        if (name!=null && !name.isEmpty()) return name.toLowerCase(Locale.ROOT);
        if (v.isPrimary()) return "external_primary";
        if (v.getUuid()!=null) return v.getUuid().toLowerCase(Locale.ROOT);
        File dir=v.getDirectory();
        return dir==null ? "" : "mount-"+Uri.encode(dir.getName());
    }
    private static boolean excluded(String relative) {
        String path=(relative+"/").toLowerCase(Locale.ROOT);
        return path.startsWith("android/data/") || path.startsWith("android/obb/") || path.startsWith("android/sandbox/");
    }
    static File resolve(Context c,Uri source) {
        if (!allowed() || !SCHEME.equals(source.getScheme())) return null;
        String path=source.getPath();
        if (path==null || path.length()<2) return null;
        String relative=path.substring(1);
        if (excluded(relative)) return null;
        for (StorageVolume volume:volumes(c)) {
            if (!volumeId(volume).equals(source.getAuthority()) || volume.getDirectory()==null) continue;
            try {
                File root=volume.getDirectory().getCanonicalFile(), f=new File(root,relative);
                if (f.getAbsolutePath().startsWith(root.getPath()+File.separator) && f.equals(f.getCanonicalFile()) &&
                        f.isFile() && f.canRead() && DeepScan.isMedia(type(f))) return f;
            } catch (IOException | SecurityException ignored) {}
        }
        return null;
    }
    static String type(File f) throws IOException {
        String name=f.getName();
        String mime=DeepScan.typeFromName(name);
        if (DeepScan.isMedia(mime)) return mime;
        int dot=name.lastIndexOf('.');
        if (dot>=0) {
            String known=MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot+1).toLowerCase(Locale.ROOT));
            if (known!=null && !"application/octet-stream".equals(known)) return null;
        }
        try (FileInputStream input=new FileInputStream(f)) { return DeepScan.header(input); }
    }
    static String fingerprint(File f) { return f.length()+"/"+f.lastModified()+"/"+f.getName(); }
    static void walk(Context c,DeepScan.Coverage report,Visitor visitor) throws InterruptedException {
        if (!allowed()) return;
        report.progress.phase("Searching shared folders",-1);
        for (StorageVolume volume:volumes(c)) {
            String id=volumeId(volume);
            if (id.isEmpty() || volume.getDirectory()==null) continue;
            try {
                File root=volume.getDirectory().getCanonicalFile();
                int startDirs=report.directories,startFailures=report.unavailable;
                ArrayDeque<File> pending=new ArrayDeque<>(); pending.add(root);
                while (!pending.isEmpty()) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    File dir=pending.removeLast();
                    File[] entries=dir.listFiles();
                    if (entries==null) { report.unavailable++; continue; }
                    report.directories++; report.progress.folder();
                    for (File f:entries) {
                        String name=f.getName(),rel=f.getPath().substring(root.getPath().length()+1);
                        if (DeepScan.excluded(name) || excluded(rel)) continue;
                        try {
                            if (!f.equals(f.getCanonicalFile())) continue;
                            if (f.isDirectory()) { pending.add(f); continue; }
                            report.progress.entry();
                            if (!f.isFile() || f.length()==0) continue;
                            if (!f.canRead()) { report.unavailable++; continue; }
                            String mime=type(f);
                            if (!DeepScan.isMedia(mime)) continue;
                            Uri source=new Uri.Builder().scheme(SCHEME).authority(id).path("/"+rel).build();
                            visitor.media(source,id+":"+rel,f,mime);
                        } catch (IOException | SecurityException unavailable) { report.unavailable++; }
                    }
                }
                report.roots.add(volume.getDescription(c)+" · "+(report.directories-startDirs)+" folders · "+(report.unavailable-startFailures)+" unreadable");
            } catch (IOException | SecurityException unavailable) {
                report.unavailable++;
                report.roots.add(volume.getDescription(c)+" · unavailable");
            }
        }
    }
}
