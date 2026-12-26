import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

val basePackage = providers.gradleProperty("app.basePackage").get()

// -Pbitmessage.minifiedCheck=true: the release build signed with the debug key, with the check of src/minifiedCheck in it
// (app/androidApp/check-minified.sh). Never for users, so it does not build where the release key is.
val minifiedCheck = providers.gradleProperty("bitmessage.minifiedCheck").orNull.toBoolean()
if (minifiedCheck && !System.getenv("KEYSTORE_PATH").isNullOrBlank()) {
    throw GradleException("bitmessage.minifiedCheck puts test code into the release build: not together with KEYSTORE_PATH")
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation(projects.sharedUI)
    implementation(projects.core.messaging)
    // The log of MeshServiceHost.
    implementation(projects.core.common)
    // The text of the MeshService notification.
    implementation(projects.core.resources)
    implementation(libs.compose.components.resources)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    // The device-test deep links exist only in debug builds; checkReleaseHasNoDebugTools guards it.
    debugImplementation(projects.core.debugtools)
    if (minifiedCheck) releaseImplementation(projects.core.crypto)
}

android {
    namespace = basePackage
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig {
        applicationId = basePackage
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // fastlane passes the tag and the CI run number: -PappVersionName=1.2.3 -PappVersionCode=42
        versionCode = providers.gradleProperty("appVersionCode").orNull?.toIntOrNull() ?: 1
        versionName = providers.gradleProperty("appVersionName").orNull ?: "1.0"
    }
    signingConfigs {
        // Release signing comes only from the environment (CI, fastlane). Without KEYSTORE_PATH the release build
        // is unsigned, which is fine locally and is rejected by Play.
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        release {
            // R8 in full mode, the default. What it must leave alone and why: proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile != null) {
                signingConfig = releaseSigning
            } else if (minifiedCheck) {
                signingConfig = signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    if (minifiedCheck) {
        sourceSets.getByName("release") {
            kotlin.directories.add("src/minifiedCheck/kotlin")
            manifest.srcFile("src/minifiedCheck/AndroidManifest.xml")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

// --- A release build never contains the debug tools (raw mode before M2, ADR-027) ---------------------------

/** Fails if the resolved release runtime classpath contains :core:debugtools. Runs before every release build. */
abstract class CheckNoDebugToolsOnClasspath : DefaultTask() {
    @get:Input abstract val components: ListProperty<String>

    @TaskAction
    fun check() {
        val found = components.get().filter { it == ":core:debugtools" }
        if (found.isNotEmpty()) throw GradleException("Release runtime classpath contains the debug tools: $found")
    }
}

/** Project paths (":core:debugtools") for projects, display names for modules. */
fun ResolvedComponentResult.allComponentIds(seen: MutableSet<String> = mutableSetOf()): Set<String> {
    val key = (id as? ProjectComponentIdentifier)?.projectPath ?: id.displayName
    if (!seen.add(key)) return seen
    dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { it.selected.allComponentIds(seen) }
    return seen
}

val checkReleaseHasNoDebugTools = tasks.register<CheckNoDebugToolsOnClasspath>("checkReleaseHasNoDebugTools") {
    group = "verification"
    description = "Fails if :core:debugtools is on the release runtime classpath."
    components.set(
        configurations.named("releaseRuntimeClasspath").flatMap { config ->
            config.incoming.resolutionResult.rootComponent.map { it.allComponentIds().toList() }
        },
    )
}

/** Scans the classes of a built APK for a forbidden package. */
abstract class VerifyApkHasNoDebugTools : DefaultTask() {
    @get:InputDirectory abstract val apkDir: DirectoryProperty
    @get:Input abstract val forbiddenPath: Property<String>

    @TaskAction
    fun verify() {
        val apks = apkDir.get().asFile.walkTopDown().filter { it.extension == "apk" }.toList()
        if (apks.isEmpty()) throw GradleException("no release APK in ${apkDir.get()}")
        val needle = forbiddenPath.get().toByteArray()
        for (apk in apks) ZipFile(apk).use { zip ->
            zip.entries().asSequence().filter { it.name.endsWith(".dex") }.forEach { entry ->
                val bytes = zip.getInputStream(entry).readBytes()
                if (bytes.indexOf(needle) >= 0) {
                    throw GradleException("${apk.name}/${entry.name} contains ${forbiddenPath.get()}")
                }
            }
        }
        logger.lifecycle("No ${forbiddenPath.get()} in ${apks.joinToString { it.name }}")
    }

    private fun ByteArray.indexOf(needle: ByteArray): Int {
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}

tasks.register<VerifyApkHasNoDebugTools>("verifyReleaseApkHasNoDebugTools") {
    group = "verification"
    description = "Builds the release APK and fails if its dex files contain the debug-tools package."
    dependsOn("assembleRelease")
    apkDir.set(layout.buildDirectory.dir("outputs/apk/release"))
    forbiddenPath.set("L" + basePackage.replace('.', '/') + "/debugtools/")
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseHasNoDebugTools) }
