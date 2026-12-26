// The application graph (Metro): every module's bindings meet here, with the platform parts
// (Android Context, database drivers, the BLE radio, the secret store) provided by AndroidAppGraph / NativeAppGraph.
plugins {
    alias(libs.plugins.local.kotlin.multiplatform)
    alias(libs.plugins.metro)
}

// Debug tools (the device-test deep links) on Apple targets: one Gradle run builds one Xcode configuration, so
// they are chosen here. The Xcode build phase passes -Pbitmessage.debugTools=true for Debug only; a Release build
// with it is refused. Android chooses per build type in :androidApp (debugImplementation).
val debugTools = providers.gradleProperty("bitmessage.debugTools").map(String::toBoolean).getOrElse(false)
val xcodeConfiguration = providers.environmentVariable("CONFIGURATION").orNull
if (debugTools && xcodeConfiguration?.startsWith("Release") == true) {
    throw GradleException("Debug tools must not be built into a Release configuration.")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            // What the UI renders and the apps start.
            api(projects.core.domain)
            api(projects.core.messaging)
            api(projects.feature.root)
            api(projects.feature.tab.main)
            api(projects.feature.tab.chats)
            api(projects.feature.tab.people)
            api(projects.feature.tab.outbox)
            api(projects.feature.tab.settings)
            api(projects.feature.avatar)
            api(projects.feature.block)
            api(projects.feature.profile)
            api(projects.feature.groupchat)
            api(projects.feature.media)
            api(projects.feature.wipe)
            api(projects.feature.pairing)
            api(libs.bundles.decompose)
            // Not exposed: they contribute bindings to the graph, which provides their platform parts.
            implementation(projects.core.common)
            implementation(projects.core.data)
            implementation(projects.core.database)
            implementation(projects.core.transport)
            implementation(projects.core.mesh)
            implementation(projects.core.vault)
            implementation(projects.core.wipe)
            // The voice-note recorder, player and Opus codec, in every build.
            implementation(projects.core.audio)
            // The photo encoder.
            implementation(projects.core.media)
            // Bluetooth permissions from common code (ADR-056).
            implementation(libs.grant.core)
            implementation(libs.grant.bluetooth)
        }
        commonTest.dependencies {
            implementation(libs.grant.testing)
        }
        nativeMain {
            kotlin.srcDir(if (debugTools) "src/nativeDebugTools/kotlin" else "src/nativeRelease/kotlin")
            if (debugTools) dependencies {
                implementation(projects.core.debugtools)
            }
        }
        getByName("androidHostTest").dependencies {
            implementation(projects.core.testing)
            implementation(libs.sqldelight.driver)
            implementation(libs.mvikotlin)
        }
    }
}
