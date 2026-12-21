/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import app.localmodel.kit.LocalModelKit
import app.localmodel.kit.LocalModelKitConfig
import app.localmodel.kit.peer.PeerEntry
import app.localmodel.kit.peer.PeerRegistry
import org.fcitx.fcitx5.android.BuildConfig

/**
 * Wires Fcitx5 Voice into local-model-kit: shared `/sdcard/LocalAIModels` storage, the
 * kit downloader and, as the top-priority host, the AIDL engine host service.
 */
internal object VoiceLocalModelKit {
    /** Package the kit's built-in registry uses for this IME. */
    const val RegistryPackage = "org.fcitx.fcitx5.android.voice"

    /** Host priority of the IME; smaller wins (Flash Translate is 20). */
    const val HostPriority = 10

    fun init(context: Context) {
        LocalModelKit.init(context, config(context.packageName, BuildConfig.DEBUG))
    }

    /**
     * This fork ships as `org.fcitx.fcitx5.android.voice` (`.debug` for debug builds), which
     * the kit's built-in registry does not list. Without a self entry the kit would rank the
     * IME at `Int.MAX_VALUE` and defer to Flash Translate, inverting "IME > translator".
     * The self entry reuses the built-in Fcitx5 certificate fingerprint; it is only used for
     * our own priority and display name, never to authorize ourselves.
     */
    fun config(packageName: String, debug: Boolean): LocalModelKitConfig =
        LocalModelKitConfig(
            engineProvider = VoiceLocalEngineProvider,
            allowDebugSelfSigned = debug,
            extraPeers = listOfNotNull(selfPeer(packageName))
        )

    fun selfPeer(packageName: String): PeerEntry? {
        if (PeerRegistry.builtins.any { it.packageName == packageName }) return null
        val builtin = PeerRegistry.builtins.firstOrNull { it.packageName == RegistryPackage }
        return PeerEntry(
            packageName = packageName,
            priority = builtin?.priority ?: HostPriority,
            displayName = builtin?.displayName ?: "Fcitx5 语音输入法",
            sha256 = builtin?.sha256 ?: ""
        )
    }
}
