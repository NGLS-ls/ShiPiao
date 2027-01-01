package app.shipiao;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import androidx.core.content.FileProvider;
import app.shipiao.autobk.MiniJson;
import java.io.*;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;

/**
 * Built-in RelayHub auto-updater for ShiPiao Android client.
 * Delegates pure validation/parsing to RelayHubUpdateCore and handles network download,
 * Fail-Closed SHA256SUMS.txt verification, ZIP magic check, and FileProvider installation.
 */
public final class RelayHubUpdater {
    private static final long MIN_APK_BYTES = 100L * 1024L;
    private static final long MAX_APK_BYTES = 250L * 1024L * 1024L;

    private final Activity host;
    private final Consumer<String> callback;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicLong requestSeq = new AtomicLong(0L);
    private volatile boolean closed;
    private volatile HttpsURLConnection activeConn;

    private final Object stateLock = new Object();
    private String status = "idle";
    private String latestVersion = "";
    private String title = "";
    private String notes = "";
    private String fileName = "";
    private long fileSize = 0L;
    private String downloadUrl = "";
    private String sha256sumsUrl = "";
    private String metadataSha256 = "";
    private int progress = 0;
    private String message = "";
    private boolean silentLast = true;
    private boolean checkInFlight = false;
    private File downloadedApk;
    private String verifiedSha256 = "";

    public RelayHubUpdater(Activity host, Consumer<String> callback) {
        this.host = host;
        this.callback = callback;
    }

