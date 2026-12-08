package app.trace.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every vetted file must be pinned, HTTPS, on Hugging Face, and carry both checksums. */
class CatalogTest {
    private val hex64 = Regex("^[0-9a-f]{64}$")
    private val hex128 = Regex("^[0-9a-f]{128}$")
    private val pinned = Regex("^https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+")

    @Test fun filesArePinnedAndHashed() {
        for (m in ModelCatalog.all) {
            assertTrue("${m.id} has no files", m.files.isNotEmpty())
            for (f in m.files) {
                assertTrue("${m.id}/${f.name} sha256", hex64.matches(f.sha256))
                assertTrue("${m.id}/${f.name} sha512", hex128.matches(f.sha512))
                assertTrue("${m.id}/${f.name} url not pinned: ${f.url}", pinned.matches(f.url))
                assertTrue("${m.id}/${f.name} url/name mismatch", f.url.endsWith("/" + f.name))
                assertTrue(f.size > 0)
            }
        }
    }

    @Test fun idsUniqueAndKindsRight() {
        assertEquals(ModelCatalog.all.size, ModelCatalog.all.map { it.id }.toSet().size)
        assertTrue(ModelCatalog.speech.all { it.runtime != ModelRuntime.LLAMA })
        assertTrue(ModelCatalog.cleanup.all { it.runtime == ModelRuntime.LLAMA })
        assertTrue(ModelCatalog.speech.filter { it.runtime == ModelRuntime.MOONSHINE }.all { it.moonshineArch > 0 && it.bundledAsset != null })
    }

    @Test fun parakeetHasAllFiles() {
        for (id in listOf("parakeet-tdt-v2", "parakeet-tdt-v3"))
            assertEquals(setOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
                ModelCatalog.byId(id)!!.files.map { it.name }.toSet())
    }
}
