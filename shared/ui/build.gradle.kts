// The Compose UI for Android and iOS. iOS links it as the static `SharedUI` framework
// (app/iosApp runs :sharedUI:embedAndSignAppleFrameworkForXcode).
plugins {
    alias(libs.plugins.local.kotlin.multiplatform)
    alias(libs.plugins.local.compose.multiplatform)
    alias(libs.plugins.aboutLibraries)
}

kotlin {
    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
        binaries.framework {
            baseName = "SharedUI"
            isStatic = true
            binaryOption("bundleId", "${providers.gradleProperty("app.basePackage").get()}.sharedui")
        }
    }

    android {
        androidResources {
            enable = true
        }
    }

    compilerOptions {
        optIn.add("com.arkivanov.decompose.ExperimentalDecomposeApi")
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
    }

    sourceSets {
        androidMain.dependencies {
            // navigationevent 1.2.0 ignores back events sent to a removed input. 1.1.1 (from Compose 1.13.0) throws,
            // which crashed the app on an edge swipe that dismissed a DropdownMenu (V1B6/crash-a, b/515890298).
            // Drop this line when Compose brings 1.2.0 or later itself.
            implementation(libs.androidx.navigationevent)
            // The system photo picker.
            implementation(libs.androidx.activity.compose)
            // The QR scanner (ADR-013). iOS has both in the system.
            implementation(libs.camerax.camera2)
            implementation(libs.camerax.lifecycle)
            implementation(libs.camerax.compose)
            implementation(libs.zxingCpp)
        }
        iosMain.dependencies {
            // IosApp creates the platform radio (Blue Falcon) and hands it to AppRoot.
            implementation(projects.core.transport)
        }
        iosTest.dependencies {
            // Compose UI tests run on the iOS simulator only (iosSimulatorArm64Test in CI); the Android host tests
            // have no Compose host. Never ships (LibrariesTest.NOT_SHIPPED).
            implementation(libs.compose.uiTest)
        }
        commonTest.dependencies {
            implementation(libs.grant.testing)
        }
        commonMain.dependencies {
            api(projects.sharedLogic)
            implementation(projects.core.resources)
            // Blurhash only: the shape of a photo before it is here.
            implementation(projects.core.media)
            implementation(libs.decompose.compose)
            implementation(libs.decompose.compose.experimental)
            implementation(libs.compose.material3.adaptive.navigationSuite)
            implementation(libs.qrose)
            implementation(libs.haze)
            implementation(libs.haze.blur)
            // Plays the Noto animated emoji in emoji-only messages.
            implementation(libs.compottie)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            // The camera permission (ADR-056).
            implementation(libs.grant.core)
            implementation(libs.grant.camera)
        }
    }
}

composeCompiler {
    // Domain and component models are immutable data classes: compare them by equality (see the file).
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

// The iOS release framework never contains the debug tools (raw mode before M2, ADR-027).
// Links the release framework without the debug-tools property (as Xcode Release does) and scans the binary.
abstract class VerifyFrameworkHasNoDebugTools : DefaultTask() {
    @get:InputDirectory abstract val frameworkDir: DirectoryProperty
    @get:Input abstract val forbidden: ListProperty<String>

    @TaskAction
    fun verify() {
        val binary = frameworkDir.get().asFile.resolve("SharedUI")
        if (!binary.exists()) throw GradleException("no framework binary at $binary")
        val text = String(binary.readBytes(), Charsets.ISO_8859_1)
        val found = forbidden.get().filter { it in text }
        if (found.isNotEmpty()) throw GradleException("${binary.name} contains ${found.joinToString()}")
        logger.lifecycle("None of ${forbidden.get().joinToString()} in ${binary.path}")
    }
}

tasks.register<VerifyFrameworkHasNoDebugTools>("verifyReleaseFrameworkHasNoDebugTools") {
    group = "verification"
    description = "Links the iosArm64 release framework and fails if it contains the debug tools."
    dependsOn("linkReleaseFrameworkIosArm64")
    frameworkDir.set(layout.buildDirectory.dir("bin/iosArm64/releaseFramework/SharedUI.framework"))
    forbidden.set(
        listOf(
            providers.gradleProperty("app.basePackage").get() + ".debugtools",
        ),
    )
}

// The Licenses page in Settings → About reads core/resources/.../files/aboutlibraries.json, which
// `./gradlew :sharedUI:exportLibraryDefinitions` writes from every library this module resolves (Android and iOS).
// No network: every license text comes from aboutlibraries/licenses, and aboutlibraries/libraries adds the NOTICE
// files, the third-party code bundled inside Skiko and the Kotlin runtime, and the assets that ship without a Maven
// artifact. The export fails on a library without a license or whose license text is missing.
aboutLibraries {
    offlineMode = true
    collect {
        configPath = layout.projectDirectory.dir("aboutlibraries")
    }
    library {
        requireLicense = true
        // Platform BOMs carry no code, and kotlinx-browser is for the web targets this app does not build.
        exclusionPatterns.addAll(Regex(".*-bom").toPattern(), Regex("org\\.jetbrains\\.kotlinx:kotlinx-browser").toPattern())
    }
    license {
        strictMode = com.mikepenz.aboutlibraries.plugin.StrictMode.FAIL
        // Licenses reviewed as compatible with the GPLv3 app (docs/licenses/dependency-audit.md), by SPDX id or
        // name, plus every text in aboutlibraries/licenses (file name = its key). A library under any other license
        // fails the export, and so does one whose text is missing (offline mode has no other source).
        allowedLicenses.addAll(
            "Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "BSL-1.0", "IJG", "libpng-2.0", "OFL-1.1",
            "Unicode-3.0", "Zlib", "Bouncy Castle Licence",
        )
        allowedLicenses.addAll(
            layout.projectDirectory.dir("aboutlibraries/licenses").asFileTree.files.map { it.nameWithoutExtension } - "cc-by-4.0",
        )
        // For artwork, not code: allowed for the Noto animated emoji only, so it is left out of the list above.
        allowedLicensesMap.put("CC-BY-4.0", listOf("bitmessage:noto-animated-emoji"))
    }
    export {
        outputFile = rootProject.layout.projectDirectory
            .file("core/resources/src/commonMain/composeResources/files/aboutlibraries.json")
        prettyPrint = true
        excludeFields.addAll("funding", "scm")
    }
}
