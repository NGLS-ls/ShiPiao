package app.shipiao;

import app.shipiao.autobk.MiniJson;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Pure-JVM security, SemVer, SHA256SUMS.txt parsing, and response evaluation logic
 * shared by RelayHubUpdater and offline JVM unit tests.
 */
public final class RelayHubUpdateCore {
    public static final String BASE_URL = "https://sz.nglsls.site/ae/dashbord";
    public static final String TRUSTED_HOST = "sz.nglsls.site";
    public static final String TRUSTED_PREFIX = "/ae/dashbord/";
    public static final String APP_SLUG = "shipiao";
    public static final String CHANNEL = "stable";
    public static final String PLATFORM = "android";
    public static final String ARCH = "any";
    public static final String INSTALL_MODE = "apk";
    private static final Pattern STRICT_SEMVER = Pattern.compile("^v?\\d+\\.\\d+\\.\\d+(?:-[A-Za-z0-9.-]+)?$");

    private RelayHubUpdateCore() {}

    public static boolean isValidSemVer(String v) {
        return v != null && STRICT_SEMVER.matcher(v.trim()).matches();
    }

    /** Verifies child resolves strictly inside parentDir after canonicalization (blocks symlink/traversal). */
    public static boolean isCanonicalChild(File parentDir, File child) {
        if (parentDir == null || child == null) return false;
        try {
            String dirPath = parentDir.getCanonicalPath();
            String childPath = child.getCanonicalPath();
            String prefix = dirPath.endsWith(File.separator) ? dirPath : (dirPath + File.separator);
            return childPath.startsWith(prefix);
        } catch (IOException e) {
            return false;
        }
    }

    /** Anti-downgrade guard: downloaded APK versionCode must be strictly greater than installed versionCode. */
    public static boolean isUpgradeVersionCode(long archiveVersionCode, long installedVersionCode) {
        return archiveVersionCode > installedVersionCode && installedVersionCode >= 0L;
    }

