package dev.taskhandler;

import android.content.Context;
import android.net.Uri;
import android.webkit.MimeTypeMap;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/** Media type recognition inside an explicitly granted document tree. */
final class DeepScan {
    static final class Coverage {
        final ScanProgress progress=new ScanProgress();
        int volumes, directories, extra, unavailable;
        final java.util.ArrayList<String> roots=new java.util.ArrayList<>();
        long oldest;
    }
    static boolean excluded(String name) {
        String n=name.toLowerCase(Locale.ROOT);
        return n.equals(".nomedia") || n.equals(".trash") || n.equals(".recyclebin") ||
            n.equals(".trashed") || n.startsWith(".trashed-") || n.startsWith(".pending-") || n.equals("lost.dir");
    }
    static String typeFromName(String name) {
        if (name==null) return null;
        int dot=name.lastIndexOf('.');
        if (dot<0 || dot==name.length()-1) return null;
        String ext=name.substring(dot+1).toLowerCase(Locale.ROOT);
        String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (isMedia(mime)) return mime;
        switch (ext) {
            case "heic": case "heif": case "avif": case "jxl": case "webp": return "image/"+ext;
            case "dng": return "image/x-adobe-dng";
            case "tif": case "tiff": return "image/tiff";
            case "cr2": case "cr3": case "nef": case "arw": case "raf": case "rw2": case "orf": return "image/x-"+ext;
            case "mts": case "m2ts": case "m2t": case "ts": return "video/mp2t";
            case "mkv": return "video/x-matroska";
            case "avi": return "video/x-msvideo";
            case "mov": return "video/quicktime";
            case "m4v": return "video/mp4";
            case "3gp": return "video/3gpp";
            case "3g2": return "video/3gpp2";
            default: return null;
        }
    }
    static boolean isMedia(String s) { return s!=null && (s.startsWith("image/") || s.startsWith("video/")); }

    static String type(Context c,Uri document,String name,String reported) {
        if (isMedia(reported)) return reported;
        String byName=typeFromName(name);
        if (byName!=null) return byName;
        if (reported!=null && !reported.isEmpty() && !"application/octet-stream".equals(reported) &&
                !"binary/octet-stream".equals(reported) && !"application/unknown".equals(reported)) return null;
        if (name!=null && name.lastIndexOf('.')>=0) {
            String known=MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT));
            if (known!=null && !"application/octet-stream".equals(known)) return null;
        }
        // This read is limited to the header of an ambiguous item in the user-selected folder.
        try (InputStream source=c.getContentResolver().openInputStream(document)) {
            if (source==null) return null;
            return header(source);
        } catch (IOException | SecurityException inaccessible) { return null; }
    }
    static String header(InputStream source) throws IOException {
        byte[] bytes=new byte[32]; int n=0,read;
        while (n<bytes.length && (read=source.read(bytes,n,bytes.length-n))>0) n+=read;
        if (n<8) return null;
        if ((bytes[0]&255)==255 && (bytes[1]&255)==216 && (bytes[2]&255)==255) return "image/jpeg";
        String tag=new String(bytes,0,n,java.nio.charset.StandardCharsets.ISO_8859_1);
        if (tag.startsWith("\u0089PNG\r\n\u001a\n")) return "image/png";
        if (tag.startsWith("GIF87a") || tag.startsWith("GIF89a")) return "image/gif";
        if (n>=12 && tag.startsWith("RIFF")) {
            if (tag.startsWith("WEBP",8)) return "image/webp";
            if (tag.startsWith("AVI ",8)) return "video/x-msvideo";
        }
        if (n>=12 && tag.startsWith("ftyp",4)) {
            String brand=tag.substring(8,12);
            if (brand.startsWith("hei") || brand.equals("mif1") || brand.equals("msf1")) return "image/heif";
            if (brand.equals("avif") || brand.equals("avis")) return "image/avif";
            if (brand.equals("qt  ")) return "video/quicktime";
            if (brand.startsWith("3g")) return "video/3gpp";
            if (brand.matches("isom|iso[2-9]|mp4[12]|avc1|M4V |MSNV")) return "video/mp4";
        }
        return null;
    }

}
