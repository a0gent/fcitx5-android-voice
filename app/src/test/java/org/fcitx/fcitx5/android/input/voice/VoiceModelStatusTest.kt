/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import app.localmodel.kit.download.DownloadProgress
import app.localmodel.kit.download.DownloadState
import app.localmodel.kit.download.SharedModelDownloader
import app.localmodel.kit.storage.SharedModelStore
import org.fcitx.fcitx5.android.ui.voice.hasPrivateModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class VoiceModelStatusTest {
    @get:Rule val temp = TemporaryFolder()
    private val model = LocalVoiceModelOption.SenseVoiceSmall

    private fun install(directory: File) {
        directory.mkdirs()
        for (entry in model.catalogModel.expectedContent()) {
            RandomAccessFile(directory.resolve(entry.name), "rw").use { it.setLength(entry.bytes) }
        }
    }

    @Test
    fun restartedDownloadCanBeClearedWithoutRemovingAnInstalledModel() {
        val directory = temp.newFolder()
        val part = directory.resolve("model.int8.onnx.part").apply { writeBytes(ByteArray(42)) }
        val status = VoiceModelStatus.resolve(false, null, partialBytes(directory), 100)
        assertEquals(DownloadState.PAUSED, status.state)
        assertEquals(42, status.percent)
        assertTrue(status.canCleanUp)
        install(directory)
        assertTrue(VoiceModelStatus.resolve(true, null, partialBytes(directory)).canCleanUp)
        assertTrue(removeModelFiles(directory, model, partialOnly = true))
        assertFalse(part.exists())
        assertTrue(model.catalogModel.expectedContent().all { directory.resolve(it.name).exists() })
        assertTrue(removeModelFiles(directory, model, partialOnly = false))
        assertFalse(model.catalogModel.expectedContent().any { directory.resolve(it.name).exists() })
    }

    @Test
    fun cleanupReclaimsIncompleteMultiFileDownload() {
        val directory = temp.newFolder()
        val first = directory.resolve(model.catalogModel.files.first().name).apply { writeText("unfinished") }
        val part = directory.resolve("tokens.txt.part").apply { createNewFile() }
        assertTrue(VoiceModelStatus.resolve(false, null, partialBytes(directory)).canCleanUp)
        assertTrue(removeModelFiles(directory, model, partialOnly = true))
        assertFalse(first.exists())
        assertFalse(part.exists())
        assertFalse(VoiceModelStatus.resolve(false, null, partialBytes(directory)).canCleanUp)
    }

    @Test
    fun aLockedModelCannotBeDeletedOrCleaned() {
        val directory = temp.newFolder()
        val part = directory.resolve("tokens.txt.part").apply { writeText("pending") }
        RandomAccessFile(directory.resolve(SharedModelDownloader.LOCK_FILE_NAME), "rw").use { file ->
            file.channel.lock().use {
                assertFalse(removeModelFiles(directory, model, partialOnly = true))
                assertFalse(removeModelFiles(directory, model, partialOnly = false))
                assertEquals("pending", part.readText())
            }
        }
        assertTrue(removeModelFiles(directory, model, partialOnly = true))
        assertFalse(part.exists())
    }

    @Test
    fun cleanupIsUnavailableDuringTransferAndVerification() {
        for (state in listOf(DownloadState.DOWNLOADING, DownloadState.VERIFYING, DownloadState.EXTRACTING)) {
            assertFalse(VoiceModelStatus.resolve(false, progress(state), 12).canCleanUp)
        }
        for (state in listOf(DownloadState.PAUSED, DownloadState.ERROR)) {
            assertTrue(VoiceModelStatus.resolve(false, progress(state)).canCleanUp)
        }
    }

    @Test
    fun removalExcludesQueuedAndActiveDownloadsInBothDirections() {
        var active = true
        val operations = ModelOperations { active }
        assertFalse(operations.beginRemoval())
        active = false
        assertTrue(operations.beginDownload("asr"))
        assertTrue(operations.beginDownload("translation"))
        operations.endDownload("asr")
        assertFalse(operations.beginRemoval())
        operations.endDownload("translation")
        assertTrue(operations.beginRemoval())
        assertFalse(operations.beginRemoval())
        assertFalse(operations.beginDownload("asr"))
        operations.endRemoval()
        assertFalse(operations.busy())
        assertTrue(operations.beginDownload("asr"))
    }

    @Test
    fun warnBeforeSwitchingAwayFromPrivateModelsOrPartialDownloads() {
        val store = SharedModelStore(temp.newFolder(), temp.newFolder()) { false }
        assertFalse(hasPrivateModels(store))
        val name = model.catalogModel.directoryName
        install(store.privateRoot.resolve(name))
        assertTrue(hasPrivateModels(store))
        install(store.sharedRoot.resolve(name))
        assertFalse(hasPrivateModels(store))
        store.privateRoot.resolve(name).resolve("tokens.txt.part").createNewFile()
        assertTrue(hasPrivateModels(store))
    }

    private fun progress(state: DownloadState) =
        DownloadProgress(VoicePostProcessingModel.Default.id, 100L, 42L, state, "")

    @Test
    fun installedFilesOverrideStaleDownloadHistory() {
        assertTrue(VoiceModelStatus.resolve(true, null).ready)
        assertTrue(VoiceModelStatus.resolve(true, progress(DownloadState.ERROR)).ready)
        assertEquals(DownloadState.IDLE, VoiceModelStatus.resolve(false, progress(DownloadState.DONE)).state)
        assertEquals(DownloadState.IDLE, VoiceModelStatus.resolve(false, null).state)
    }

    @Test
    fun showProgressAndAllowRecovery() {
        val downloading = VoiceModelStatus.resolve(false, progress(DownloadState.DOWNLOADING))
        assertEquals(42, downloading.percent)
        assertFalse(VoiceModelStatus.resolve(true, progress(DownloadState.VERIFYING)).ready)
        for (phase in listOf(DownloadState.PAUSED, DownloadState.ERROR)) {
            assertEquals(phase, VoiceModelStatus.resolve(false, progress(phase)).state)
        }
    }
}
