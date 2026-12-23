/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.voice

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.localmodel.kit.LocalModelKit
import app.localmodel.kit.model.LocalModelCatalog
import app.localmodel.kit.storage.ModelStoragePermission
import app.localmodel.kit.storage.SharedModelStore
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelDownloader
import org.fcitx.fcitx5.android.input.voice.partialBytes

/** Register before the fragment is started. Permission prompts only follow explicit taps. */
internal class VoicePermissions(private val fragment: Fragment, private val refresh: () -> Unit) {
    private var microphoneBlocked = false
    private var storageBlocked = false

    init {
        fragment.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                val registry = fragment.savedStateRegistry
                val saved = registry.consumeRestoredStateForKey("voicePermissions")
                microphoneBlocked = saved?.getBoolean("microphoneBlocked") == true
                storageBlocked = saved?.getBoolean("storageBlocked") == true
                registry.registerSavedStateProvider("voicePermissions") {
                    Bundle().apply {
                        putBoolean("microphoneBlocked", microphoneBlocked)
                        putBoolean("storageBlocked", storageBlocked)
                    }
                }
            }
        })
    }

    private val microphone = fragment.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        microphoneBlocked = !granted && !fragment.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        refresh()
    }
    private val storage = fragment.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        storageBlocked = result.any { (permission, granted) ->
            !granted && !fragment.shouldShowRequestPermissionRationale(permission)
        }
        refresh()
    }

    val microphoneAction get() =
        if (microphoneBlocked) R.string.voice_microphone_settings else R.string.voice_microphone

    val canRecord get() = ContextCompat.checkSelfPermission(
        fragment.requireContext(), Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    private val hasAccess get() = ModelStoragePermission.hasSharedStorageAccess(fragment.requireContext())

    val canShare: Boolean get() {
        if (!hasAccess) return false
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.Q) return true
        val root = LocalModelKit.store().sharedRoot
        return try {
            (root.isDirectory || root.mkdirs()) && root.canWrite()
        } catch (_: SecurityException) {
            false
        }
    }

    val storageHint get() = when {
        canShare -> R.string.voice_storage_shared
        hasAccess -> R.string.voice_storage_unwritable
        else -> R.string.voice_input_model_storage_private
    }

    val storageAction get() = if (storageBlocked || hasAccess) R.string.voice_storage_settings
        else R.string.voice_input_model_storage_grant

    fun requestMicrophone() {
        if (microphoneBlocked) openSettings() else microphone.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun requestStorage() {
        if (storageBusy()) return
        if (!hasAccess && hasPrivateModels(LocalModelKit.store())) {
            AlertDialog.Builder(fragment.requireContext())
                .setMessage(R.string.voice_storage_switch_warning)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(storageAction) { _, _ -> launchStorage() }
                .show()
        } else launchStorage()
    }

    private fun storageBusy(): Boolean {
        if (!LocalVoiceModelDownloader.isUpdating()) return false
        Toast.makeText(fragment.requireContext(), R.string.voice_model_busy, Toast.LENGTH_LONG).show()
        return true
    }

    private fun launchStorage() {
        if (storageBusy()) return
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> openSettings(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            )
            storageBlocked || hasAccess -> openSettings()
            else -> storage.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    private val packageUri get() = Uri.fromParts("package", fragment.requireContext().packageName, null)

    private fun openSettings(vararg preferred: Intent) {
        for (intent in listOf(*preferred, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))) {
            try {
                fragment.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        Toast.makeText(fragment.requireContext(), R.string.voice_settings_unavailable, Toast.LENGTH_LONG).show()
    }
}

internal fun hasPrivateModels(store: SharedModelStore): Boolean {
    val privateStore = SharedModelStore(store.sharedRoot, store.privateRoot) { false }
    val sharedStore = SharedModelStore(store.sharedRoot, store.privateRoot) { true }
    return LocalModelCatalog.all.any { model ->
        (privateStore.isModelReady(model.id) && !sharedStore.isModelReady(model.id)) ||
            partialBytes(store.privateRoot.resolve(model.directoryName)) != null
    }
}