    private static String asStr(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    @JavascriptInterface
    public String version() {
        try {
            PackageInfo pi = host.getPackageManager().getPackageInfo(host.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    @JavascriptInterface
    public String state() {
        synchronized (stateLock) {
            return buildStateJsonLocked();
        }
    }

    private String buildStateJsonLocked() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("status", status);
        m.put("currentVersion", version());
        m.put("latestVersion", latestVersion);
        m.put("title", title);
        m.put("notes", notes);
        m.put("fileName", fileName);
        m.put("fileSize", Long.valueOf(fileSize));
        m.put("downloadUrl", downloadUrl);
        m.put("progress", Integer.valueOf(progress));
        m.put("message", message);
        m.put("silent", Boolean.valueOf(silentLast));
        m.put("seq", Long.valueOf(requestSeq.get()));
        return MiniJson.stringify(m);
    }

    private void emitState() {
        if (closed) return;
        String json;
        synchronized (stateLock) {
            json = buildStateJsonLocked();
        }
        callback.accept(json);
    }

    @JavascriptInterface
    public void check(final boolean silent) {
        if (closed) return;
        final String curVer = version();
        final long mySeq;
        synchronized (stateLock) {
            if ("downloading".equals(status) || "verifying".equals(status)) return;
            if (silent && checkInFlight) return;
            checkInFlight = true;
            mySeq = requestSeq.incrementAndGet();
            silentLast = silent;
            if (!silent) {
                status = "checking";
                message = "正在检查更新…";
            }
        }
        if (!silent) emitState();
        try {
            worker.execute(() -> {
                if (closed || requestSeq.get() != mySeq) return;
                HttpsURLConnection conn = null;
                try {
                    String q = RelayHubUpdateCore.BASE_URL + "/api/v1/updates/" + RelayHubUpdateCore.APP_SLUG + "/latest"
                            + "?current_version=" + URLEncoder.encode(curVer, "UTF-8")
                            + "&channel=" + RelayHubUpdateCore.CHANNEL
                            + "&platform=" + RelayHubUpdateCore.PLATFORM
                            + "&arch=" + RelayHubUpdateCore.ARCH
                            + "&install_mode=" + RelayHubUpdateCore.INSTALL_MODE;
                    if (!RelayHubUpdateCore.isTrustedUrl(q)) {
                        applyError(mySeq, silent, "error", "更新接口地址不受信任");
                        return;
                    }
                    conn = (HttpsURLConnection) new URL(q).openConnection();
                    activeConn = conn;
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    conn.setRequestMethod("GET");
                    conn.setRequestProperty("Accept", "application/json");
                    int code = conn.getResponseCode();
                    String body = readStreamUtf8(code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream(), 512 * 1024);
                    if (closed || requestSeq.get() != mySeq) return;
                    Map<String, Object> parsed = RelayHubUpdateCore.evaluateCheckResponse(code, body, curVer);
                    synchronized (stateLock) {
                        if (requestSeq.get() != mySeq) return;
                        status = asStr(parsed.get("status"));
                        latestVersion = asStr(parsed.get("latestVersion"));
                        title = asStr(parsed.get("title"));
                        notes = asStr(parsed.get("notes"));
                        fileName = asStr(parsed.get("fileName"));
                        fileSize = parsed.get("fileSize") instanceof Number ? ((Number) parsed.get("fileSize")).longValue() : 0L;
                        downloadUrl = asStr(parsed.get("downloadUrl"));
                        sha256sumsUrl = asStr(parsed.get("sha256sumsUrl"));
                        metadataSha256 = asStr(parsed.get("sha256"));
                        progress = 0;
                        message = asStr(parsed.get("message"));
                        silentLast = silent;
                        downloadedApk = null;
                        verifiedSha256 = "";
                    }
                    emitState();
                } catch (Exception e) {
                    applyError(mySeq, silent, "error", "无法连接更新服务，请稍后重试");
                } finally {
                    synchronized (stateLock) {
                        if (requestSeq.get() == mySeq) checkInFlight = false;
                    }
                    activeConn = null;
                    if (conn != null) {
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (RejectedExecutionException ignored) {
            synchronized (stateLock) {
                if (requestSeq.get() == mySeq) checkInFlight = false;
            }
        }
    }

    private void applyError(long mySeq, boolean silent, String errStatus, String msg) {
        if (closed) return;
        synchronized (stateLock) {
            if (requestSeq.get() != mySeq) return;
            status = errStatus;
            message = msg;
            silentLast = silent;
        }
        emitState();
    }

    @JavascriptInterface
    public void cancelDownload() {
        if (closed) return;
        final HttpsURLConnection connToAbort;
        synchronized (stateLock) {
            if (!"downloading".equals(status) && !"verifying".equals(status)) return;
            requestSeq.incrementAndGet();
            checkInFlight = false;
            status = "update_available";
            progress = 0;
            message = "已取消下载";
            connToAbort = activeConn;
            activeConn = null;
        }
        emitState();
        if (connToAbort != null) {
            new Thread(() -> {
                try { connToAbort.disconnect(); } catch (Throwable ignored) {}
            }, "shipiao-updater-cancel").start();
        }
    }

    /** Called by MainActivity.onResume(): automatically resumes installation once the user returns
     *  from the system "Install unknown apps" permission screen with permission granted. */
    public void onHostResume() {
        if (closed) return;
        final File readyApk;
        final String expectSha;
        final long mySeq;
        synchronized (stateLock) {
            if (!"permission_required".equals(status) || downloadedApk == null || !downloadedApk.exists()) {
                return;
            }
            if (!host.getPackageManager().canRequestPackageInstalls()) {
                return;
            }
            readyApk = downloadedApk;
            expectSha = verifiedSha256;
            mySeq = requestSeq.get();
            status = "ready";
            message = "已获得安装权限，正在校验并调起系统安装器…";
        }
        emitState();
        verifyExistingAndLaunch(mySeq, readyApk, expectSha);
    }

    @JavascriptInterface
    public void downloadAndInstall() {
        if (closed) return;
        final String dlUrl;
        final String sumsUrl;
        final String fname;
        final String metaSha;
        final File existingReady;
        final String existingSha;
        final long mySeq;
        synchronized (stateLock) {
            if ("downloading".equals(status) || "verifying".equals(status)) return;
            if (("ready".equals(status) || "permission_required".equals(status))
                    && downloadedApk != null && downloadedApk.exists()) {
                existingReady = downloadedApk;
                existingSha = verifiedSha256;
                dlUrl = downloadUrl;
                sumsUrl = sha256sumsUrl;
                fname = fileName;
                metaSha = metadataSha256;
                mySeq = requestSeq.get();
            } else {
                existingReady = null;
                existingSha = "";
                dlUrl = downloadUrl;
                sumsUrl = sha256sumsUrl;
                fname = fileName;
                metaSha = metadataSha256;
                if (!RelayHubUpdateCore.isTrustedUrl(dlUrl) || !RelayHubUpdateCore.isTrustedUrl(sumsUrl) || fname.isEmpty()) {
                    status = "error";
                    message = "缺少可信的更新包信息，请先重新检查更新";
                    mySeq = -1L;
                } else {
                    mySeq = requestSeq.incrementAndGet();
                    status = "downloading";
                    progress = 0;
                    message = "正在校验 SHA256SUMS.txt…";
                    silentLast = false;
                }
            }
        }
        if (existingReady != null) {
            verifyExistingAndLaunch(mySeq, existingReady, existingSha);
            return;
        }
        if (mySeq < 0L) {
            emitState();
            return;
        }
        emitState();

        try {
            worker.execute(() -> {
                File partFile = null;
                HttpsURLConnection conn = null;
                try {
                    HttpsURLConnection openedSums = (HttpsURLConnection) new URL(sumsUrl).openConnection();
                    synchronized (stateLock) {
                        if (closed || requestSeq.get() != mySeq) {
                            try { openedSums.disconnect(); } catch (Throwable ignored) {}
                            return;
                        }
                        conn = openedSums;
                        activeConn = conn;
                    }
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    int sumsCode = conn.getResponseCode();
                    if (sumsCode != 200) {
                        throw new IOException("获取 SHA256SUMS.txt 失败（HTTP " + sumsCode + "）");
                    }
                    String sumsText = readStreamUtf8(conn.getInputStream(), 256 * 1024);
                    conn.disconnect();
                    synchronized (stateLock) {
                        if (activeConn == conn) activeConn = null;
                    }
                    conn = null;

                    if (closed || requestSeq.get() != mySeq) return;

                    String expectedSha = RelayHubUpdateCore.parseSha256Sums(sumsText, fname);
                    if (expectedSha == null) {
                        throw new IOException("SHA256SUMS.txt 未包含目标文件校验值，已中止下载");
                    }
                    if (!metaSha.isEmpty() && !RelayHubUpdateCore.verifyDigestConstantTime(metaSha, expectedSha)) {
                        throw new IOException("元数据与 SHA256SUMS.txt 校验值不一致，已中止下载");
                    }

                    File updatesDir = new File(host.getCacheDir(), "updates");
                    if (!updatesDir.exists() && !updatesDir.mkdirs()) {
                        throw new IOException("无法创建更新缓存目录");
                    }
                    // Keep .apk suffix on temporary file so getPackageArchiveInfo works BEFORE renameTo!
                    partFile = new File(updatesDir, ".tmp-" + mySeq + "-" + fname);
                    File finalFile = new File(updatesDir, fname);
                    if (!RelayHubUpdateCore.isCanonicalChild(updatesDir, partFile)
                            || !RelayHubUpdateCore.isCanonicalChild(updatesDir, finalFile)) {
                        throw new IOException("安装包缓存路径未通过安全校验");
                    }
                    synchronized (stateLock) {
                        if (closed || requestSeq.get() != mySeq) return;
                        if (partFile.exists()) partFile.delete();
                        cleanupOldUpdateFiles(updatesDir, partFile, null);
                    }

                    HttpsURLConnection openedDl = (HttpsURLConnection) new URL(dlUrl).openConnection();
                    synchronized (stateLock) {
                        if (closed || requestSeq.get() != mySeq) {
                            try { openedDl.disconnect(); } catch (Throwable ignored) {}
                            if (partFile.exists()) partFile.delete();
                            return;
                        }
                        conn = openedDl;
                        activeConn = conn;
                    }
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    int dlCode = conn.getResponseCode();
                    if (dlCode != 200) {
                        throw new IOException("下载更新包失败（HTTP " + dlCode + "）");
                    }
                    long totalBytes = conn.getContentLengthLong();
                    if (totalBytes > MAX_APK_BYTES) {
                        throw new IOException("更新包体积超出安全上限");
                    }

                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    byte[] magic = new byte[4];
                    int magicRead = 0;
                    long downloaded = 0L;
                    int lastPct = -1;

                    try (InputStream in = conn.getInputStream();
                         FileOutputStream out = new FileOutputStream(partFile)) {
                        byte[] buf = new byte[16384];
                        for (int n; (n = in.read(buf)) != -1; ) {
                            if (closed || requestSeq.get() != mySeq) {
                                throw new IOException("下载已取消");
                            }
                            if (n == 0) continue;
                            if (magicRead < 4) {
                                int take = Math.min(4 - magicRead, n);
                                System.arraycopy(buf, 0, magic, magicRead, take);
                                magicRead += take;
                                if (magicRead == 4 && !RelayHubUpdateCore.isZipApkMagic(magic, 4)) {
                                    throw new IOException("文件头不是有效的 APK/ZIP 安装包，已中止");
                                }
                            }
                            downloaded += n;
                            if (downloaded > MAX_APK_BYTES) {
                                throw new IOException("下载体积超出安全上限");
                            }
                            digest.update(buf, 0, n);
                            out.write(buf, 0, n);

                            if (totalBytes > 0) {
                                int pct = (int) Math.min(99L, (downloaded * 100L) / totalBytes);
                                if (pct != lastPct && (pct - lastPct >= 2 || pct == 99)) {
                                    lastPct = pct;
                                    synchronized (stateLock) {
                                        if (requestSeq.get() != mySeq) throw new IOException("下载已取消");
                                        progress = pct;
                                        message = "正在下载更新包 " + pct + "%";
                                    }
                                    emitState();
                                }
                            }
                        }
                        out.flush();
                    }

                    if (closed || requestSeq.get() != mySeq) {
                        if (partFile.exists()) partFile.delete();
                        return;
                    }

                    if (downloaded < MIN_APK_BYTES || !RelayHubUpdateCore.isZipApkMagic(magic, magicRead)) {
                        throw new IOException("更新包不完整或格式无效");
                    }

                    synchronized (stateLock) {
                        if (requestSeq.get() != mySeq) return;
                        status = "verifying";
                        progress = 100;
                        message = "正在校验 SHA-256 与安装包签名…";
                    }
                    emitState();

                    String actualSha = toHex(digest.digest());
                    if (!RelayHubUpdateCore.verifyDigestConstantTime(actualSha, expectedSha)) {
                        throw new IOException("SHA-256 校验失败，安装包可能已损坏或被篡改");
                    }

                    // S4: Verify packageName, signing certificates, anti-downgrade versionCode, and canonical path BEFORE renameTo
                    verifyApkArchive(partFile, updatesDir, null);

                    synchronized (stateLock) {
                        if (closed || requestSeq.get() != mySeq) {
                            if (partFile.exists()) partFile.delete();
                            return;
                        }
                        if (finalFile.exists()) finalFile.delete();
                        if (!partFile.renameTo(finalFile)) {
                            throw new IOException("写入最终安装包失败");
                        }
                        partFile = null;
                        cleanupOldUpdateFiles(updatesDir, finalFile, null);
                        downloadedApk = finalFile;
                        verifiedSha256 = expectedSha;
                        status = "ready";
                        progress = 100;
                        message = "校验通过，正在调起系统安装器…";
                    }
                    emitState();
                    launchInstaller(finalFile);
                } catch (Exception e) {
                    if (partFile != null && partFile.exists()) partFile.delete();
                    applyError(mySeq, false, "error", e.getMessage() != null ? e.getMessage() : "下载或校验失败");
                } finally {
                    synchronized (stateLock) {
                        if (requestSeq.get() == mySeq) checkInFlight = false;
                        if (activeConn == conn) activeConn = null;
                    }
                    if (conn != null) {
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (RejectedExecutionException ignored) {
            synchronized (stateLock) {
                if (requestSeq.get() == mySeq) checkInFlight = false;
            }
        }
    }

    /** Re-verifies an already-downloaded APK (canonical path, SHA-256, packageName, signing certs, anti-downgrade)
     *  off the UI thread before launching the system package installer. */
    private void verifyExistingAndLaunch(final long mySeq, final File apkFile, final String expectedSha) {
        try {
            worker.execute(() -> {
                if (closed || requestSeq.get() != mySeq) return;
                try {
                    File updatesDir = new File(host.getCacheDir(), "updates");
                    verifyApkArchive(apkFile, updatesDir, expectedSha);
                    launchInstaller(apkFile);
                } catch (Exception e) {
                    synchronized (stateLock) {
                        if (requestSeq.get() == mySeq) {
                            if (apkFile != null && apkFile.exists()) apkFile.delete();
                            downloadedApk = null;
                            verifiedSha256 = "";
                        }
                    }
                    applyError(mySeq, false, "error",
                            e.getMessage() != null ? e.getMessage() : "已缓存安装包未通过安全复检，请重新下载");
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private PackageInfo getSelfPackageInfo(PackageManager pm) throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT >= 33) {
            return pm.getPackageInfo(host.getPackageName(),
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
        }
        return pm.getPackageInfo(host.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
    }

    @SuppressWarnings("deprecation")
    private PackageInfo getArchivePackageInfo(PackageManager pm, String canonicalApkPath) {
        if (Build.VERSION.SDK_INT >= 33) {
            return pm.getPackageArchiveInfo(canonicalApkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
        }
        return pm.getPackageArchiveInfo(canonicalApkPath, PackageManager.GET_SIGNING_CERTIFICATES);
    }

    private static Set<String> extractSigningCertDigests(PackageInfo info) throws Exception {
        Set<String> certs = new TreeSet<String>();
        if (info == null || info.signingInfo == null) return certs;
        Signature[] signers = info.signingInfo.getApkContentsSigners();
        if (signers == null) return certs;
        for (Signature signer : signers) {
            if (signer == null) continue;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signer.toByteArray());
            certs.add(Base64.encodeToString(digest, Base64.NO_WRAP));
        }
        return certs;
    }

    /** S4 Fail-Closed APK archive security verification:
     *  1) Canonical path inside updatesDir
     *  2) File existence & size bounds
     *  3) Optional SHA-256 re-check (for cached APK reuse)
     *  4) packageName == current app packageName
     *  5) versionCode > current installed versionCode (anti-downgrade)
     *  6) APK signing certificate set exactly equals current running process signing certificates */
    private void verifyApkArchive(File apkFile, File updatesDir, String expectedSha) throws Exception {
        if (apkFile == null || !apkFile.isFile()) {
            throw new IOException("更新安装包不存在，请重新下载");
        }
        if (!RelayHubUpdateCore.isCanonicalChild(updatesDir, apkFile)) {
            throw new IOException("安装包路径超出安全缓存目录，已拒绝安装");
        }
        long len = apkFile.length();
        if (len < MIN_APK_BYTES || len > MAX_APK_BYTES) {
            throw new IOException("安装包体积异常，已拒绝安装");
        }
        if (expectedSha != null && !expectedSha.isEmpty()) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(apkFile)) {
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) != -1; ) {
                    if (n > 0) md.update(buf, 0, n);
                }
            }
            String actualSha = toHex(md.digest());
            if (!RelayHubUpdateCore.verifyDigestConstantTime(actualSha, expectedSha)) {
                throw new IOException("缓存安装包 SHA-256 复检失败，已清理，请重新下载");
            }
        }
        PackageManager pm = host.getPackageManager();
        PackageInfo selfInfo = getSelfPackageInfo(pm);
        PackageInfo archiveInfo = getArchivePackageInfo(pm, apkFile.getCanonicalPath());
        if (archiveInfo == null || archiveInfo.packageName == null) {
            throw new IOException("无法解析 APK 安装包元数据，已拒绝安装");
        }
        if (!host.getPackageName().equals(archiveInfo.packageName)) {
            throw new IOException("安装包包名不匹配，已拒绝安装");
        }
        if (!RelayHubUpdateCore.isUpgradeVersionCode(archiveInfo.getLongVersionCode(), selfInfo.getLongVersionCode())) {
            throw new IOException("安装包版本不高于当前版本，已阻止降级安装");
        }
        Set<String> selfCerts = extractSigningCertDigests(selfInfo);
        Set<String> archiveCerts = extractSigningCertDigests(archiveInfo);
        if (selfCerts.isEmpty() || !selfCerts.equals(archiveCerts)) {
            throw new IOException("安装包签名证书与当前应用不一致，已拒绝安装");
        }
    }

    private static void cleanupOldUpdateFiles(File updatesDir, File keepA, File keepB) {
        if (updatesDir == null || !updatesDir.isDirectory()) return;
        File[] files = updatesDir.listFiles();
        if (files == null) return;
        String keepAPath = keepA != null ? keepA.getAbsolutePath() : "";
        String keepBPath = keepB != null ? keepB.getAbsolutePath() : "";
        for (File f : files) {
            if (f == null || !f.isFile()) continue;
            String p = f.getAbsolutePath();
            if (p.equals(keepAPath) || p.equals(keepBPath)) continue;
            f.delete();
        }
    }

    private void launchInstaller(final File apkFile) {
        host.runOnUiThread(() -> {
            if (closed) return;
            try {
                if (!host.getPackageManager().canRequestPackageInstalls()) {
                    synchronized (stateLock) {
                        status = "permission_required";
                        message = "请先在系统设置中允许拾票安装未知应用，返回后再点「立即安装」";
                    }
                    emitState();
                    Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + host.getPackageName()));
                    host.startActivity(perm);
                    return;
                }
                Uri uri = FileProvider.getUriForFile(host, host.getPackageName() + ".fileprovider", apkFile);
                Intent install = new Intent(Intent.ACTION_VIEW);
                install.setDataAndType(uri, "application/vnd.android.package-archive");
                install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                host.startActivity(install);
            } catch (Exception e) {
                synchronized (stateLock) {
                    status = "error";
                    message = "调起系统安装器失败，可尝试使用浏览器下载";
                }
                emitState();
            }
        });
    }

    @JavascriptInterface
    public void openBrowser() {
        final String url;
        synchronized (stateLock) {
            url = downloadUrl;
        }
        if (!RelayHubUpdateCore.isTrustedUrl(url)) return;
        host.runOnUiThread(() -> {
            try {
                host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {
            }
        });
    }

    private static String readStreamUtf8(InputStream in, int maxBytes) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = s.read(buf)) != -1; ) {
                if (n == 0) continue;
                bos.write(buf, 0, n);
                if (bos.size() > maxBytes) throw new IOException("响应内容超出大小限制");
            }
            return bos.toString("UTF-8");
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", Integer.valueOf(b & 0xFF)));
        }
        return sb.toString();
    }

    public void close() {
        closed = true;
        worker.shutdownNow();
        final HttpsURLConnection c = activeConn;
        activeConn = null;
        if (c != null) {
            new Thread(() -> {
                try { c.disconnect(); } catch (Throwable ignored) {}
            }, "shipiao-updater-close").start();
        }
    }
}
