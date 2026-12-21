/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
// TODO(TEMP-MIGRATION): Remove after Albert completes on-device SD card migration
package org.fcitx.fcitx5.android.input.voice

import app.localmodel.kit.model.LocalModel
import app.localmodel.kit.model.ModelCategory
import app.localmodel.kit.model.ModelFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class TempSdCardModelMigrationTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val asrBytes = ByteArray(300_000) { (it % 251).toByte() }
    private val tokenBytes = "a 1\nb 2\n".toByteArray()
    private val llmBytes = ByteArray(200_000) { (it % 13).toByte() }

    private val asr = model("sense-voice-small-int8", "sense", "model.int8.onnx" to asrBytes, "tokens.txt" to tokenBytes)
    private val llm = model("plamo-3-translate-0.8b-q4-k-m", "plamo", "plamo.gguf" to llmBytes)

    private val legacy by lazy { temp.newFolder("files", "models") }
    private val shared by lazy { File(temp.root, "sdcard/LocalAIModels") }

    private fun migrator(free: Long = Long.MAX_VALUE) = LegacyModelMigrator(legacy, shared, listOf(asr, llm)) { free }

    @Test
    fun nothingToMigrateHidesTheBanner() {
        assertTrue(migrator().scan().isEmpty())
        File(legacy, "unrelated").mkdirs()
        File(legacy, "sense").mkdirs()
        assertTrue(migrator().scan().isEmpty())
    }

    @Test
    fun completeModelsMoveVerifiedAndTheLegacyCopyIsRemoved() {
        install(legacy, asr, "model.int8.onnx" to asrBytes, "tokens.txt" to tokenBytes)
        install(legacy, llm, "plamo.gguf" to llmBytes)
        val scan = migrator().scan()
        assertEquals(listOf(asr, llm), scan.map { it.model })
        assertEquals(asr.totalBytes, scan.first().bytesToCopy)

        val reported = mutableListOf<Long>()
        val result = migrator().migrate { model, copied, _ -> if (model == asr) reported += copied }

        assertTrue(result.success)
        assertEquals(listOf(asr, llm), result.migrated)
        assertTrue(File(shared, "sense/model.int8.onnx").readBytes().contentEquals(asrBytes))
        assertTrue(File(shared, "sense/tokens.txt").readBytes().contentEquals(tokenBytes))
        assertTrue(File(shared, "plamo/plamo.gguf").readBytes().contentEquals(llmBytes))
        assertFalse(File(legacy, "sense").exists())
        assertFalse(File(legacy, "plamo").exists())
        assertEquals(asr.totalBytes, reported.last())
        assertTrue(shared.walk().none { it.name.endsWith(LegacyModelMigrator.STAGING) })
        assertTrue(migrator().scan().isEmpty())
    }

    @Test
    fun modelsAlreadyOnTheSdCardOnlyLoseTheirLegacyDuplicate() {
        install(legacy, llm, "plamo.gguf" to llmBytes)
        install(shared, llm, "plamo.gguf" to llmBytes)
        val shareStamp = File(shared, "plamo/plamo.gguf").lastModified()
        assertEquals(0L, migrator().scan().single().bytesToCopy)

        assertTrue(migrator().migrate().success)
        assertFalse(File(legacy, "plamo").exists())
        assertEquals(shareStamp, File(shared, "plamo/plamo.gguf").lastModified())
    }

    @Test
    fun aCorruptSharedCopyIsReplacedByTheVerifiedLegacyFile() {
        install(legacy, llm, "plamo.gguf" to llmBytes)
        install(shared, llm, "plamo.gguf" to ByteArray(llmBytes.size))
        assertTrue(migrator().migrate().success)
        assertTrue(File(shared, "plamo/plamo.gguf").readBytes().contentEquals(llmBytes))
    }

    @Test
    fun aCorruptLegacyFileIsKeptAndReportedWhileOtherModelsMigrate() {
        val corrupt = asrBytes.copyOf().also { it[42] = (it[42] + 1).toByte() }
        install(legacy, asr, "model.int8.onnx" to corrupt, "tokens.txt" to tokenBytes)
        install(legacy, llm, "plamo.gguf" to llmBytes)

        val result = migrator().migrate()

        assertFalse(result.success)
        assertEquals(listOf(llm), result.migrated)
        assertTrue(result.failures.getValue(asr).contains("model.int8.onnx"))
        assertTrue(File(legacy, "sense/model.int8.onnx").readBytes().contentEquals(corrupt))
        assertFalse(File(shared, "sense/model.int8.onnx").exists())
        assertTrue(shared.walk().none { it.name.endsWith(LegacyModelMigrator.STAGING) })
        assertTrue(File(shared, "plamo/plamo.gguf").isFile)
    }

    @Test
    fun interruptedDownloadsAreCarriedOverForResume() {
        val dir = File(legacy, "plamo").apply { mkdirs() }
        File(dir, "plamo.gguf.part").writeBytes(llmBytes.copyOf(70_000))

        val scan = migrator().scan().single()
        assertEquals(70_000L, scan.bytesToCopy)
        assertTrue(migrator().migrate().success)

        assertEquals(70_000L, File(shared, "plamo/plamo.gguf.part").length())
        assertFalse(File(shared, "plamo/plamo.gguf").exists())
        assertFalse(dir.exists())
    }

    @Test
    fun insufficientSpaceLeavesEverythingUntouched() {
        install(legacy, llm, "plamo.gguf" to llmBytes)
        val result = migrator(free = 1024).migrate()
        assertFalse(result.success)
        assertTrue(result.failures.getValue(llm).contains("空间不足"))
        assertTrue(File(legacy, "plamo/plamo.gguf").isFile)
        assertFalse(File(shared, "plamo/plamo.gguf").exists())
    }

    @Test
    fun theProductionMigrationCoversSenseVoiceAndPlamoFirst() {
        val ids = listOf(LocalVoiceModelOption.SenseVoiceSmall, VoicePostProcessingModel.Plamo).map { it.catalogModel.directoryName }
        assertEquals(listOf("sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17", "plamo-3-translate-0.8b-q4-k-m"), ids)
    }

    private fun model(id: String, dir: String, vararg files: Pair<String, ByteArray>) = LocalModel(
        id = id,
        category = ModelCategory.ASR,
        displayName = id,
        description = "",
        directoryName = dir,
        files = files.map { (name, bytes) -> ModelFile(name, bytes.size.toLong(), sha256(bytes), "https://example.invalid/$name") }
    )

    private fun install(root: File, model: LocalModel, vararg files: Pair<String, ByteArray>) {
        val dir = File(root, model.directoryName).apply { mkdirs() }
        files.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
