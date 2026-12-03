package com.mineenglish.fieldbook;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import javax.net.ssl.HttpsURLConnection;

final class AppUpdates {
    static final String OPEN = "com.mineenglish.fieldbook.OPEN_UPDATES";
    static final String INSTALL_RESULT = "com.mineenglish.fieldbook.UPDATE_INSTALL_RESULT";
    static final String CONFIRM_INTENT = "com.mineenglish.fieldbook.CONFIRM_INSTALL";
    static final String RELEASE_CODE = "releaseCode";
    private static final String BASE_URL = "https://139.224.119.64/mine-english/";
    private static final String CHANNEL = "app_updates";
    private static final int JOB_ID = 31004;
    private static final int NOTIFICATION_ID = 31005;
    private static final long CHECK_INTERVAL = 60 * 60 * 1000L;
    private static final long FOREGROUND_COOLDOWN = 10 * 60 * 1000L;
    private static final long RETRY_COOLDOWN = 6 * CHECK_INTERVAL;
    private static AppUpdates singleton;

    private final Context context;
    final SharedPreferences state;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int installedCode;
    final String installedName;

    static synchronized AppUpdates get(Context context) {
        if (singleton == null) singleton = new AppUpdates(context.getApplicationContext());
        return singleton;
    }

    private AppUpdates(Context context) {
        this.context = context;
        state = context.getSharedPreferences("app-updates", Context.MODE_PRIVATE);
        try {
            PackageInfo packageInfo = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            installedCode = (int) versionOf(packageInfo);
            installedName = packageInfo.versionName;
        } catch (PackageManager.NameNotFoundException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    boolean autoInstall() { return state.getBoolean("auto", true); }
    void setAutoInstall(boolean enabled) { state.edit().putBoolean("auto", enabled).apply(); }
    boolean canInstall() { return context.getPackageManager().canRequestPackageInstalls(); }
    boolean hasUpdate() { return state.getInt("available", 0) > installedCode; }
    String releaseName() { return state.getString("releaseName", ""); }
    String notes() { return state.getString("changes", ""); }
    String status() { return state.getString("status", "尚未检查"); }

    List<UpdateHistory.Entry> history() {
        try {
            String saved = state.getString("history", "");
            if (!saved.isEmpty()) {
                List<UpdateHistory.Entry> cached = UpdateHistory.parse(new JSONArray(saved));
                if (!cached.isEmpty() && cached.get(0).code >= installedCode) return cached;
            }
        } catch (Exception error) {
            android.util.Log.w("MineEnglishUpdates", "Cannot read cached release history", error);
        }
        try (InputStream asset = context.getAssets().open("UpdateHistory.json")) {
            return UpdateHistory.parse(new JSONArray(new String(readSmallDocument(asset), StandardCharsets.UTF_8)));
        } catch (Exception error) {
            android.util.Log.w("MineEnglishUpdates", "Cannot read bundled release history", error);
            return Collections.emptyList();
        }
    }

    void schedule() {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler != null && scheduler.getPendingJob(JOB_ID) == null) {
            scheduler.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(context, UpdateCheckJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setPeriodic(CHECK_INTERVAL).build());
        }
        notifications().createNotificationChannel(
            new NotificationChannel(CHANNEL, "应用更新", NotificationManager.IMPORTANCE_DEFAULT));
    }

    void checkOnOpen() {
        long last = state.getLong("lastAttempt", 0);
        if (outsideCooldown(last, FOREGROUND_COOLDOWN)) enqueue(false, false, false, () -> true, null);
    }

    void backgroundCheck(BooleanSupplier running, Consumer<String> done) {
        enqueue(true, true, false, running, done);
    }

    void checkNow(Consumer<String> done) { enqueue(true, false, false, () -> true, done); }
    void installNow(Consumer<String> done) { enqueue(true, false, true, () -> true, done); }

    private void enqueue(boolean force, boolean background, boolean manualInstall, BooleanSupplier running, Consumer<String> done) {
        worker.execute(() -> {
            String result;
            try {
                result = run(force, background, manualInstall, running);
            } catch (Exception error) {
                android.util.Log.w("MineEnglishUpdates", "Update request failed", error);
                result = manualInstall ? "下载或校验失败，可重试" : "暂时无法检查更新";
                setStatus(result);
            }
            if (done != null) {
                String message = result;
                main.post(() -> done.accept(message));
            }
        });
    }

    private String run(boolean force, boolean background, boolean manualInstall, BooleanSupplier running) throws Exception {
        if (!running.getAsBoolean()) return status();
        if (sessionActive()) return status();
        long lastCheck = state.getLong("lastAttempt", 0);
        if (!force && !outsideCooldown(lastCheck, FOREGROUND_COOLDOWN)) return status();
        state.edit().putLong("lastAttempt", System.currentTimeMillis()).apply();
        setStatus(manualInstall ? "正在获取更新…" : "正在检查…");
        X509Certificate certificate = installedCertificate();
        UpdateRelease release = UpdateRelease.parse(getFeed(), context.getPackageName(), certificate);
        if (release.versionCode < Math.max(installedCode, state.getInt("highestSeen", 0))) {
            throw new IOException("服务器版本低于已验证的版本");
        }
        if (!release.history.isEmpty()) {
            state.edit().putString("history", release.history).apply();
        }
        if (release.versionCode == installedCode) {
            state.edit().remove("available").remove("releaseName").remove("changes")
                .putString("status", "已是最新版本").apply();
            notifications().cancel(NOTIFICATION_ID);
            return status();
        }
        state.edit().putInt("available", release.versionCode).putInt("highestSeen", release.versionCode)
            .putString("releaseName", release.versionName).putString("changes", release.changes)
            .putString("status", "发现新版本 " + release.versionName).apply();
        notifyRelease(release);

        boolean eligible = background && autoInstall()
            && state.getInt("declined", 0) != release.versionCode
            && (state.getInt("installAttemptVersion", 0) != release.versionCode
                || outsideCooldown(state.getLong("installAttempt", 0), RETRY_COOLDOWN));
        if (!manualInstall && !eligible) return status();
        if (!canInstall()) return "需允许此应用安装更新";
        if (!running.getAsBoolean()) return status();
        state.edit().putInt("installAttemptVersion", release.versionCode)
            .putLong("installAttempt", System.currentTimeMillis()).apply();
        return install(release, certificate, running, background);
    }

    private static boolean outsideCooldown(long last, long cooldown) {
        long elapsed = System.currentTimeMillis() - last;
        return elapsed < 0 || elapsed >= cooldown;
    }

    private boolean sessionActive() {
        int id = state.getInt("session", -1);
        if (id < 0) return false;
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        if (installer.getSessionInfo(id) != null
                && !outsideCooldown(state.getLong("sessionStarted", 0), 24 * CHECK_INTERVAL)) return true;
        try {
            if (installer.getSessionInfo(id) != null) installer.abandonSession(id);
        } catch (IllegalStateException | SecurityException ignored) {}
        clearSession();
        return false;
    }

    private byte[] getFeed() throws IOException {
        HttpsURLConnection connection = connect("update.json");
        try (InputStream in = response(connection)) {
            return readSmallDocument(in);
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readSmallDocument(InputStream in) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096];
            int count;
            while ((count = in.read(chunk)) != -1) {
                if (out.size() + count > UpdateRelease.MAX_FEED_SIZE) throw new IOException("更新清单过大");
                out.write(chunk, 0, count);
            }
            return out.toByteArray();
        }
    }

