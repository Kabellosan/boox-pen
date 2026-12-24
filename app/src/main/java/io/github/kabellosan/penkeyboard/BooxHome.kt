package io.github.kabellosan.penkeyboard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Boox's own home screen (Library, Notes, Apps), found among the apps that can be
 * Home. Needed once Pen Home is the default: "go Home" would then land on us.
 */
object BooxHome {

    fun component(context: Context): ComponentName? {
        val homes = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_ALL)
            .map { it.activityInfo }
            .filter { it.packageName != context.packageName && it.packageName != "com.android.settings" }
        val pick = homes.firstOrNull { it.packageName.startsWith("com.onyx") } ?: homes.firstOrNull()
        return pick?.let { ComponentName(it.packageName, it.name) }
    }

    /** Opens Boox's home screen, or the default one if Boox's can't be found. */
    fun intent(context: Context): Intent {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        component(context)?.let { home.component = it }
        return home
    }
}
