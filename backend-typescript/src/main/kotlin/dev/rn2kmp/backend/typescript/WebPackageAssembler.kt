package dev.rn2kmp.backend.typescript

import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Assembles a browser-enabled npm package from generated bindings and Kotlin linker outputs. */
class WebPackageAssembler {
    fun assemble(
        bindingsDirectory: File,
        browserOutputs: Iterable<File>,
        mainFileName: String,
        kotlinManifest: File,
        packageDirectory: File,
    ) {
        require(mainFileName.endsWith(".mjs")) {
            "[RN2KMP] The Kotlin/JS browser target must use ES modules. Add useEsModules() in js {}."
        }
        val destination = packageDirectory.absoluteFile
        val parent = destination.parentFile
        parent.mkdirs()
        val staging = Files.createTempDirectory(parent.toPath(), ".rn2kmp-").toFile()
        try {
            bindingsDirectory.copyRecursively(staging, overwrite = true)
            val kotlinFiles = staging.resolve("web/kotlin")
            browserOutputs.forEach { output ->
                if (output.isDirectory) output.copyRecursively(kotlinFiles, overwrite = true)
                else output.copyTo(kotlinFiles.resolve(output.name), overwrite = true)
            }
            check(kotlinFiles.resolve(mainFileName).isFile) {
                "[RN2KMP] Kotlin/JS output $mainFileName is missing from the generated package"
            }

            val module = JsonPrimitive("./$mainFileName")
            kotlinFiles.resolve("bridge.mjs").writeText(
                "export { rn2kmpCall, rn2kmpMount, rn2kmpSetEmitter } from $module;\n"
            )
            val packagedAssets = packageAssets(kotlinFiles)
            mergeManifest(staging.resolve("package.json"), kotlinManifest, packagedAssets)

            check(destination.deleteRecursively()) { "[RN2KMP] Could not replace $destination" }
            Files.move(staging.toPath(), destination.toPath())
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun mergeManifest(manifest: File, kotlinManifest: File, packagedAssets: Boolean) {
        val own = Json.parseToJsonElement(manifest.readText()).jsonObject
        val kotlin = Json.parseToJsonElement(kotlinManifest.readText()).jsonObject
        val merged = buildJsonObject {
            own.forEach { (key, value) -> put(key, value) }
            for (key in listOf("dependencies", "optionalDependencies", "peerDependencies")) {
                val dependencies = kotlin[key]?.jsonObject.orEmpty() + own[key]?.jsonObject.orEmpty()
                if (dependencies.isNotEmpty() || (key == "dependencies" && packagedAssets)) {
                    put(key, buildJsonObject {
                        dependencies.forEach { (name, version) -> put(name, version) }
                        if (key == "dependencies" && packagedAssets) put("fflate", "0.8.2")
                    })
                }
            }
        }
        manifest.writeText(Json { prettyPrint = true }.encodeToString(merged) + "\n")
    }

    private fun packageAssets(kotlinFiles: File): Boolean {
        val wasm = kotlinFiles.resolve("skiko.wasm")
        val resources = kotlinFiles.resolve("composeResources")
        val assets = (resources.resourceFiles().toList() +
            listOfNotNull(wasm.takeIf(File::isFile))).sortedBy { it.relativeTo(kotlinFiles).invariantSeparatorsPath }
        if (assets.isEmpty()) return false

        val compressed = ByteArrayOutputStream()
        ZipOutputStream(compressed).use { archive ->
            for (asset in assets) {
                archive.putNextEntry(ZipEntry(asset.relativeTo(kotlinFiles).invariantSeparatorsPath).apply { time = 0 })
                asset.inputStream().buffered().use { it.copyTo(archive) }
                archive.closeEntry()
            }
        }
        val encoded = Base64.getEncoder().encodeToString(compressed.toByteArray())
        kotlinFiles.resolve("rn2kmp-asset-data.mjs").writeText("export default \"$encoded\";\n")
        kotlinFiles.resolve("rn2kmp-assets.mjs").writeText(ASSET_MODULE + "\n")
        if (wasm.isFile) {
            val skiko = kotlinFiles.resolve("skiko.mjs")
            val source = skiko.readText()
            val skikoStartup = "loadSkikoWASM().then("
            check(source.indexOf(skikoStartup) >= 0 && source.indexOf(skikoStartup) == source.lastIndexOf(skikoStartup)) {
                "[RN2KMP] Unsupported Skiko module. The web asset loader could not find the Skiko startup call."
            }
            // Skiko accepts preloaded WASM through its Emscripten module options.
            skiko.writeText(
                "import { rn2kmpAssets } from './rn2kmp-assets.mjs';\n" +
                    source.replace(
                        skikoStartup,
                        "rn2kmpAssets.then(files => loadSkikoWASM({ wasmBinary: files['skiko.wasm'] })).then("
                    )
            )
            val skikoExports = kotlinFiles.resolve("js-skiko-reexport-symbols.mjs")
            if (skikoExports.isFile) {
                // Skiko registers browser globals on import, even before Compose mounts.
                val sourceExports = skikoExports.readText()
                skikoExports.writeText(
                    sourceExports.replace(Regex("(?m)^window\\["), "if (typeof window !== 'undefined') window[")
                )
            }
            wasm.delete()
        }
        resources.deleteRecursively()
        return true
    }

    companion object {
        fun hasComposeResources(outputs: Iterable<File>): Boolean =
            outputs.any { it.resolve("composeResources").resourceFiles().any() }

        private fun File.resourceFiles(): Sequence<File> = walkTopDown().filter(File::isFile)

        private val ASSET_MODULE = """
            import { unzipSync } from 'fflate';

            let files;
            export const rn2kmpAssets = import('./rn2kmp-asset-data.mjs').then(({ default: archive }) => {
              const binary = atob(archive);
              const bytes = new Uint8Array(binary.length);
              for (let index = 0; index < binary.length; index++) bytes[index] = binary.charCodeAt(index);
              files = unzipSync(bytes);
              return files;
            });

            const urls = new Map();
            const mimeTypes = {
              '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg',
              '.gif': 'image/gif', '.webp': 'image/webp', '.svg': 'image/svg+xml',
              '.xml': 'application/xml', '.ttf': 'font/ttf', '.otf': 'font/otf',
              '.woff': 'font/woff', '.woff2': 'font/woff2',
            };

            function resourceKey(path) {
              return path.startsWith('./') ? path.slice(2) : path.replace(/^[/]/, '');
            }

            export function rn2kmpResourceBytes(path) {
              const content = files?.[resourceKey(path)];
              return content ? new Int8Array(content.buffer, content.byteOffset, content.byteLength) : null;
            }

            export function rn2kmpResourceUrl(path) {
              const key = resourceKey(path);
              const content = files?.[key];
              if (content === undefined) return null;
              let url = urls.get(key);
              if (!url) {
                const type = mimeTypes[key.slice(key.lastIndexOf('.')).toLowerCase()];
                url = URL.createObjectURL(new Blob([content], { type }));
                urls.set(key, url);
              }
              return url;
            }
        """.trimIndent()
    }
}
