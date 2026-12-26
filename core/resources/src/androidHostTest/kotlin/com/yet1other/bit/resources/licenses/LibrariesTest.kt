package com.yet1other.bit.resources.licenses

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The bundled library list covers every library in gradle/libs.versions.toml that ships in an app, and every library
 * in it comes with a license text. A new library fails here until `./gradlew :sharedUI:exportLibraryDefinitions` has
 * been run (the export itself fails on a license it has no text for, see shared/ui/build.gradle.kts).
 */
class LibrariesTest {

    private val libraries = parseLibraries(File(LIBRARIES_PATH).readText()).libraries

    @Test
    fun everyShippedCatalogLibraryIsListed() {
        val catalog = catalogLibraries(File(CATALOG_PATH).readText())
        assertTrue(catalog.isNotEmpty(), "no [libraries] read from $CATALOG_PATH")

        val stale = NOT_SHIPPED - catalog.keys
        assertTrue(stale.isEmpty(), "NOT_SHIPPED lists aliases that are no longer in the catalog: $stale")

        val listed = libraries.map { it.uniqueId }.toSet()
        val missing = catalog.filterKeys { it !in NOT_SHIPPED }.values.filter { it !in listed }
        if (missing.isNotEmpty()) {
            fail(
                "${missing.sorted()} not in $LIBRARIES_FILE. Run ./gradlew :sharedUI:exportLibraryDefinitions, or, " +
                    "if the library never ships, add its alias to NOT_SHIPPED here.",
            )
        }
    }

    @Test
    fun everyLibraryHasALicenseText() {
        assertEquals(emptyList(), libraries.filter { it.licenseTexts.isEmpty() }.map { it.uniqueId })
    }

    /** Noto has no Maven artifact, so no export or catalog check would miss it. */
    @Test
    fun theAnimatedEmojiAndTheirPlayerCarryTheirCopyright() {
        fun shown(id: String) = libraries.first { it.uniqueId == id }.noticeBlocks()
            .filterIsInstance<NoticeBlock.Line>().joinToString("\n") { it.text }

        val noto = shown("bitmessage:noto-animated-emoji")
        assertTrue("Google LLC" in noto && "unchanged" in noto && "Attribution 4.0 International" in noto)
        listOf("compottie" to 2023, "compottie-core" to 2023, "keight" to 2025, "keight-core" to 2025).forEach { (artifact, year) ->
            assertTrue("Copyright (c) $year Alexander Zhirkevich" in shown("io.github.alexzhirkevich:$artifact"), artifact)
        }
    }

    @Test
    fun noBundledBlockIsLongerThanFortyLinesAndNoLineIsLost() {
        val blocks = libraries.flatMap { it.noticeBlocks() }.filterIsInstance<NoticeBlock.Line>()

        assertTrue(blocks.none { it.style == LineStyle.License && it.text.lines().size > MAX_BLOCK_LINES })
        val shown = blocks.flatMap { it.text.lines() }.map(String::trimEnd).toSet()
        val missing = libraries.flatMap { it.licenseTexts }
            .flatMap { it.licenseContent.orEmpty().lines() }
            .map(String::trimEnd)
            .filter { it.isNotBlank() && it !in shown }
        assertEquals(emptyList(), missing.distinct())
    }

    private companion object {
        /** The tests run in core/resources. */
        const val CATALOG_PATH = "../../gradle/libs.versions.toml"
        const val LIBRARIES_PATH = "src/commonMain/composeResources/$LIBRARIES_FILE"

        /** Catalog aliases that never ship in an app: tests and the build. */
        val NOT_SHIPPED = setOf(
            "sqldelight-driver", // JDBC driver for host tests
            "orgJson", // the real org.json for host tests (Android has its own)
            "kotlin-test",
            "kotlin-testJunit",
            "kotlin-test-annotations",
            "kotlinx-coroutines-test",
            "turbine",
            "grant-testing", // Grant's fakes for host and iOS tests
            "compose-uiTest", // iOS simulator tests of :sharedUI
            // In the catalog for the QR scanner (ADR-013), in no module yet. The commit that uses them removes these and exports the definitions.
            "camerax-camera2",
            "camerax-lifecycle",
            "camerax-compose",
            "zxingCpp",
            "android-gradlePlugin",
            "kotlin-gradlePlugin",
            "compose-gradlePlugin",
            "compose-compiler-gradlePlugin",
            "sqldelight-gradlePlugin",
        )

        private val LIBRARY = Regex("""^([A-Za-z0-9_.-]+)\s*=\s*\{(.*)}\s*$""")
        private val MODULE = Regex("""module\s*=\s*"([^"]+)"""")
        private val GROUP = Regex("""group\s*=\s*"([^"]+)"""")
        private val NAME = Regex("""name\s*=\s*"([^"]+)"""")

        /** alias → group:artifact for the [libraries] table. */
        fun catalogLibraries(toml: String): Map<String, String> {
            val out = mutableMapOf<String, String>()
            var inLibraries = false
            for (raw in toml.lines()) {
                val line = raw.substringBefore('#').trim()
                if (line.startsWith("[")) {
                    inLibraries = line == "[libraries]"
                    continue
                }
                if (!inLibraries || line.isEmpty()) continue
                val (alias, body) = LIBRARY.find(line)?.destructured ?: fail("cannot read catalog line: $raw")
                val module = MODULE.find(body)?.groupValues?.get(1)
                    ?: "${GROUP.find(body)?.groupValues?.get(1)}:${NAME.find(body)?.groupValues?.get(1)}"
                out[alias] = module
            }
            return out
        }
    }
}
