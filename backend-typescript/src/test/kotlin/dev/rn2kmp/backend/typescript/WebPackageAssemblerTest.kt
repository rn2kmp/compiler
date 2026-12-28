package dev.rn2kmp.backend.typescript

import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class WebPackageAssemblerTest {
    @Test
    fun `embeds browser assets and leaves native package paths intact`() {
        val root = Files.createTempDirectory("rn2kmp-web-assembly-test").toFile()
        try {
            val bindings = root.resolve("bindings").apply { mkdir() }
            bindings.resolve(".gitignore").writeText("*\n")
            bindings.resolve("package.json").writeText("""{"dependencies":{"shared":"file:../shared"}}""")
            val browser = root.resolve("browser").apply { mkdir() }
            browser.resolve("main.mjs").writeText("// Kotlin linker entry")
            browser.resolve("skiko.mjs").writeText("const ready = loadSkikoWASM().then(x => x);")
            browser.resolve("skiko.wasm").writeBytes(byteArrayOf(1, 2, 3))
            browser.resolve("js-skiko-reexport-symbols.mjs").writeText(
                "import * as wasmApi from \"./skiko.mjs\";\n" +
                    "window['GL'] = wasmApi.GL;\n" +
                    "export const api = { awaitSkiko: wasmApi.awaitSkiko };\n"
            )
            val image = browser.resolve("composeResources/sample/drawable/logo.xml")
            image.parentFile.mkdirs()
            image.writeText("<vector/>")
            val kotlinManifest = root.resolve("kotlin.json").apply {
                writeText("""{"dependencies":{"@js-joda/core":"3.2.0"}}""")
            }

            val output = root.resolve("package")
            WebPackageAssembler().assemble(bindings, listOf(browser), "main.mjs", kotlinManifest, output)
            val kotlinFiles = output.resolve("web/kotlin")
            val module = kotlinFiles.resolve("rn2kmp-asset-data.mjs").readText()
            val encoded = module.substringAfter('"').substringBefore('"')
            val bytes = Base64.getDecoder().decode(encoded)
            ZipInputStream(bytes.inputStream()).use { archive ->
                assertEquals("composeResources/sample/drawable/logo.xml", archive.nextEntry.name)
                assertEquals("<vector/>", archive.readBytes().decodeToString())
                assertEquals("skiko.wasm", archive.nextEntry.name)
                assertEquals(3, archive.readBytes().size)
            }
            assertContains(kotlinFiles.resolve("rn2kmp-assets.mjs").readText(), "import('./rn2kmp-asset-data.mjs')")
            assertFalse(kotlinFiles.resolve("skiko.wasm").exists())
            assertFalse(kotlinFiles.resolve("composeResources").exists())
            assertContains(kotlinFiles.resolve("skiko.mjs").readText(), "loadSkikoWASM({ wasmBinary:")
            val skikoExports = kotlinFiles.resolve("js-skiko-reexport-symbols.mjs").readText()
            assertContains(skikoExports, "if (typeof window !== 'undefined') window['GL'] = wasmApi.GL;")
            assertContains(skikoExports, "export const api = { awaitSkiko: wasmApi.awaitSkiko };")
            assertContains(kotlinFiles.resolve("bridge.mjs").readText(), "from \"./main.mjs\"")
            val manifest = output.resolve("package.json").readText()
            assertContains(manifest, "\"fflate\": \"0.8.2\"")
            assertContains(manifest, "\"@js-joda/core\": \"3.2.0\"")
            assertContains(manifest, "\"shared\": \"file:../shared\"")
        } finally {
            root.deleteRecursively()
        }
    }
}
