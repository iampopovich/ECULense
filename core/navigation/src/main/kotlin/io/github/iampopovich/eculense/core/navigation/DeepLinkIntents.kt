package io.github.iampopovich.eculense.core.navigation

import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** PendingIntent that opens the app on a [DeepLinks] screen (MainActivity reads [DeepLinks.EXTRA_SCREEN]). */
object DeepLinkIntents {
    fun open(context: Context, screen: String, requestCode: Int): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            putExtra(DeepLinks.EXTRA_SCREEN, screen)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } ?: return null
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
