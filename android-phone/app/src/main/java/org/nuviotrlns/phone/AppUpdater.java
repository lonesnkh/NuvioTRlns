package org.nuviotrlns.phone;

import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.os.Build;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.security.MessageDigest;
import java.util.Collections;

final class AppUpdater {
    private final Context context;

    AppUpdater(Context context) { this.context = context.getApplicationContext(); }

    boolean configured() {
        return !BuildConfig.UPDATE_CHANNEL.trim().isEmpty() && !BuildConfig.UPDATE_PUBLIC_KEY.trim().isEmpty();
    }

    ReleaseManifest.Release check() throws Exception {
        if (!configured()) return null;
        URI channel = EndpointPolicy.https(BuildConfig.UPDATE_CHANNEL);
        PackageInfo installed = context.getPackageManager().getPackageInfo(context.getPackageName(), flags());
        return ReleaseManifest.verify(HttpJson.request(channel, null, Collections.emptyMap()), channel,
                BuildConfig.UPDATE_PUBLIC_KEY, context.getPackageName(), version(installed), System.currentTimeMillis() / 1000);
    }

    Intent prepareInstallation(ReleaseManifest.Release release) throws Exception {
        release.requireCurrent(System.currentTimeMillis() / 1000);
        File directory = new File(context.getCacheDir(), "updates");
        if (!directory.isDirectory() && !directory.mkdir()) throw new IOException("Güncelleme alanı oluşturulamadı.");
        HttpURLConnection connection = HttpJson.open(release.apk());
        File candidateFile = null;
        boolean approved = false;
        try {
            if (connection.getResponseCode() != 200 ||
                    (connection.getContentLengthLong() >= 0 && connection.getContentLengthLong() != release.bytes())) {
                throw new IOException("Güncelleme dosyası doğrulanamadı.");
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long length = 0;
            candidateFile = File.createTempFile("update-", ".apk", directory);
            long started = android.os.SystemClock.elapsedRealtime();
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(candidateFile)) {
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    length += count;
                    if (length > release.bytes()) throw new IOException("Güncelleme dosyası çok büyük.");
                    if (android.os.SystemClock.elapsedRealtime() - started > 120_000) throw new IOException("Güncelleme zaman aşımına uğradı.");
                    output.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                }
            }
            if (length != release.bytes() || !MessageDigest.isEqual(digest.digest(), decodeHex(release.sha256()))) {
                throw new SecurityException("APK SHA-256 özeti eşleşmiyor.");
            }
            release.requireCurrent(System.currentTimeMillis() / 1000);
            PackageManager manager = context.getPackageManager();
            PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags());
            PackageInfo candidate = manager.getPackageArchiveInfo(candidateFile.getAbsolutePath(), flags());
            if (candidate == null || !context.getPackageName().equals(candidate.packageName)
                    || version(candidate) != release.version() || version(candidate) <= version(installed)
                    || !sameSigner(installed, candidate)) throw new SecurityException("APK kimliği, sürümü veya imzası eşleşmiyor.");
            Intent installer = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(FileProvider.getUriForFile(context, context.getPackageName() + ".updates", candidateFile),
                            "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            installer.setComponent(systemInstaller(manager, installer));
            approved = true;
            return installer;
        } finally {
            connection.disconnect();
            if (!approved && candidateFile != null) candidateFile.delete();
        }
    }

    private static ComponentName systemInstaller(PackageManager manager, Intent installer) throws IOException {
        int system = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
        for (ResolveInfo handler : manager.queryIntentActivities(installer, PackageManager.MATCH_DEFAULT_ONLY)) {
            if (handler.activityInfo != null && (handler.activityInfo.applicationInfo.flags & system) != 0) {
                return new ComponentName(handler.activityInfo.packageName, handler.activityInfo.name);
            }
        }
        throw new IOException("Android paket yükleyicisi bulunamadı.");
    }

    @SuppressWarnings("deprecation")
    private static int flags() {
        return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
    }

    @SuppressWarnings("deprecation")
    private static long version(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28
                ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners()) : info.signatures;
    }

    private static boolean sameSigner(PackageInfo installed, PackageInfo candidate) {
        Signature[] left = signers(installed), right = signers(candidate);
        return left != null && right != null && left.length == 1 && right.length == 1 &&
                MessageDigest.isEqual(left[0].toByteArray(), right[0].toByteArray());
    }

    private static byte[] decodeHex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return result;
    }
}
