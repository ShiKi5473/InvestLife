package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tw.com.investlife.data.ai.LocalModelStorageManager
import java.io.ByteArrayInputStream
import java.io.File

class LocalModelStorageManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun importFromStream_validLitertlmFile_storesAndRefreshesList() = runTest {
        val modelsDir = tempFolder.newFolder("on_device_models")
        val manager = LocalModelStorageManager(modelsDir)

        val payload = ByteArray(1024) { 0x42 }
        val result = manager.importFromStream(
            displayName = "../gemma-4-E2B-it.litertlm",
            inputStream = ByteArrayInputStream(payload),
        )

        assertTrue(result.isSuccess)
        val info = result.getOrThrow()
        assertEquals("gemma-4-E2B-it.litertlm", info.fileName)
        assertEquals(1024L, info.sizeBytes)
        assertEquals(1, manager.installedModels.value.size)
        assertFalse(File(modelsDir, "gemma-4-E2B-it.litertlm.tmp").exists())
    }

    @Test
    fun importFromStream_unsupportedExtensionOrEmpty_failsWithoutLeavingTemp() = runTest {
        val modelsDir = tempFolder.newFolder("on_device_models")
        val manager = LocalModelStorageManager(modelsDir)

        val wrongExt = manager.importFromStream(
            displayName = "model.bin",
            inputStream = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
        )
        assertTrue(wrongExt.isFailure)

        val emptyFile = manager.importFromStream(
            displayName = "empty.litertlm",
            inputStream = ByteArrayInputStream(ByteArray(0)),
        )
        assertTrue(emptyFile.isFailure)
        assertTrue(manager.installedModels.value.isEmpty())
        assertEquals(0, modelsDir.listFiles()?.size ?: 0)
    }

    @Test
    fun deleteModel_removesFileAndUpdatesState() = runTest {
        val modelsDir = tempFolder.newFolder("on_device_models")
        val manager = LocalModelStorageManager(modelsDir)

        manager.importFromStream(
            displayName = "gemma-4-E2B.litertlm",
            inputStream = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)),
        ).getOrThrow()
        assertEquals(1, manager.installedModels.value.size)

        assertTrue(manager.deleteModel("gemma-4-E2B.litertlm"))
        assertTrue(manager.installedModels.value.isEmpty())
        assertFalse(manager.deleteModel("gemma-4-E2B.litertlm"))
    }
}