    private HttpsURLConnection connect(String filename) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(BASE_URL + filename).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("Accept-Encoding", "identity");
        return connection;
    }

    private InputStream response(HttpsURLConnection connection) throws IOException {
        int code = connection.getResponseCode();
        if (code != 200) throw new IOException("更新服务器返回 HTTP " + code);
        return connection.getInputStream();
    }

    private String install(UpdateRelease release, X509Certificate certificate, BooleanSupplier running, boolean background) throws Exception {
        File file = new File(context.getCacheDir(), "incoming-app-update.apk");
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        int id = -1;
        boolean committed = false;
        try {
            setStatus("正在下载 " + release.versionName + "…");
            byte[] buffer = new byte[32 * 1024];
            download(release, file, buffer, running);
            verifyApk(file, release, certificate);
            if (!running.getAsBoolean() || (background && !autoInstall())) {
                return setStatus("发现新版本 " + release.versionName);
            }
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(context.getPackageName());
            params.setSize(release.size);
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            id = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(id)) {
                try (OutputStream out = session.openWrite("base.apk", 0, release.size);
                     InputStream in = new FileInputStream(file)) {
                    int count;
                    while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                    session.fsync(out);
                }
                if (!state.edit().putInt("session", id).putLong("sessionStarted", System.currentTimeMillis())
                        .putString("status", "已提交给系统安装").commit()) {
                    throw new IOException("无法保存安装任务");
                }
                Intent callback = new Intent(context, UpdateInstallReceiver.class).setAction(INSTALL_RESULT)
                    .putExtra(RELEASE_CODE, release.versionCode);
                int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
                PendingIntent result = PendingIntent.getBroadcast(context, id, callback, PendingIntent.FLAG_UPDATE_CURRENT | mutable);
                session.commit(result.getIntentSender());
                committed = true;
                return status();
            }
        } finally {
            if (id >= 0 && !committed) {
                try { installer.abandonSession(id); } catch (IllegalStateException | SecurityException ignored) {}
                clearSession();
            }
            file.delete();
        }
    }

    private void download(UpdateRelease release, File file, byte[] buffer, BooleanSupplier running) throws Exception {
        HttpsURLConnection connection = connect(release.filename());
        long bytes = 0;
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (InputStream in = response(connection); OutputStream out = new FileOutputStream(file, false)) {
            int count;
            while ((count = in.read(buffer)) != -1) {
                bytes += count;
                if (bytes > release.size || !running.getAsBoolean()) throw new IOException("更新下载中断或大小不符");
                hash.update(buffer, 0, count);
                out.write(buffer, 0, count);
            }
        } finally {
            connection.disconnect();
        }
        if (bytes != release.size || !UpdateRelease.hex(hash.digest()).equals(release.sha256)) {
            throw new IOException("安装包 SHA-256 校验失败");
        }
    }

    private void verifyApk(File file, UpdateRelease release, X509Certificate installed) throws Exception {
        PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(file.getPath(), signatureFlags());
        if (archive == null || !context.getPackageName().equals(archive.packageName)
                || versionOf(archive) != release.versionCode || !release.versionName.equals(archive.versionName)
                || !MessageDigest.isEqual(installed.getEncoded(), signerOf(archive))) {
            throw new IOException("安装包版本或签名不匹配");
        }
    }

    @SuppressWarnings("deprecation")
    private static long versionOf(PackageInfo info) { return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode; }

    @SuppressWarnings("deprecation")
    private static int signatureFlags() {
        return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
    }

    @SuppressWarnings("deprecation")
    private static byte[] signerOf(PackageInfo info) throws IOException {
        android.content.pm.Signature[] keys = Build.VERSION.SDK_INT >= 28
            ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners()) : info.signatures;
        if (keys == null || keys.length != 1) throw new IOException("无法确定 APK 签名");
        return keys[0].toByteArray();
    }

    private X509Certificate installedCertificate() throws Exception {
        PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), signatureFlags());
        return (X509Certificate) CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(signerOf(info)));
    }

    private String setStatus(String message) {
        state.edit().putString("status", message).apply();
        return message;
    }

    private NotificationManager notifications() { return context.getSystemService(NotificationManager.class); }

    boolean canNotify() {
        return notifications().areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33
            || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED);
    }

    private void notifyRelease(UpdateRelease release) {
        if (!canNotify() || state.getInt("notified", 0) >= release.versionCode) return;
        Intent open = new Intent(context, MainActivity.class).setAction(OPEN)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(context, 24, open, PendingIntent.FLAG_IMMUTABLE);
        if (notifyUser("矿山工程英语 " + release.versionName + " 可更新", "点此查看更新说明和安装状态。", pending)) {
            state.edit().putInt("notified", release.versionCode).apply();
        }
    }

    private boolean notifyUser(String title, String description, PendingIntent open) {
        if (!canNotify()) return false;
        try {
            notifications().notify(NOTIFICATION_ID, new Notification.Builder(context, CHANNEL)
                .setContentTitle(title).setContentText(description).setContentIntent(open).setAutoCancel(true)
                .setSmallIcon(android.R.drawable.stat_sys_download_done).build());
            return true;
        } catch (SecurityException denied) {
            return false;
        }
    }

    boolean openConfirmation() {
        int id = state.getInt("session", -1);
        if (id < 0) return false;
        PendingIntent confirmation = PendingIntent.getActivity(context, id, new Intent(context, UpdateConfirmationActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE);
        if (confirmation == null) return false;
        try { confirmation.send(); return true; }
        catch (PendingIntent.CanceledException canceled) { return false; }
    }

    @SuppressWarnings("deprecation")
    void onInstallerResult(Intent intent) {
        int id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        if (id != state.getInt("session", -2)) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent systemPrompt = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (systemPrompt == null) return;
            Intent confirm = new Intent(context, UpdateConfirmationActivity.class).putExtra(CONFIRM_INTENT, systemPrompt);
            PendingIntent pending = PendingIntent.getActivity(context, id, confirm,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            setStatus("等待系统安装确认");
            notifyUser("更新已下载", "点此确认安装矿山工程英语更新。", pending);
            return;
        }
        clearSession();
        if (status == PackageInstaller.STATUS_SUCCESS) {
            packageReplaced();
        } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            state.edit().putInt("declined", intent.getIntExtra(RELEASE_CODE, 0))
                .putString("status", "已取消安装，可手动重试").apply();
        } else {
            setStatus("系统未完成安装，可手动重试");
        }
    }

    private void clearSession() {
        int id = state.getInt("session", -1);
        if (id >= 0) {
            PendingIntent pending = PendingIntent.getActivity(context, id, new Intent(context, UpdateConfirmationActivity.class),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (pending != null) pending.cancel();
        }
        state.edit().remove("session").remove("sessionStarted").apply();
    }

    void packageReplaced() {
        clearSession();
        if (!hasUpdate()) {
            state.edit().remove("available").remove("releaseName").remove("changes").remove("lastAttempt")
                .putString("status", "更新已安装").apply();
            notifications().cancel(NOTIFICATION_ID);
        }
        schedule();
    }
}
