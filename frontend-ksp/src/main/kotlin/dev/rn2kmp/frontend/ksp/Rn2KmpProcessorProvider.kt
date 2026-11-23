package dev.rn2kmp.frontend.ksp

import com.google.devtools.ksp.processing.*
import com.google.devtools.ksp.symbol.FileLocation
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import dev.rn2kmp.ir.registry.Registry
import kotlinx.serialization.json.Json

class Rn2KmpProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        Rn2KmpProcessor(environment.codeGenerator, environment.logger)
}

private class Rn2KmpProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
) : SymbolProcessor {
    private var registry: Registry? = null
    private var dependencies: Dependencies? = null
    private var unresolved: List<String> = emptyList()

    override fun process(resolver: Resolver): List<KSAnnotated> {
        val files = resolver.getAllFiles().toList()
        val roots = buildSet {
            for (annotation in ExportAnnotation.entries) {
                addAll(resolver.getSymbolsWithAnnotation(annotation.qualifiedName, inDepth = true))
            }
            // The annotation index only returns new and deferred symbols after the first round.
            // Rebuild from current symbols to include prior roots and never hold symbols across rounds.
            for (file in files) {
                addAll(file.declarations.flatMap(::exportedDeclarations))
            }
        }
        val analyzer = RegistryAnalyzer(logger)
        val (result, deferred) = analyzer.analyze(roots.toList())
        registry = result
        dependencies = Dependencies(aggregating = true, *files.toTypedArray())
        unresolved = analyzer.unresolved.map { problem ->
            val location = problem.symbol.location as? FileLocation
            val prefix = location?.let { "${it.filePath}:${it.lineNumber}: " }.orEmpty()
            prefix + problem.message.orEmpty()
        }.distinct()
        return deferred
    }

    override fun finish() {
        if (unresolved.isNotEmpty()) {
            unresolved.forEach { logger.error(it) }
            return
        }
        val result = registry ?: return
        val inputs = dependencies ?: return
        codeGenerator.createNewFile(inputs, "rn2kmp", "registry", "json").bufferedWriter(Charsets.UTF_8).use {
            it.write(Json { encodeDefaults = true; prettyPrint = true }.encodeToString(result))
            it.newLine()
        }
    }

    private fun exportedDeclarations(declaration: KSDeclaration): Sequence<KSDeclaration> = sequence {
        if (ExportAnnotation.entries.any { declaration.annotation(it) != null }) yield(declaration)
        if (declaration is KSClassDeclaration) {
            val primary = declaration.primaryConstructor
            if (primary?.annotation(ExportAnnotation.FUNCTION) != null) yield(primary)
            yieldAll(declaration.declarations.flatMap(::exportedDeclarations))
        }
    }
}
