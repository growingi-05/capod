package eu.darken.capod.common.music

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.Collator
import javax.inject.Inject
import javax.inject.Singleton

/** What the installed apps declare about playing media. */
@Singleton
class MediaApps @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    data class App(val packageName: String, val label: String)

    private val packageManager: PackageManager get() = context.packageManager

    /** Apps with a launcher icon that take media buttons, can be browsed for media, or are declared as audio apps. */
    fun installed(): List<App> {
        val controllable = buildSet {
            packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
                .mapTo(this) { it.activityInfo.packageName }
            packageManager.queryIntentServices(Intent(MEDIA_BROWSER_ACTION), 0)
                .mapTo(this) { it.serviceInfo.packageName }
        }
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val collator = Collator.getInstance()
        return packageManager.queryIntentActivities(launcherIntent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName && !it.isGame() }
            .filter { it.packageName in controllable || it.category == ApplicationInfo.CATEGORY_AUDIO }
            .map { App(it.packageName, packageManager.getApplicationLabel(it).toString()) }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    fun isInstalled(packageName: String): Boolean = appInfo(packageName) != null

    fun labelOf(packageName: String): String =
        appInfo(packageName)?.let { packageManager.getApplicationLabel(it).toString() } ?: packageName

    fun iconOf(packageName: String): Drawable? = try {
        packageManager.getApplicationIcon(packageName)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    fun isGame(packageName: String): Boolean = appInfo(packageName)?.isGame() == true

    fun isMusicApp(packageName: String): Boolean =
        appInfo(packageName)?.category == ApplicationInfo.CATEGORY_AUDIO || browserService(packageName) != null

    fun browserService(packageName: String): ComponentName? = packageManager
        .queryIntentServices(Intent(MEDIA_BROWSER_ACTION).setPackage(packageName), 0)
        .firstOrNull { it.serviceInfo.exported }
        ?.let { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }

    fun mediaButtonReceiver(packageName: String): ComponentName? = packageManager
        .queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(packageName), 0)
        .firstOrNull { it.activityInfo.exported }
        ?.let { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }

    private fun appInfo(packageName: String): ApplicationInfo? = try {
        packageManager.getApplicationInfo(packageName, 0)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    @Suppress("DEPRECATION")
    private fun ApplicationInfo.isGame(): Boolean =
        category == ApplicationInfo.CATEGORY_GAME || flags and ApplicationInfo.FLAG_IS_GAME != 0

    companion object {
        const val MEDIA_BROWSER_ACTION = "android.media.browse.MediaBrowserService"
    }
}
