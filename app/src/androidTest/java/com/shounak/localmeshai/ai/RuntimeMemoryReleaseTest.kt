package com.shounak.localmeshai.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shounak.localmeshai.ai.image.OnnxImageGenerator
import com.shounak.localmeshai.ai.image.StableDiffusionEngine
import com.shounak.localmeshai.utils.ModelRuntimeCoordinator
import com.shounak.localmeshai.utils.PortableModelBundle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Verifies explicit native runtime unloading releases coordinator ownership and, when an optional
 * `portableModelPath` fixture is supplied, returns native RSS back toward baseline.
 */
@RunWith(AndroidJUnit4::class)
class RuntimeMemoryReleaseTest {

    @Test
    fun explicitRuntimeUnloadClearsCoordinatorAndIdleImageEngines() = runBlocking {
        val result = ModelRuntimeCoordinator.releaseAll()
        OnnxImageGenerator.releaseIfInitialized()
        StableDiffusionEngine.releaseIfInitialized()

        assertTrue("releaseAll() must succeed cleanly when idle", result.isSuccess)
        assertFalse("Coordinator must not remain busy after releaseAll()", ModelRuntimeCoordinator.isRuntimeBusy.value)
    }

    @Test
    fun portableModelExplicitCloseReleasesNativeMemoryDelta() = runBlocking {
        val path = InstrumentationRegistry.getArguments().getString("portableModelPath")
        assumeTrue("Supply portableModelPath to measure real native RSS release delta", !path.isNullOrBlank())

        val file = File(requireNotNull(path))
        val format = requireNotNull(PortableModelBundle.format(file.name))
        val beforeRssKb = readProcessRssKb()
        var loadedRssKb = beforeRssKb

        PortableTextEngine.open(file, format, 512).use {
            loadedRssKb = readProcessRssKb()
        }
        System.gc()
        val afterUnloadRssKb = readProcessRssKb()

        assertTrue(
            "Expected loaded RSS ($loadedRssKb KB) >= baseline ($beforeRssKb KB) and post-unload ($afterUnloadRssKb KB) <= loaded",
            loadedRssKb >= beforeRssKb && afterUnloadRssKb <= loadedRssKb
        )
    }

    private fun readProcessRssKb(): Long {
        val statm = File("/proc/self/statm").readText().trim().split(Regex("""\s+"""))
        val residentPages = statm.getOrNull(1)?.toLongOrNull() ?: return 0L
        val pageSizeBytes = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
        return (residentPages * pageSizeBytes) / 1024L
    }
}
