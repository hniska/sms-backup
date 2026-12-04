package se.niska.smsbackup.auth

import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest

object AuthErrors {
    /** Turns a Google sign-in error into a message that tells the user what to do. */
    fun explain(error: String, packageName: String, sha1: String?): String = when {
        error.contains("UNREGISTERED_ON_API_CONSOLE") || error.contains("DEVELOPER_ERROR") || error.startsWith("10:") ->
            "Google does not know this app. In Google Cloud, make an Android OAuth client with " +
                "package name $packageName and SHA-1 ${sha1 ?: "(unknown)"}. " +
                "After you make it, wait some minutes and try again."
        error.startsWith("16:") || error.contains("cancelled", ignoreCase = true) -> "Google sign-in was cancelled."
        else -> "Google sign-in failed: $error"
    }

    /** SHA-1 of the certificate that signed this APK, as "AA:BB:...". */
    fun signingSha1(context: Context): String? = try {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()?.let { cert ->
            MessageDigest.getInstance("SHA-1").digest(cert).joinToString(":") { "%02X".format(it) }
        }
    } catch (_: Exception) {
        null
    }
}
