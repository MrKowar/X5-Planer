package com.example.x5planer;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;

import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

// Защита приложения:
// 1) isGenuine — APK подписан нашим ключом. Пересобранная копия (с вырезанной проверкой подписки) подписана
//    чужим ключом, у неё другой отпечаток — такая копия не запускается.
// 2) ensureSignedIn — анонимный вход в Firebase. Без него база (после включения правил) не пустит ни читать, ни писать.
final class SecurityGuard {
    // SHA-256 сертификата, которым подписываются все выпуски X5 Planer
    private static final String RELEASE_CERT_SHA256 = "39cf320ca294a15b36a5c96994022aa8db918fca8cd4fe5c9d074459acdc292e";

    private SecurityGuard() {}

    static boolean isGenuine(Context ctx) {
        try {
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi.signingInfo == null) return false;
                sigs = pi.signingInfo.hasMultipleSigners() ? pi.signingInfo.getApkContentsSigners() : pi.signingInfo.getSigningCertificateHistory();
            } else {
                PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES);
                sigs = pi.signatures;
            }
            if (sigs == null) return false;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (Signature s : sigs) {
                byte[] d = md.digest(s.toByteArray());
                StringBuilder sb = new StringBuilder();
                for (byte b : d) sb.append(String.format("%02x", b));
                if (RELEASE_CERT_SHA256.equals(sb.toString())) return true;
            }
            return false;
        } catch (Exception e) {
            // Не смогли проверить (очень старая прошивка) — не мешаем работать
            return true;
        }
    }

    // Не блокирует: вход завершится в фоне, Firebase сам дошлёт записи, когда пропуск будет готов
    static void ensureSignedIn() {
        try {
            FirebaseAuth auth = FirebaseAuth.getInstance();
            if (auth.getCurrentUser() == null) auth.signInAnonymously();
        } catch (Exception ignored) {}
    }

    // Для фоновой работы (SyncWorker): ждём пропуск до 20 секунд
    static void ensureSignedInBlocking() {
        try {
            FirebaseAuth auth = FirebaseAuth.getInstance();
            if (auth.getCurrentUser() == null) Tasks.await(auth.signInAnonymously(), 20, TimeUnit.SECONDS);
        } catch (Exception ignored) {}
    }
}
