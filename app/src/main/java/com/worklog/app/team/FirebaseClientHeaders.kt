package com.worklog.app.team

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * Package name and signing certificate (SHA-1) of this app. Google checks these headers when the
 * API key is restricted to Android apps, so a key copied from the APK does not work in another
 * app without extra effort. Firestore data is protected by the security rules, not by the key.
 */
fun firebaseClientHeaders(context: Context): Map<String, String> {
    val signature = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                .signatures?.firstOrNull()
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } ?: return emptyMap()
    val sha1 = MessageDigest.getInstance("SHA-1").digest(signature.toByteArray())
        .joinToString("") { "%02X".format(it) }
    return mapOf("X-Android-Package" to context.packageName, "X-Android-Cert" to sha1)
}
