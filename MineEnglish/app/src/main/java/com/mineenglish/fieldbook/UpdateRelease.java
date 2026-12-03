package com.mineenglish.fieldbook;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.util.Base64;

final class UpdateRelease {
    static final long MAX_APK_SIZE = 100L * 1024 * 1024;
    static final int MAX_FEED_SIZE = 32 * 1024;
    final int versionCode;
    final String versionName, changes, sha256;
    final String history;
    final long size;

    private UpdateRelease(int versionCode, String versionName, String changes, String sha256, long size, String history) {
        this.versionCode = versionCode;
        this.versionName = versionName;
        this.changes = changes;
        this.sha256 = sha256;
        this.size = size;
        this.history = history;
    }

    String filename() { return "mine-english-" + versionCode + ".apk"; }

    static UpdateRelease parse(byte[] data, String packageName, X509Certificate certificate) throws Exception {
        JSONObject envelope = new JSONObject(new String(data, StandardCharsets.UTF_8));
        Base64.Decoder decoder = Base64.getDecoder();
        byte[] payload = decoder.decode(envelope.getString("payload"));
        byte[] signature = decoder.decode(envelope.getString("signature"));
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(certificate.getPublicKey());
        verifier.update(payload);
        if (!verifier.verify(signature)) throw new IOException("更新清单签名校验失败");

        JSONObject release = new JSONObject(new String(payload, StandardCharsets.UTF_8));
        long version = release.getLong("versionCode");
        String name = release.getString("versionName");
        String changes = release.getString("changes");
        String digest = release.getString("sha256");
        long size = release.getLong("size");
        if (release.getInt("format") != 1 || !packageName.equals(release.getString("packageName"))
                || version < 1 || version > Integer.MAX_VALUE || release.getDouble("versionCode") != version
                || !name.matches(UpdateHistory.VERSION_FORMAT) || changes.length() > 1500
                || !digest.matches("[0-9a-f]{64}") || size < 1 || size > MAX_APK_SIZE
                || release.getDouble("size") != size) {
            throw new IOException("更新清单内容无效");
        }
        String history = "";
        if (release.has("history")) {
            JSONArray array = release.getJSONArray("history");
            java.util.List<UpdateHistory.Entry> verified = UpdateHistory.parse(array);
            if (verified.isEmpty() || verified.get(0).code != version || !verified.get(0).version.equals(name)) {
                throw new IOException("版本历史和当前更新不一致");
            }
            history = array.toString();
        }
        return new UpdateRelease((int) version, name, changes, digest, size, history);
    }

    static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte item : bytes) {
            result.append(Character.forDigit((item >>> 4) & 15, 16));
            result.append(Character.forDigit(item & 15, 16));
        }
        return result.toString();
    }
}
