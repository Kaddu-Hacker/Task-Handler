package dev.taskhandler;

import org.json.*;
import java.io.IOException;
import java.util.regex.Pattern;

final class Release {
    static final long MAX_BYTES = 32L * 1024 * 1024;
    final int version;
    final long asset, size;
    final String digest;

    private Release(int version, long asset, long size, String digest) {
        this.version = version;
        this.asset = asset;
        this.size = size;
        this.digest = digest;
    }

    static Release parse(JSONObject json) throws JSONException, IOException {
        String tag = json.getString("tag_name");
        if (json.getBoolean("draft") || json.getBoolean("prerelease") || !tag.matches("v1\\.[1-9][0-9]{0,8}"))
            throw new IOException("The latest release has an unsupported version.");
        int version = Integer.parseInt(tag.substring(3));
        JSONArray assets = json.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject row = assets.getJSONObject(i);
            if (!"task-handler.apk".equals(row.optString("name")) || !"uploaded".equals(row.optString("state"))) continue;
            long size = row.getLong("size"), id = row.getLong("id");
            String digest = row.optString("digest", "");
            if (id > 0 && size > 0 && size <= MAX_BYTES && Pattern.matches("sha256:[0-9a-f]{64}", digest))
                return new Release(version, id, size, digest.substring(7));
        }
        throw new IOException("This release has no verifiable Task Handler APK.");
    }
}
