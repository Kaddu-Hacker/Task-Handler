package dev.taskhandler;

import android.content.*;
import android.content.pm.*;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;

final class ReleaseClient {
    private static final String API = "https://api.github.com/repos/Kaddu-Hacker/Task-Handler/releases/";
    static final class Rejected extends IOException {
        Rejected(String msg) { super(msg); }
    }

    private static HttpsURLConnection connect(URL url, String token, String accept) throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) url.openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Accept", accept);
        c.setRequestProperty("User-Agent", "Task-Handler-Android");
        if (token != null) {
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        }
        return c;
    }

    private static void success(int status) throws IOException {
        if (status == 401 || status == 403) throw new Rejected("Check the token’s Contents read access and GitHub rate limit.");
        if (status == 404) throw new Rejected("No published release is visible. Check repository access.");
        if (status != 200) throw new IOException("GitHub returned HTTP " + status + ".");
    }

    static Release latest(String token) throws Exception {
        HttpsURLConnection c = connect(new URL(API + "latest"), token, "application/vnd.github+json");
        try {
            success(c.getResponseCode());
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) { copy(in, body, 512 * 1024); }
            return Release.parse(new JSONObject(body.toString("UTF-8")));
        } finally { c.disconnect(); }
    }

    static File apk(Context context, int version) {
        return new File(context.getFilesDir(), "update-" + version + ".apk");
    }

    static void download(Context context, String token, Release release) throws Exception {
        File tmp = File.createTempFile("release-", ".partial", context.getCacheDir());
        HttpsURLConnection c = connect(new URL(API + "assets/" + release.asset), token, "application/octet-stream");
        try {
            for (int n = 0; n < 4; n++) {
                int status = c.getResponseCode();
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) break;
                URL next = new URL(c.getURL(), c.getHeaderField("Location"));
                String host = next.getHost();
                if (!"https".equals(next.getProtocol()) || next.getUserInfo() != null ||
                    !(host.equals("github.com") || host.endsWith(".githubusercontent.com") || host.endsWith(".github.com")))
                    throw new Rejected("Unexpected release download host.");
                c.disconnect();
                c = connect(next, null, "application/octet-stream");
            }
            success(c.getResponseCode());
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(c.getInputStream(), hash); FileOutputStream out = new FileOutputStream(tmp)) {
                if (copy(in, out, release.size) != release.size) throw new IOException("Incomplete APK download.");
                out.getFD().sync();
            }
            if (!MessageDigest.isEqual(hex(hash.digest()).getBytes(StandardCharsets.US_ASCII), release.digest.getBytes(StandardCharsets.US_ASCII)))
                throw new Rejected("The downloaded APK failed its SHA-256 check.");
            verify(context, tmp, release.version);
            android.system.Os.rename(tmp.getAbsolutePath(), apk(context, release.version).getAbsolutePath());
        } finally { c.disconnect(); tmp.delete(); }
    }

    static long installed(Context context) throws PackageManager.NameNotFoundException {
        return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode();
    }

    static void verify(Context context, File file, long version) throws Exception {
        PackageManager pm = context.getPackageManager();
        int flag = PackageManager.GET_SIGNING_CERTIFICATES;
        PackageInfo theirs = pm.getPackageArchiveInfo(file.getAbsolutePath(), flag);
        PackageInfo ours = pm.getPackageInfo(context.getPackageName(), flag);
        if (theirs == null || !ours.packageName.equals(theirs.packageName))
            throw new Rejected("This APK belongs to another edition of Task Handler. Open the production release.");
        if (theirs.getLongVersionCode() != version || version <= ours.getLongVersionCode())
            throw new Rejected("This release is older than or equal to the installed version.");
        if (theirs.signingInfo == null || ours.signingInfo == null ||
                !Arrays.equals(ours.signingInfo.getApkContentsSigners(), theirs.signingInfo.getApkContentsSigners()))
            throw new Rejected("Signing certificate mismatch. Keep the installed copy and check the release source.");
    }

    private static long copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buf = new byte[16384];
        long count = 0;
        for (int n; (n = in.read(buf)) != -1;) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            count += n;
            if (count > limit) throw new Rejected("Download exceeds its expected size.");
            out.write(buf, 0, n);
        }
        return count;
    }

    private static String hex(byte[] value) {
        StringBuilder out = new StringBuilder(64);
        for (byte b : value) out.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return out.toString();
    }
}
