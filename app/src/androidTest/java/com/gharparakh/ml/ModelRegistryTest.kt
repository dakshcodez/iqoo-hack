package com.gharparakh.ml

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gharparakh.data.Hashing
import com.gharparakh.vision.android.CrackClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The bundled crack model must load even when an older or cut-short copy is cached on the phone. */
@RunWith(AndroidJUnit4::class)
class ModelRegistryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val registry = ModelRegistry(context)
    private val cached = File(File(context.noBackupFilesDir, "models"), CrackClassifier.FILE)

    @Test
    fun staleCachedCopyIsReplaced() {
        cached.parentFile!!.mkdirs()
        cached.writeText("an older model")

        val file = registry.resolve(CrackClassifier.FILE, CrackClassifier.INFO)

        assertNotNull(file)
        assertEquals(CrackClassifier.INFO.sha256, Hashing.sha256Hex(file!!))
    }

    @Test
    fun wrongExpectedHashIsRefused() {
        val info = CrackClassifier.INFO.copy(sha256 = "0".repeat(64))
        assertNull(registry.resolve(CrackClassifier.FILE, info))
    }
}
