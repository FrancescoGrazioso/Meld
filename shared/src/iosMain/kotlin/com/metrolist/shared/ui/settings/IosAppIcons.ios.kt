package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.meld.branding.MeldAppIcon
import com.meld.branding.meldAppIcon
import com.meld.branding.meldAppIconChoices
import com.metrolist.shared.settings.Settings
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.alternateIconName
import platform.UIKit.setAlternateIconName
import platform.UIKit.supportsAlternateIcons

/** The default icon is the primary asset, which UIKit selects with a null name. */
private val MeldAppIcon.assetName: String? get() = name.takeUnless { this == MeldAppIcon.DEFAULT }

private object IosAppIconSelection {
    private var changing = false

    /** The latest change requested while another one was running. */
    private var pending: (() -> Unit)? = null

    fun sync() {
        if (changing) return
        // iOS can report no alternate icon while one is showing, so null does not replace the saved selection.
        val actualName = UIApplication.sharedApplication.alternateIconName ?: return
        val actualIcon = MeldAppIcon.entries.firstOrNull { it.assetName == actualName } ?: return
        Settings.shared.appIcon = actualIcon.name
    }

    fun select(
        name: String,
        onError: () -> Unit,
    ) {
        val icon = MeldAppIcon.entries.firstOrNull { it.name == name } ?: return
        apply(icon) { succeeded ->
            if (succeeded) {
                Settings.shared.appIcon = icon.name
            } else {
                sync()
                onError()
            }
        }
    }

    private fun apply(
        icon: MeldAppIcon,
        onComplete: (succeeded: Boolean) -> Unit,
    ) {
        val application = UIApplication.sharedApplication
        if (!application.supportsAlternateIcons) return
        if (changing) {
            pending = { apply(icon, onComplete) }
            return
        }
        changing = true
        application.setAlternateIconName(icon.assetName) { error ->
            // UIKit may invoke completion away from the main thread.
            NSOperationQueue.mainQueue.addOperationWithBlock {
                changing = false
                onComplete(error == null)
                val next = pending
                pending = null
                next?.invoke()
            }
        }
    }
}

/** Follows the icon iOS reports for as long as the app is open, whichever screen is showing. */
@Composable
internal fun IosAppIconSyncEffect() {
    DisposableEffect(Unit) {
        IosAppIconSelection.sync()
        val observer =
            NSNotificationCenter.defaultCenter.addObserverForName(
                UIApplicationDidBecomeActiveNotification,
                null,
                NSOperationQueue.mainQueue,
            ) { IosAppIconSelection.sync() }
        onDispose { NSNotificationCenter.defaultCenter.removeObserver(observer) }
    }
}

@Composable
actual fun rememberIosAppIconActions(onError: () -> Unit): IosAppIconActions {
    val latestError = rememberUpdatedState(onError)
    val supported = remember { UIApplication.sharedApplication.supportsAlternateIcons }
    val choices = if (supported) meldAppIconChoices() else emptyList()
    // Meld: the label of the icon in use, read the way the settings page reads it.
    val selectedIconLabel = choices.firstOrNull { it.id == Settings.shared.meldAppIcon.name }?.label
    return IosAppIconActions(choices, selectedIconLabel) { IosAppIconSelection.select(it) { latestError.value() } }
}
