package io.celox.leitstand.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Android ends the app when it replaces it; this runs in the new version. Only after our own update
 * (not a manual install) it says that the update happened. MY_PACKAGE_REPLACED is sent to this
 * package only, so the receiver is not exported.
 */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (SelfUpdateMarker.consume(context)) UpdateChecker.notifyUpdated(context)
    }
}
