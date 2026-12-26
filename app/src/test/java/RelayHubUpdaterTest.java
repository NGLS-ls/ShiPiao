import app.shipiao.RelayHubUpdateCore;
import java.util.Map;

/**
 * Offline unit tests for RelayHub auto-updater security, SHA256SUMS.txt parsing,
 * SemVer comparison, explicit HTTP error mapping, and Fail-Closed validation.
 */
public final class RelayHubUpdaterTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        // 1. HTTPS host whitelist validation
        assertTrue("trusted latest url", RelayHubUpdateCore.isTrustedUrl(
                "https://sz.nglsls.site/ae/dashbord/api/v1/updates/shipiao/latest"));
        assertTrue("trusted dl url", RelayHubUpdateCore.isTrustedUrl(
                "https://sz.nglsls.site/ae/dashbord/dl/apps/shipiao/1.0.1/ShiPiao-1.0.1-release.apk"));
        assertTrue("http rejected", !RelayHubUpdateCore.isTrustedUrl(
                "http://sz.nglsls.site/ae/dashbord/dl/apps/shipiao/1.0.1/ShiPiao-1.0.1-release.apk"));
        assertTrue("wrong host rejected", !RelayHubUpdateCore.isTrustedUrl(
                "https://evil.example.com/ae/dashbord/dl/apps/shipiao/1.0.1/ShiPiao-1.0.1-release.apk"));
        assertTrue("userinfo spoof rejected", !RelayHubUpdateCore.isTrustedUrl(
                "https://sz.nglsls.site@evil.example.com/ae/dashbord/dl/apps/shipiao/1.0.1/a.apk"));
        assertTrue("path traversal rejected", !RelayHubUpdateCore.isTrustedUrl(
                "https://sz.nglsls.site/ae/dashbord/../etc/passwd"));
        assertTrue("encoded path traversal rejected", !RelayHubUpdateCore.isTrustedUrl(
                "https://sz.nglsls.site/ae/dashbord/%2e%2e/other/a.apk"));
        assertTrue("encoded slash rejected", !RelayHubUpdateCore.isTrustedUrl(
                "https://sz.nglsls.site/ae/dashbord/a%2Fb.apk"));
        assertTrue("wrong subpath rejected", !RelayHubUpdateCore.isTrustedUrl(
                "https://sz.nglsls.site/other/a.apk"));
        assertEq("dot filename rejected", "", RelayHubUpdateCore.safeFileName("."));

        // 2. SHA256SUMS.txt parsing (UTF-8 BOM, CRLF, '*' binary prefix)
        String h1 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String h2 = "ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789";
        String sums = "\uFEFF" + h1 + "  ShiPiao-1.0.1-release.apk\r\n" + h2 + " *./Other-1.0.1.apk\r\n";
        assertEq("parse normal BOM+CRLF", h1, RelayHubUpdateCore.parseSha256Sums(sums, "ShiPiao-1.0.1-release.apk"));
        assertEq("parse star+dot-slash lowercase", h2.toLowerCase(), RelayHubUpdateCore.parseSha256Sums(sums, "Other-1.0.1.apk"));
        assertEq("missing file returns null", null, RelayHubUpdateCore.parseSha256Sums(sums, "NotFound.apk"));
        assertEq("bad hex rejected", null, RelayHubUpdateCore.parseSha256Sums("zzzz  ShiPiao-1.0.1-release.apk", "ShiPiao-1.0.1-release.apk"));
        String conflictSums = h1 + "  ShiPiao-1.0.1-release.apk\n" + h2 + "  ShiPiao-1.0.1-release.apk\n";
        assertEq("conflicting duplicate hashes fail closed", null,
                RelayHubUpdateCore.parseSha256Sums(conflictSums, "ShiPiao-1.0.1-release.apk"));

        // 3. SemVer comparison
        assertTrue("1.0.1 > 1.0.0", RelayHubUpdateCore.compareSemVer("1.0.1", "1.0.0") > 0);
        assertTrue("v1.10.0 > 1.2.0", RelayHubUpdateCore.compareSemVer("v1.10.0", "1.2.0") > 0);
        assertTrue("1.0.0 == v1.0.0", RelayHubUpdateCore.compareSemVer("1.0.0", "v1.0.0") == 0);
        assertTrue("0.9.9 < 1.0.0", RelayHubUpdateCore.compareSemVer("0.9.9", "1.0.0") < 0);

        // 4. Explicit HTTP error status mapping (never misreport errors as up_to_date!)
        assertEq("401 -> auth_required", "auth_required", RelayHubUpdateCore.evaluateCheckResponse(401, "", "1.0.0").get("status"));
        assertEq("403 -> auth_required", "auth_required", RelayHubUpdateCore.evaluateCheckResponse(403, "", "1.0.0").get("status"));
        assertEq("500 -> error", "error", RelayHubUpdateCore.evaluateCheckResponse(500, "", "1.0.0").get("status"));
        assertEq("502 -> error", "error", RelayHubUpdateCore.evaluateCheckResponse(502, "", "1.0.0").get("status"));

        // 5. Fail-Closed validation on real RelayHub schema (matched_asset / assets / size_bytes / release_notes)
        String realRelayHubJson = "{\"app\":\"shipiao\",\"channel\":\"stable\",\"current_version\":\"1.0.0\","
                + "\"has_update\":true,\"latest_version\":\"1.0.1\",\"status\":\"update_available\","
                + "\"title\":\"拾票记账 v1.0.1\",\"release_notes\":\"真实更新说明\","
                + "\"sha256sums_url\":\"https://sz.nglsls.site/ae/dashbord/api/v1/updates/shipiao/1.0.1/SHA256SUMS.txt\","
                + "\"matched_asset\":{\"filename\":\"ShiPiao-1.0.1-release.apk\",\"size_bytes\":51329658,"
                + "\"platform\":\"android\",\"arch\":\"any\",\"install_mode\":\"apk\","
                + "\"download_url\":\"https://sz.nglsls.site/ae/dashbord/dl/apps/shipiao/1.0.1/ShiPiao-1.0.1-release.apk\","
                + "\"sha256\":\"" + h1 + "\"},"
                + "\"assets\":[{\"filename\":\"ShiPiao-1.0.1-release.apk\",\"size_bytes\":51329658,"
                + "\"platform\":\"android\",\"arch\":\"any\",\"install_mode\":\"apk\","
                + "\"download_url\":\"https://sz.nglsls.site/ae/dashbord/dl/apps/shipiao/1.0.1/ShiPiao-1.0.1-release.apk\","
                + "\"sha256\":\"" + h1 + "\"}]}";
        Map<String, Object> realRes = RelayHubUpdateCore.evaluateCheckResponse(200, realRelayHubJson, "1.0.0");
        assertEq("real RelayHub schema update_available", "update_available", realRes.get("status"));
        assertEq("real RelayHub latestVersion", "1.0.1", realRes.get("latestVersion"));
        assertEq("real RelayHub fileName", "ShiPiao-1.0.1-release.apk", realRes.get("fileName"));
        assertEq("real RelayHub fileSize", Long.valueOf(51329658L), realRes.get("fileSize"));
        assertEq("real RelayHub notes", "真实更新说明", realRes.get("notes"));
        assertEq("real RelayHub sha256", h1, realRes.get("sha256"));

        // Fallback to assets[] when matched_asset is omitted
        String assetsOnlyJson = "{\"status\":\"update_available\",\"latest_version\":\"1.0.1\",\"title\":\"v1.0.1\","
                + "\"release_notes\":\"assets fallback\","
                + "\"sha256sums_url\":\"https://sz.nglsls.site/ae/dashbord/api/v1/updates/shipiao/1.0.1/SHA256SUMS.txt\","
                + "\"assets\":[{\"filename\":\"Other-1.0.1.exe\",\"platform\":\"windows\",\"install_mode\":\"portable\","
                + "\"download_url\":\"https://sz.nglsls.site/ae/dashbord/dl/apps/shipiao/1.0.1/Other-1.0.1.exe\",\"size_bytes\":100},"
                + "{\"filename\":\"ShiPiao-1.0.1-release.apk\",\"platform\":\"android\",\"install_mode\":\"apk\","
                + "\"download_url\":\"https://sz.nglsls.site/ae/dashbord/dl/apps/shipiao/1.0.1/ShiPiao-1.0.1-release.apk\",\"size_bytes\":51329658}]}";
        Map<String, Object> assetsRes = RelayHubUpdateCore.evaluateCheckResponse(200, assetsOnlyJson, "1.0.0");
        assertEq("assets[] fallback selects android apk", "ShiPiao-1.0.1-release.apk", assetsRes.get("fileName"));

        // Non-Android assets[] MUST Fail-Closed (never pick Windows .exe on Android!)
        String winOnlyJson = "{\"status\":\"update_available\",\"latest_version\":\"1.0.1\",\"title\":\"v1.0.1\","
                + "\"sha256sums_url\":\"https://sz.nglsls.site/ae/dashbord/api/v1/updates/shipiao/1.0.1/SHA256SUMS.txt\","
                + "\"assets\":[{\"filename\":\"Other-1.0.1.exe\",\"platform\":\"windows\",\"install_mode\":\"portable\","
                + "\"download_url\":\"https://sz.nglsls.site/ae/dashbord/dl/apps/shipiao/1.0.1/Other-1.0.1.exe\",\"size_bytes\":100}]}";
        assertEq("non-android assets fail closed", "error",
                RelayHubUpdateCore.evaluateCheckResponse(200, winOnlyJson, "1.0.0").get("status"));

        // Legacy asset field compatibility
        String validJson = "{\"status\":\"update_available\",\"latest_version\":\"1.0.1\",\"title\":\"v1.0.1\","
                + "\"notes_md\":\"fix bugs\",\"sha256sums_url\":\"https://sz.nglsls.site/ae/dashbord/api/v1/updates/shipiao/1.0.1/SHA256SUMS.txt\","
                + "\"asset\":{\"filename\":\"ShiPiao-1.0.1-release.apk\",\"size\":52000000,"
                + "\"download_url\":\"https://sz.nglsls.site/ae/dashbord/dl/apps/shipiao/1.0.1/ShiPiao-1.0.1-release.apk\","
                + "\"sha256\":\"" + h1 + "\"}}";
        Map<String, Object> okRes = RelayHubUpdateCore.evaluateCheckResponse(200, validJson, "1.0.0");
        assertEq("valid update_available", "update_available", okRes.get("status"));
        assertEq("latestVersion", "1.0.1", okRes.get("latestVersion"));

        String evilJson = realRelayHubJson.replace("https://sz.nglsls.site/ae/dashbord/dl/", "https://evil.invalid/ae/dashbord/dl/");
        assertEq("untrusted dl url fails closed", "error",
                RelayHubUpdateCore.evaluateCheckResponse(200, evilJson, "1.0.0").get("status"));

        assertTrue("constant-time equal", RelayHubUpdateCore.verifyDigestConstantTime(h1, h1.toUpperCase()));
        assertTrue("tampered digest rejected", !RelayHubUpdateCore.verifyDigestConstantTime(h1, h2));
        assertTrue("zip magic valid", RelayHubUpdateCore.isZipApkMagic(new byte[]{0x50, 0x4B, 0x03, 0x04}, 4));
        assertTrue("html/bad magic rejected", !RelayHubUpdateCore.isZipApkMagic(new byte[]{0x3C, 0x68, 0x74, 0x6D}, 4));

        System.out.println("RelayHubUpdaterTest: passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void assertTrue(String name, boolean cond) {
        if (cond) passed++;
        else {
            failed++;
            System.out.println("FAIL: " + name);
        }
    }

    private static void assertEq(String name, Object expected, Object actual) {
        if (expected == null ? actual == null : expected.equals(actual)) passed++;
        else {
            failed++;
            System.out.println("FAIL: " + name + " expected=" + expected + " actual=" + actual);
        }
    }
}
