package dev.tempus.app

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Where genuine copies (and the apps Signum relies on) come from. One place, so links never disagree. */
object Official {
    const val PROJECT_PAGE = "https://github.com/AemiliusXIV/Signum"

    const val NOTICE_TITLE = "Please read this first"
    const val NOTICE_SUBTITLE = "Make sure you have a genuine copy"
    const val NOTICE_BODY =
        "Signum is free. It will never cost money.\n\n" +
            "If you paid for it, or downloaded it from anywhere other than the official page below, " +
            "you don't have a genuine copy. A build from another source could contain malware or quietly " +
            "track what you watch. Please stop and get it from the official page instead.\n\n" +
            "The only official download is:"

    const val VLC_PACKAGE = "org.videolan.vlc"

    /** Syncthing-Fork from Play, from F-Droid, and the retired original app. */
    private val SYNCTHING_PACKAGES = listOf(
        "com.github.catfriend1.syncthingandroid",
        "com.github.catfriend1.syncthingfork",
        "com.nutomic.syncthingandroid",
    )

    fun isInstalled(context: Context, pkg: String) = runCatching {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false) // NameNotFoundException: not installed

    fun hasVlc(context: Context) = isInstalled(context, VLC_PACKAGE)
    fun hasSyncthing(context: Context) = SYNCTHING_PACKAGES.any { isInstalled(context, it) }

    fun open(context: Context, url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** The store page in the Play Store app, or the web page when there's no Play Store. */
    fun openStore(context: Context, pkg: String) {
        val app = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(app) }
            .onFailure { open(context, "https://play.google.com/store/apps/details?id=$pkg") }
    }
}
