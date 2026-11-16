package com.airclip.airclip.share

import android.content.Context
import android.net.Uri

/** Best-effort attribution for explicit shares only; clipboard reads have no reliable source-app API. */
internal fun sharedFromAppName(context: Context, referrer: Uri?): String? {
    val packageName = referrer
        ?.takeIf { it.scheme == "android-app" }
        ?.host
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return null

    val label = runCatching {
        val app = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(app).toString().trim()
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
    return label.takeIf { shouldShowShareSourceApp(packageName, it, context.packageName) }
}

internal fun shouldShowShareSourceApp(packageName: String, label: String, ownPackageName: String): Boolean {
    if (packageName.isBlank() || packageName == ownPackageName || packageName.startsWith("com.android.")) return false
    val normalizedLabel = label.trim().lowercase()
    return normalizedLabel.isNotEmpty() && normalizedLabel != "files" &&
        !normalizedLabel.contains("file manager") && !normalizedLabel.contains("documentsui") &&
        normalizedLabel != "file browser"
}