    public static boolean isTrustedUrl(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > 2048) return false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c <= 0x20 || c == 0x7F) return false;
        }
        try {
            URI uri = new URI(raw);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
            if (uri.getUserInfo() != null) return false;
            String h = uri.getHost();
            if (h == null || !TRUSTED_HOST.equalsIgnoreCase(h)) return false;
            int port = uri.getPort();
            if (port != -1 && port != 443) return false;
            String rawPath = uri.getRawPath();
            String decodedPath = uri.getPath();
            if (rawPath == null || decodedPath == null) return false;
            String rawLower = rawPath.toLowerCase(Locale.ROOT);
            if (rawLower.contains("%2e") || rawLower.contains("%2f") || rawLower.contains("%5c")
                    || rawPath.contains("\\") || rawPath.contains("..")) {
                return false;
            }
            if (!rawPath.startsWith(TRUSTED_PREFIX) || !decodedPath.startsWith(TRUSTED_PREFIX)
                    || decodedPath.contains("..") || decodedPath.contains("\\")) {
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static int compareSemVer(String a, String b) {
        int[] pa = parseSemVerParts(a);
        int[] pb = parseSemVerParts(b);
        for (int i = 0; i < 3; i++) {
            if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
        }
        return 0;
    }

    private static int[] parseSemVerParts(String v) {
        int[] out = new int[]{0, 0, 0};
        if (v == null) return out;
        String clean = v.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) clean = clean.substring(1);
        int dash = clean.indexOf('-');
        if (dash >= 0) clean = clean.substring(0, dash);
        int plus = clean.indexOf('+');
        if (plus >= 0) clean = clean.substring(0, plus);
        String[] parts = clean.split("\\.");
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (NumberFormatException ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    public static String parseSha256Sums(String content, String targetFileName) {
        if (content == null || targetFileName == null || targetFileName.trim().isEmpty()) return null;
        String cleanContent = content;
        if (!cleanContent.isEmpty() && cleanContent.charAt(0) == '\uFEFF') {
            cleanContent = cleanContent.substring(1);
        }
        String want = targetFileName.trim();
        String matched = null;
        String[] lines = cleanContent.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int sep = -1;
            for (int i = 0; i < line.length(); i++) {
                if (Character.isWhitespace(line.charAt(i))) {
                    sep = i;
                    break;
                }
            }
            if (sep != 64) continue;
            String hash = line.substring(0, 64).toLowerCase(Locale.ROOT);
            if (!isHex64(hash)) continue;
            String rest = line.substring(sep).trim();
            if (rest.startsWith("*")) rest = rest.substring(1).trim();
            if (rest.startsWith("./")) rest = rest.substring(2);
            if (want.equals(rest)) {
                if (matched != null && !matched.equals(hash)) {
                    // Fail-Closed on conflicting duplicate digest entries for the same filename
                    return null;
                }
                matched = hash;
            }
        }
        return matched;
    }

    public static boolean isHex64(String s) {
        if (s == null || s.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!ok) return false;
        }
        return true;
    }

    public static String mapHttpErrorStatus(int httpCode) {
        if (httpCode == 401 || httpCode == 403) return "auth_required";
        return "error";
    }

    public static boolean isZipApkMagic(byte[] header, int len) {
        return header != null && len >= 4
                && header[0] == 0x50
                && header[1] == 0x4B
                && header[2] == 0x03
                && header[3] == 0x04;
    }

    public static String safeFileName(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        if (slash >= 0) trimmed = trimmed.substring(slash + 1);
        if (trimmed.isEmpty() || ".".equals(trimmed) || trimmed.contains("..")
                || !trimmed.matches("^[A-Za-z0-9._-]{1,128}$")) {
            return "";
        }
        return trimmed;
    }

    public static String resolveUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "";
        String u = rawUrl.trim();
        if (u.startsWith("https://") || u.startsWith("http://")) return u;
        if (u.startsWith("/")) return "https://" + TRUSTED_HOST + u;
        return BASE_URL + "/" + u;
    }

    public static boolean verifyDigestConstantTime(String actualHex, String expectedHex) {
        if (!isHex64(actualHex) || !isHex64(expectedHex)) return false;
        byte[] a = actualHex.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        byte[] b = expectedHex.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(a, b);
    }

    public static Map<String, Object> evaluateCheckResponse(int httpCode, String body, String currentVersion) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("currentVersion", currentVersion == null ? "0.0.0" : currentVersion);
        if (httpCode != 200) {
            String mapped = mapHttpErrorStatus(httpCode);
            out.put("status", mapped);
            out.put("message", "auth_required".equals(mapped)
                    ? "更新服务需要鉴权（HTTP " + httpCode + "）"
                    : "检查更新失败（HTTP " + httpCode + "）");
            return out;
        }
        try {
            Map<String, Object> doc = MiniJson.parseObject(body == null ? "" : body);
            String srvStatus = asStr(doc.get("status"));
            String latest = asStr(doc.get("latest_version"));
            if ("update_available".equals(srvStatus) && !latest.isEmpty() && !isValidSemVer(latest)) {
                out.put("status", "error");
                out.put("message", "更新版本号未通过安全格式校验");
                return out;
            }
            if (!"update_available".equals(srvStatus) || latest.isEmpty()
                    || compareSemVer(latest, currentVersion) <= 0) {
                out.put("status", "up_to_date");
                out.put("latestVersion", latest.isEmpty() ? currentVersion : latest);
                out.put("message", "已是最新版本");
                return out;
            }
            Map<String, Object> asset = pickAsset(doc);
            if (asset == null || !compatible(asset)) {
                out.put("status", "error");
                out.put("message", "没有匹配的 Android 安装包");
                return out;
            }
            String dlRaw = asStr(asset.get("download_url"));
            String sumsRaw = !asStr(doc.get("sha256sums_url")).isEmpty()
                    ? asStr(doc.get("sha256sums_url"))
                    : (BASE_URL + "/api/v1/updates/" + APP_SLUG + "/" + latest + "/SHA256SUMS.txt");
            String dl = resolveUrl(dlRaw);
            String sums = resolveUrl(sumsRaw);
            String fname = safeFileName(asStr(asset.get("filename")));
            if (fname.isEmpty() && !dl.isEmpty()) {
                int idx = dl.lastIndexOf('/');
                if (idx >= 0) fname = safeFileName(dl.substring(idx + 1));
            }
            if (!isTrustedUrl(dl) || !isTrustedUrl(sums) || !fname.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                out.put("status", "error");
                out.put("message", "更新地址未通过安全白名单校验");
                return out;
            }
            String metaSha = asStr(asset.get("sha256")).toLowerCase(Locale.ROOT);
            long fsize = firstLong(asset, "size_bytes", "size");
            String notesText = !asStr(doc.get("release_notes")).isEmpty()
                    ? asStr(doc.get("release_notes"))
                    : (!asStr(doc.get("notes_md")).isEmpty() ? asStr(doc.get("notes_md")) : asStr(doc.get("notes")));

            out.put("status", "update_available");
            out.put("latestVersion", latest);
            out.put("title", !asStr(doc.get("title")).isEmpty() ? asStr(doc.get("title")) : ("发现新版本 v" + latest));
            out.put("notes", notesText);
            out.put("fileName", fname);
            out.put("fileSize", Long.valueOf(fsize));
            out.put("downloadUrl", dl);
            out.put("sha256sumsUrl", sums);
            out.put("sha256", isHex64(metaSha) ? metaSha : "");
            out.put("message", "发现新版本 v" + latest);
            return out;
        } catch (Exception e) {
            out.put("status", "error");
            out.put("message", "解析更新响应失败");
            return out;
        }
    }

    private static boolean compatible(Map<String, Object> asset) {
        String platform = asStr(asset.get("platform"));
        String mode = asStr(asset.get("install_mode"));
        return (platform.isEmpty() && mode.isEmpty())
                || (PLATFORM.equalsIgnoreCase(platform) && INSTALL_MODE.equalsIgnoreCase(mode));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> pickAsset(Map<String, Object> doc) {
        if (doc == null) return null;
        if (!doc.containsKey("matched_asset") && !doc.containsKey("asset") && !doc.containsKey("assets"))
            return doc;
        if (doc.get("matched_asset") instanceof Map) {
            return (Map<String, Object>) doc.get("matched_asset");
        }
        if (doc.get("asset") instanceof Map) {
            return (Map<String, Object>) doc.get("asset");
        }
        if (doc.get("assets") instanceof List) {
            List<?> list = (List<?>) doc.get("assets");
            Map<String, Object> legacyApk = null;
            for (Object item : list) {
                if (!(item instanceof Map)) continue;
                Map<String, Object> m = (Map<String, Object>) item;
                String plat = asStr(m.get("platform"));
                String mode = asStr(m.get("install_mode"));
                if (PLATFORM.equalsIgnoreCase(plat) && INSTALL_MODE.equalsIgnoreCase(mode)) {
                    return m;
                }
                if (legacyApk == null && plat.isEmpty() && mode.isEmpty()
                        && asStr(m.get("filename")).toLowerCase(Locale.ROOT).endsWith(".apk")) {
                    legacyApk = m;
                }
            }
            return legacyApk;
        }
        return null;
    }

    private static long firstLong(Map<String, Object> map, String... keys) {
        if (map == null || keys == null) return 0L;
        for (String k : keys) {
            Object v = map.get(k);
            if (v instanceof Number) {
                long n = ((Number) v).longValue();
                if (n > 0L) return n;
            }
        }
        return 0L;
    }

    private static String asStr(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
