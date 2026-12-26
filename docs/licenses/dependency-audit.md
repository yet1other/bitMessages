# BitMessage: dependency license audit (GPLv3 + planned section 7 App Store / Google Play permission)

Date: 2026-12-11. Branch `main` at `f38d6ff`. The audit only read files; nothing in the repository was changed.

Sources:
- `gradle/libs.versions.toml`.
- `./gradlew :androidApp:dependencies --configuration releaseRuntimeClasspath`, saved to `android-release-runtime.txt` in this folder.
- `./gradlew :sharedUI:dependencies`, saved to `sharedui-deps.txt`. The `iosArm64CompileKlibraries` section is in `ios-arm64-klibs.txt`. On Kotlin/Native, every klib on this classpath is linked statically into the `SharedUI` framework, so it is the shipped set.
- Licenses come from POMs in `~/.gradle/caches/modules-2`. Many KMP artifacts are cached only as `.module` files, which carry no license. For those, the root POMs were fetched from Maven Central or Google Maven and saved to `poms/`. Platform artifacts (`-iosarm64`, `-android`, `-jvm`) take the license of their root artifact.
- iOS project files: `app/iosApp`, the Xcode `project.pbxproj`, the SQLDelight convention plugin (linker flags) and the skiko klib contents.
- Vendored assets in `composeResources`, the app icons and `EmojiCatalog.kt` on `origin/feat/chat-protocol-extensions` (read with `git show`).

Result: **no blocking (GPL-family) code, and nothing named "Bada" exists in the repo, its branches or the dependency graph (§2b). No shipped dependency uses GPL, LGPL, AGPL, MPL, EPL, SSPL, CC-NC, a JSON "good not evil" clause or a proprietary license.** No Google Play services, Firebase, GMS, Billing or Crashlytics artifact is present in either app.

## 1. Table sorted by verdict (problems first)

| # | Item | Version | License | Shipped? | Verdict | Note |
|---|---|---|---|---|---|---|
| 1 | Placeholder **app icons**: iOS `AppIcon.appiconset/app-icon-1024.png`, Android `mipmap-*/ic_launcher*.png` | from the template (`77c639e`) | iOS: the JetBrains KMP-wizard placeholder (no license stated). Android: the stock Android Studio robot icon (Android robot CC-BY 3.0) | Yes | **UNCLEAR / replace** | Not a dependency, but both icons come from the template and belong to third parties. Replace both with original artwork before any store upload. If the Android robot stays, CC-BY needs attribution. |
| 2 | `com.google.guava:listenablefuture` | 1.0 | POM has **no `<licenses>`**; its parent `guava-parent` is Apache-2.0 | Android | Compatible (minor note) | Comes from AndroidX (`concurrent-futures`, `datastore`). The license follows from the Guava parent POM (Apache-2.0); the jar holds a single interface. No action needed beyond the NOTICE. |
| 3 | `org.bouncycastle:bcprov-jdk18on` | 1.83 (via `cryptography-provider-jdk-bc` 0.6.0) | Bouncy Castle Licence (MIT text with a different copyright holder) | Android | Compatible | Permissive, with no advertising clause. Keep its copyright notice in the app's open-source notices. |
| 4 | skiko static libraries in `skiko-iosarm64` 0.156.1 (`libskia`, `libharfbuzz`, `libicu`, `libexpat`, `libpng`, `libjpeg`, `libwebp`, `libzlib`, `libpiex`, `libdng_sdk`, `libsvg`); inside `libskia`: Wuffs and the SpiderSymbol font (`kSpiderSymbol_ttf`) | 0.156.1 | Skia BSD-3; HarfBuzz "Old MIT"; ICU Unicode-3.0; expat MIT; libpng libpng-2.0; libjpeg-turbo IJG + BSD-3 + zlib; libwebp BSD-3; zlib; piex Apache-2.0; Wuffs Apache-2.0; Adobe DNG SDK license (BSD-style); SpiderSymbol OFL-1.1 ("Copyright (c) 2015, Google.") | iOS (linked into `SharedUI`) | Compatible; attribution required | All permissive except the font: OFL-1.1 is copyleft for the font file only. It allows the font to be bundled in software, sold included, and asks for its copyright and the license text with it; nothing of the app's own code comes under it, so it does not touch the GPLv3 §7 permission. The IJG and DNG SDK licenses ask for credit in the documentation: put them in the notices. No FreeType on iOS. Skiko itself is Apache-2.0. Wuffs and SpiderSymbol added on 2026-12-16 from the lead's review of PR #25 (found with `strings` on `libskia.a`). |
| 5 | `androidx.datastore:datastore-preferences-external-protobuf` | 1.2.1 | BSD-3-Clause (repackaged protobuf) | Android | Compatible | Comes through KSafe. |
| 6 | QRose `io.github.alexzhirkevich:qrose*` | 1.3.1 | MIT | Android + iOS | Compatible | |
| 7 | Every other shipped artifact (AndroidX, Compose, JetBrains, Kotlin, kotlinx, Decompose, Essenty, MVIKotlin, Metro runtime, SQLDelight, SQLiter, Stately, Kermit, Okio, cryptography-kotlin, Blue Falcon, KSafe, Haze, jspecify, JetBrains annotations) | see §3 | Apache-2.0 | Android and/or iOS | Compatible with GPLv3 (not with GPLv2-only) | |
| 8 | Material Symbols Rounded / Material Icons (122 vector drawables in `core/resources/.../drawable`) | google/material-design-icons `10ecc14` | Apache-2.0 (stated in each file's header comment) | Yes | Compatible | 121 are Symbols and `ic_people.xml` is Material Icons. The provenance comments are good; keep them. |
| 9 | Emoji catalog (`feature/chat/.../sheet/emoji/EmojiCatalog.kt` on `origin/feat/chat-protocol-extensions`, 1,112 lines) | n/a | Code point literals plus their **Unicode character names** (e.g. "smiling face with open mouth"). Unicode data is under the Unicode License v3 (permissive) | Yes (when merged) | Compatible | Not copied from a third-party emoji library: no Twemoji, Noto or EmojiOne images, and no CLDR annotation file is bundled. The glyphs are drawn by the system fonts (Apple Color Emoji, the Android system emoji font / AndroidX emoji2). |
| 9a | Reaction emoji tables (`core/domain/.../chat/ReactionEmojiData.kt`, generated by `scripts/unicode/reaction_emoji_data.py`; the `PICTOGRAPHIC` ranges in `ReactionEmoji.kt`) | Unicode 15.1 | Derived from Unicode data files (`emoji-sequences.txt`, `emoji-zwj-sequences.txt`, Extended_Pictographic). Unicode License v3 (permissive) | Yes | Compatible | Keep the Unicode copyright and permission notice in the app's open-source notices. |
| 9b | Noto animated emoji (124 Lottie JSON files in `core/resources/src/commonMain/composeResources/files/emoji/noto`) | downloaded 2026-12-16 | **CC BY 4.0**, artwork Copyright Google LLC (https://googlefonts.github.io/noto-emoji-animation/, which states the license) | Yes | Compatible; attribution required | Added on `feat/emoji-panel-big-emoji`. Stored unchanged; `NOTICE.md` in that folder gives the credit, license and source. The Licenses page has the same credit and the license text (`shared/ui/aboutlibraries/libraries/noto-animated-emoji.json`). |
| 9c | Compottie `io.github.alexzhirkevich:compottie`, `compottie-core`, and Keight `io.github.alexzhirkevich:keight`, `keight-core` (a JavaScript engine for Lottie expressions) | 2.4.0; 0.0.07 | MIT | Android + iOS | Compatible | Lottie player for the Noto emoji. Its other dependencies are Apache-2.0. They change the graph: atomicfu 0.28.0 is new on Android (iOS had 0.32.1 and keeps it), Okio moves from 3.9.1 to 3.18.2 on both, and `org.jetbrains:annotations` from 23.0.0 to 26.1.0 on Android. kotlinx-serialization, androidx.collection and Compose foundation were there before. |
| 10 | iOS system libraries: `libsqlite3` (`-lsqlite3` in `SqlDelightConventionPlugin`), CryptoKit (cryptography-kotlin cryptokit provider), CoreBluetooth (Blue Falcon), Security/Keychain (KSafe on iOS), UIKit, Foundation | OS | Apple system libraries (SQLite itself is public domain) | Not shipped; provided by the OS | Compatible: GPLv3 "System Libraries" exception (§1) | Nothing is vendored. |
| 11 | Android platform: framework SQLite (`androidx.sqlite` framework driver), BLE stack, `android.jar` | OS / SDK | Android SDK License (compile-only) + AOSP Apache-2.0 | Not shipped | Compatible (System Libraries) | `android.jar` is compile-only and is not redistributed. |
| 12 | Build-only plugins: AGP `com.android.tools.build:gradle` 9.5.3, Kotlin Gradle plugin 2.5.0 (+ serialization and compose compiler plugins), `org.jetbrains.compose` 1.13.0, Metro `dev.zacsweers.metro` 1.6.0 (gradle-plugin + compiler), SQLDelight gradle plugin 2.4.1, foojay-resolver-convention 1.0.0, Gradle wrapper jar | | Apache-2.0 | **No (build only)** | Not distributed; compatible | |
| 13 | Test-only: `kotlin-test`, `kotlin-test-annotations-common`, `kotlinx-coroutines-test` 1.11.0, Turbine 1.2.1 | | Apache-2.0 | **No (test only)** | Not distributed | |
| 14 | Test-only: `kotlin-test-junit` 2.5.0 → `junit:junit` 4.13.2 (EPL-1.0) → `hamcrest-core` 1.3 (BSD-3, POM has none) | | EPL-1.0 / BSD-3 | **No (test only)** | Not distributed | EPL-1.0 is GPL-incompatible, but it is never linked into or shipped with the app, so it does not matter. |
| 15 | Copied source: `shared/ui/src/commonMain/kotlin/com/yet1other/bit/ui/common/AppNavigationSuiteScaffold.kt`, adapted from `NavigationSuiteScaffold.kt` in `org.jetbrains.compose.material3:material3-adaptive-navigation-suite` 1.13.0 (on Android `androidx.compose.material3:material3-adaptive-navigation-suite` 1.5.0) | 1.13.0 | Apache-2.0 (Copyright 2023 The Android Open Source Project) | Yes | Compatible | Added after this audit (PR #7). The file keeps the Apache-2.0 header and states what changed, as Apache-2.0 §4(b) asks. Keep it in the app's open-source notices with the library itself. |

### The libraries you asked about

| Library | Coordinates / version | License (source) | Shipped | Verdict |
|---|---|---|---|---|
| Bouncy Castle | `org.bouncycastle:bcprov-jdk18on:1.83` | Bouncy Castle Licence = MIT wording (POM → bouncycastle.org/licence.html) | Android | Compatible (GPLv2 and GPLv3) |
| cryptography-kotlin | `dev.whyoleg.cryptography:cryptography-{core,random,provider-jdk-bc,provider-cryptokit,bigint,serialization-*}:0.6.0` | Apache-2.0 (POM) | Android + iOS | Compatible with GPLv3 |
| Blue Falcon | `dev.bluefalcon:blue-falcon-{core,peripheral,engine-android,engine-ios}:3.8.2` (from Maven Central; the main build has no `mavenLocal`, so the `3.7.17-*` builds in `~/.m2` are not used) | Apache-2.0 (POM) | Android + iOS | Compatible with GPLv3 |
| KSafe | `eu.anifantakis:ksafe:3.3.2` (Android → `datastore-preferences`; iOS → `datastore-preferences-core` + Keychain) | Apache-2.0 (POM) | Android + iOS | Compatible with GPLv3 |
| Google Play / Firebase | none | none | No | Not present. The `com.google.*` artifacts are open libraries that CameraX brings (Guava, Dagger, annotations), see the next rows. |
| AndroidX / Jetpack Compose | ~200 `androidx.*` artifacts | Apache-2.0 (POMs) | Android (and some on iOS through the JetBrains forks) | Compatible with GPLv3. None of them are proprietary Play libraries. |
| Kermit | `co.touchlab:kermit:2.2.0` (+ `kermit-core`) | Apache-2.0 (POM) | Android + iOS | Compatible |
| Metro | `dev.zacsweers.metro:runtime:1.6.0` (shipped) + compiler / gradle-plugin (build only) | Apache-2.0 (POM) | runtime yes | Compatible |
| Decompose / Essenty | `com.arkivanov.decompose:*:3.6.2`, `com.arkivanov.essenty:*:2.7.1` | Apache-2.0 (POM) | Android + iOS | Compatible |
| MVIKotlin | `com.arkivanov.mvikotlin:*:4.4.0` (incl. timetravel, logging) | Apache-2.0 (POM) | Android + iOS | Compatible |
| SQLDelight | `app.cash.sqldelight:*:2.4.1` (+ `co.touchlab:sqliter-driver:1.3.3`) | Apache-2.0 (POM) | Android + iOS | Compatible |
| AboutLibraries | `com.mikepenz:aboutlibraries-core:15.3.0` (shipped: reads the Licenses page's list) + `com.mikepenz.aboutlibraries.plugin` 15.3.0 (build only: writes the list) | Apache-2.0 (POM, mikepenz/AboutLibraries LICENSE) | Android + iOS | Compatible with GPLv3 (added 2026-12-16) |
| org.json | `org.json:json:20260814` | Public Domain (POM) | No (core:resources host tests only) | Compatible |
| Grant | `dev.brewkits:grant-{core,bluetooth,camera}:3.0.0` (shipped; on Android it moves `androidx.fragment:fragment` from 1.6.2 to 1.8.9) + `grant-testing` (host and iOS tests only) | Apache-2.0 (POM, brewkits/Grant LICENSE) | Android + iOS | Compatible with GPLv3 (added 2026-12-22, ADR-056) |
| CameraX | `androidx.camera:camera-{core,common,camera2,camera2-pipe,lifecycle,compose}`, `androidx.camera.viewfinder:viewfinder-{core,compose}`, `androidx.camera.featurecombinationquery`, all 1.7.0 | Apache-2.0 (POM); `camera-core` contains libyuv (BSD-3-Clause) | Android | Compatible (added 2026-12-26, ADR-013). The libyuv notice is in the licences list |
| zxing-cpp | `io.github.zxing-cpp:android:3.2.2` | Apache-2.0 (POM) | Android | Compatible (added 2026-12-26, ADR-013). Reads pictures from strangers: keep it on the newest version |
| Brought by CameraX | `concurrent-futures-ktx` 1.1.0, `core-backported-fixes` 1.0.0, `exifinterface` 1.4.2, `kotlinx-coroutines-guava` 1.11.0, `guava` 33.2.1 with `failureaccess` 1.0.2, `dagger` 2.59, `javax.inject` 1, `jakarta.inject-api` 2.0.1, `auto-value-annotations` 1.6.3, `error_prone_annotations` 2.26.1, `jsr305` 3.0.2; `checker-qual` 3.42.0 | Apache-2.0; `checker-qual` MIT | Android | Compatible |

## 2. Copyleft (GPL / LGPL / AGPL / MPL / EPL) dependencies and the App Store permission

**Rule (from Ruslan):** any GPL-family code (GPL, LGPL, AGPL, any version) is **blocking** for the App Store build unless its authors grant the same app-store permission.

**Blocking rows: none.** No GPL, LGPL or AGPL code (and no MPL or EPL code) is linked into either app, so nothing in the table above is marked "blocking". The only copyleft-family item in the whole graph is JUnit 4 (EPL-1.0), which is test-only.

What this means for the planned GPLv3 §7 additional permission (allowing distribution through the Apple App Store and Google Play):
- A §7 additional permission can only relax terms for code whose copyright the owner holds or controls. It cannot lift conditions on third-party GPL/LGPL/AGPL code. Today there is no such code, so the permission can cover the whole shipped binary.
- Every shipped third-party component is permissive (Apache-2.0, MIT, BSD-3, Bouncy Castle, Unicode, libpng, IJG, zlib, DNG SDK), apart from one font under OFL-1.1 inside skiko (row 4), which is copyleft for the font file only. These licenses allow App Store distribution on their own terms. Their conditions (keep notices; for Apache-2.0, ship the NOTICE files and mark changes) still apply and should be met with an in-app "Open-source licenses" screen or a bundled notices file.
- **Policy for the future:** a GPL, LGPL or AGPL dependency, or a contribution from someone who has not agreed to the exception, would break the permission for the iOS build. Before adding a dependency, check its license. Accept outside contributions only under a CLA or DCO that covers the §7 exception. MPL-2.0 would be file-level copyleft and workable, but list it if one is ever added.
- Apache-2.0 is compatible with GPLv3 but **not** with GPLv2-only. The project is GPLv3, so nothing needs to change. Do not relicense to "GPLv2 only".

## 2b. "Bada"

Ruslan asked about "Bada". **Nothing by that name was found.** These places were searched:
- every tracked file on all local and remote branches (`git grep -i bada` over `main`, `feat/chat-protocol-extensions` = PR #5, `backup/main-before-reorder`, `r9-*`, the worktree branches);
- all commit messages (`git log --all --grep`) and every file path in history;
- the working tree, `docs/` and `.claude/`;
- both Gradle dependency reports;
- `~/.gradle/caches/modules-2` and `~/.m2`;
- PR #5's title, body and comments (`gh pr view 5`).

The only matches are false positives: the substring `2bada2db` in a commit hash inside the vendored Hindsight docs skill (`.agents/skills/hindsight-docs/references/changelog/index.md`, not shipped). PR #5's emoji picker data (`EmojiCatalog.kt`) has no source attribution and does not mention Bada. Its content is Unicode code points plus Unicode character names (see §1 #9). If "Bada" means a specific emoji or font data set that Ruslan plans to bring in, it is not in the repository yet, and its license needs a check before it is added.

## 3. Full list

### 3a. Catalog (`gradle/libs.versions.toml`)

| Alias | Coordinates | Version | License | Role |
|---|---|---|---|---|
| haze, haze-blur | `dev.chrisbanes.haze:haze`, `haze-blur` | 2.2.0 | Apache-2.0 | Shipped |
| androidx-activity-compose | `androidx.activity:activity-compose` | 1.13.0 | Apache-2.0 | Shipped (Android) |
| androidx-core-splashscreen | `androidx.core:core-splashscreen` | 1.2.0 (added 2026-12-24) | Apache-2.0 | Shipped (Android) |
| androidx-lifecycle-runtimeCompose | `org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose` | 2.11.0 | Apache-2.0 | Shipped |
| androidx-navigationevent | `androidx.navigationevent:navigationevent` | 1.2.0 | Apache-2.0 | Shipped |
| compose-runtime, -foundation, -ui, -components-resources | `org.jetbrains.compose.*` | 1.13.0 | Apache-2.0 | Shipped |
| compose-material3, -adaptive-navigationSuite | `org.jetbrains.compose.material3:*` | 1.13.0 | Apache-2.0 | Shipped |
| compose-material3-adaptive | `org.jetbrains.compose.material3.adaptive:adaptive` | 1.3.0 | Apache-2.0 | Shipped |
| compose-uiTooling, -uiToolingPreview | `org.jetbrains.compose.ui:ui-tooling(-preview)` | 1.13.0 | Apache-2.0 | `ui-tooling` appears in the Android **release** runtime classpath; not a license problem (see §4) |
| decompose, -compose, -compose-experimental | `com.arkivanov.decompose:*` | 3.6.2 | Apache-2.0 | Shipped |
| essenty-* (lifecycle, state-keeper, instance-keeper, back-handler) | `com.arkivanov.essenty:*` | 2.7.1 | Apache-2.0 | Shipped |
| mvikotlin, -main, -logging, -timetravel, -extensions-coroutines | `com.arkivanov.mvikotlin:*` | 4.4.0 | Apache-2.0 | Shipped |
| kotlinx-coroutines-core | `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.11.0 | Apache-2.0 | Shipped |
| kotlinx-datetime | `org.jetbrains.kotlinx:kotlinx-datetime` | 0.8.0 | Apache-2.0 | Shipped |
| kotlinx-serialization-json | `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.13.0 | Apache-2.0 | Shipped |
| kotlinx-io-core | `org.jetbrains.kotlinx:kotlinx-io-core` | 0.9.3 | Apache-2.0 | Shipped |
| sqldelight-android / -native / -coroutines / -async | `app.cash.sqldelight:*` | 2.4.1 | Apache-2.0 | Shipped |
| sqldelight-driver | `app.cash.sqldelight:sqlite-driver` (JDBC; pulls `org.xerial:sqlite-jdbc`, Apache-2.0) | 2.4.1 | Apache-2.0 | Host tests only (not in either shipped classpath) |
| kermit | `co.touchlab:kermit` | 2.2.0 | Apache-2.0 | Shipped |
| ksafe | `eu.anifantakis:ksafe` | 3.3.2 | Apache-2.0 | Shipped |
| qrose | `io.github.alexzhirkevich:qrose` | 1.3.1 | MIT | Shipped |
| cryptography-random, -core, -provider-jdk-bc, -provider-cryptokit | `dev.whyoleg.cryptography:*` | 0.6.0 | Apache-2.0 | Shipped (jdk-bc on Android, cryptokit on iOS) |
| blueFalcon-core, -peripheral, -engine-android, -engine-ios | `dev.bluefalcon:*` | 3.8.2 | Apache-2.0 | Shipped |
| kotlin-test, kotlin-test-annotations | `org.jetbrains.kotlin:*` | 2.5.0 | Apache-2.0 | Test only |
| kotlin-testJunit | `org.jetbrains.kotlin:kotlin-test-junit` (→ JUnit 4.13.2 EPL-1.0, hamcrest-core 1.3 BSD-3) | 2.5.0 | Apache-2.0 | Test only |
| kotlinx-coroutines-test | `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.11.0 | Apache-2.0 | Test only |
| turbine | `app.cash.turbine:turbine` | 1.2.1 | Apache-2.0 | Test only |
| android-gradlePlugin | `com.android.tools.build:gradle` | 9.5.3 | Apache-2.0 | Build only |
| kotlin-gradlePlugin, compose-compiler-gradlePlugin | `org.jetbrains.kotlin:*` | 2.5.0 | Apache-2.0 | Build only |
| compose-gradlePlugin | `org.jetbrains.compose:compose-gradle-plugin` | 1.13.0 | Apache-2.0 | Build only |
| sqldelight-gradlePlugin | `app.cash.sqldelight:gradle-plugin` | 2.4.1 | Apache-2.0 | Build only |
| plugins: androidApplication, androidMultiplatformLibrary, composeMultiplatform, composeCompiler, kotlinMultiplatform, kotlin-serialization, metro, sqlDelight | as above (+ `dev.zacsweers.metro` 1.6.0) | | Apache-2.0 | Build only |
| plugins: local-* | `build-logic/convention` (project code) | | GPLv3 (project) | Build only |
| `org.gradle.toolchains.foojay-resolver-convention` (settings) | | 1.0.0 | Apache-2.0 | Build only |

### 3b. iOS project (`app/iosApp`)

- Swift Package Manager: none. `packageProductDependencies` is empty, and there is no `Package.resolved` and no `XCRemoteSwiftPackageReference`.
- CocoaPods: none. There is no Podfile and no `cocoapods {}` block.
- Vendored frameworks, `.a` files, `.xcframework`s: none in the repo. The only binary is `gradle/wrapper/gradle-wrapper.jar` (Apache-2.0, build only).
- Swift sources: `iOSApp.swift` and `ContentView.swift` (project code).
- Assets: the AppIcon (placeholder, see §1 #1), AccentColor and Preview Assets.
- Linked system libraries: `libsqlite3`, CryptoKit, CoreBluetooth, Security, UIKit, Foundation, Metal (Skia). All are covered by the GPLv3 System Library exception.
- Statically linked native code from klibs: skiko (see §1 #4) and Kotlin/Native runtime (Apache-2.0).

### 3c. Vendored assets

- `core/resources/src/commonMain/composeResources/drawable/*.xml`: 122 Material Symbols / Material Icons vectors, Apache-2.0, provenance noted per file.
- `composeResources/values*/strings*.xml`: project text.
- `shared/ui/.../ui/common/AppNavigationSuiteScaffold.kt`: source adapted from Compose Material 3's `NavigationSuiteScaffold.kt` (`material3-adaptive-navigation-suite` 1.13.0), Apache-2.0, original header kept with a note of the changes (see §1 #15).
- Fonts: none vendored. There are no `.ttf`, `.otf` or `.woff` files and no `FontFamily(...)` from resources. The app uses system fonts.
- Emoji: `EmojiCatalog.kt` on `origin/feat/chat-protocol-extensions` (see §1 #9). It holds Unicode code points and Unicode character names. No emoji image or font is bundled.
- `app/androidApp/src/main/res`: the default launcher icon (placeholder, see §1 #1).
- Untracked `Untitled.jks` and `app/androidApp/release/` in the working tree: signing and output artifacts, not licensed content. Make sure they are never committed.

### 3d. Every resolved shipped artifact (Android `releaseRuntimeClasspath` + `:sharedUI` `iosArm64CompileKlibraries`)

"Family POM" means that this platform variant has no POM in the local cache; its license comes from the root artifact's POM (same project, same version line).

| Coordinates | License | Shipped in | GPLv3 verdict |
|---|---|---|---|
| `androidx.activity:activity-compose:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.activity:activity-ktx:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.activity:activity:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.annotation:annotation-experimental:1.5.1` | Apache-2.0 | Android | compatible |
| `androidx.annotation:annotation-iosarm64:1.9.1` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.annotation:annotation-jvm:1.10.0` | Apache-2.0 | Android | compatible |
| `androidx.annotation:annotation:1.10.0` | Apache-2.0 | Android | compatible |
| `androidx.annotation:annotation:1.9.1` | Apache-2.0 | iOS | compatible |
| `androidx.arch.core:core-common:2.2.0` | Apache-2.0 | Android | compatible |
| `androidx.arch.core:core-runtime:2.2.0` | Apache-2.0 | Android | compatible |
| `androidx.autofill:autofill:1.0.0` | Apache-2.0 | Android | compatible |
| `androidx.collection:collection-iosarm64:1.7.0` | Apache-2.0 | iOS | compatible |
| `androidx.collection:collection-jvm:1.7.0` | Apache-2.0 | Android | compatible |
| `androidx.collection:collection-ktx:1.7.0` | Apache-2.0 | Android | compatible |
| `androidx.collection:collection:1.7.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.compose.animation:animation-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.animation:animation-core-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.animation:animation-core:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.animation:animation:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.foundation:foundation-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.foundation:foundation-layout-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.foundation:foundation-layout:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.foundation:foundation:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material3.adaptive:adaptive-android:1.3.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material3.adaptive:adaptive:1.3.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material3:material3-adaptive-navigation-suite-android:1.5.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material3:material3-adaptive-navigation-suite:1.5.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material3:material3-android:1.5.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material3:material3-ripple-android:1.5.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material3:material3-ripple:1.5.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material3:material3:1.5.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material:material-ripple-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.material:material-ripple:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.runtime:runtime-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.runtime:runtime-annotation-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.runtime:runtime-annotation-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `androidx.compose.runtime:runtime-annotation:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.compose.runtime:runtime-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `androidx.compose.runtime:runtime-retain-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.runtime:runtime-retain-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `androidx.compose.runtime:runtime-retain:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.compose.runtime:runtime-saveable-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.runtime:runtime-saveable-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `androidx.compose.runtime:runtime-saveable:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.compose.runtime:runtime:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.compose.ui:ui-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-geometry-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-geometry:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-graphics-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-graphics:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-text-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-text:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-tooling-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-tooling-data-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-tooling-data:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-tooling-preview-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-tooling-preview:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-tooling:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-unit-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-unit:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-util-android:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui-util:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.compose.ui:ui:1.13.0` | Apache-2.0 | Android | compatible |
| `androidx.concurrent:concurrent-futures:1.1.0` | Apache-2.0 | Android | compatible |
| `androidx.core:core-ktx:1.19.1` | Apache-2.0 | Android | compatible |
| `androidx.core:core-viewtree:1.0.0` | Apache-2.0 | Android | compatible |
| `androidx.core:core:1.19.1` | Apache-2.0 | Android | compatible |
| `androidx.customview:customview-poolingcontainer:1.0.0` | Apache-2.0 | Android | compatible |
| `androidx.customview:customview:1.0.0` | Apache-2.0 | Android | compatible |
| `androidx.datastore:datastore-android:1.2.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.datastore:datastore-core-android:1.2.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.datastore:datastore-core-iosarm64:1.2.1` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.datastore:datastore-core-okio-iosarm64:1.2.1` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.datastore:datastore-core-okio-jvm:1.2.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.datastore:datastore-core-okio:1.2.1` | Apache-2.0 (AndroidX family POM) | Android + iOS | compatible |
| `androidx.datastore:datastore-core:1.2.1` | Apache-2.0 (AndroidX family POM) | Android + iOS | compatible |
| `androidx.datastore:datastore-preferences-android:1.2.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.datastore:datastore-preferences-core-android:1.2.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.datastore:datastore-preferences-core-iosarm64:1.2.1` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.datastore:datastore-preferences-core:1.2.1` | Apache-2.0 (AndroidX family POM) | Android + iOS | compatible |
| `androidx.datastore:datastore-preferences-external-protobuf:1.2.1` | BSD-3-Clause (repackaged protobuf-java/lite) (POM) | Android | compatible |
| `androidx.datastore:datastore-preferences-proto:1.2.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.datastore:datastore-preferences:1.2.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.datastore:datastore:1.2.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.emoji2:emoji2:1.7.0` | Apache-2.0 | Android | compatible |
| `androidx.fragment:fragment-ktx:1.6.2` | Apache-2.0 | Android | compatible |
| `androidx.fragment:fragment:1.6.2` | Apache-2.0 | Android | compatible |
| `androidx.graphics:graphics-path:1.1.0` | Apache-2.0 | Android | compatible |
| `androidx.graphics:graphics-shapes-android:1.1.0` | Apache-2.0 | Android | compatible |
| `androidx.graphics:graphics-shapes-iosarm64:1.1.0` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.graphics:graphics-shapes:1.1.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.interpolator:interpolator:1.0.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-common-iosarm64:2.11.0` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.lifecycle:lifecycle-common-java8:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-common-jvm:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-common:2.11.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.lifecycle:lifecycle-livedata-core-ktx:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-livedata-core:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-livedata:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-process:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-runtime-android:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-runtime-compose-android:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-runtime-compose-iosarm64:2.11.0` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.lifecycle:lifecycle-runtime-compose:2.11.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.lifecycle:lifecycle-runtime-iosarm64:2.11.0` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.lifecycle:lifecycle-runtime-ktx-android:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-runtime-ktx:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-runtime:2.11.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.lifecycle:lifecycle-viewmodel-android:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-viewmodel-compose-iosarm64:2.11.0` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0` | Apache-2.0 | iOS | compatible |
| `androidx.lifecycle:lifecycle-viewmodel-iosarm64:2.11.0` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-viewmodel-savedstate-android:2.11.0` | Apache-2.0 | Android | compatible |
| `androidx.lifecycle:lifecycle-viewmodel-savedstate-iosarm64:2.11.0` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.lifecycle:lifecycle-viewmodel-savedstate:2.11.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.lifecycle:lifecycle-viewmodel:2.11.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.loader:loader:1.0.0` | Apache-2.0 | Android | compatible |
| `androidx.navigationevent:navigationevent-android:1.2.0` | Apache-2.0 | Android | compatible |
| `androidx.navigationevent:navigationevent-compose-android:1.2.0` | Apache-2.0 | Android | compatible |
| `androidx.navigationevent:navigationevent-compose-iosarm64:1.1.1` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.navigationevent:navigationevent-compose:1.1.1` | Apache-2.0 | iOS | compatible |
| `androidx.navigationevent:navigationevent-compose:1.2.0` | Apache-2.0 | Android | compatible |
| `androidx.navigationevent:navigationevent-iosarm64:1.1.1` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.navigationevent:navigationevent:1.1.1` | Apache-2.0 | iOS | compatible |
| `androidx.navigationevent:navigationevent:1.2.0` | Apache-2.0 | Android | compatible |
| `androidx.profileinstaller:profileinstaller:1.4.0` | Apache-2.0 | Android | compatible |
| `androidx.savedstate:savedstate-android:1.5.0` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.savedstate:savedstate-compose-android:1.5.0` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.savedstate:savedstate-compose-iosarm64:1.5.0` | Apache-2.0 | iOS | compatible |
| `androidx.savedstate:savedstate-compose:1.5.0` | Apache-2.0 (AndroidX family POM) | Android + iOS | compatible |
| `androidx.savedstate:savedstate-iosarm64:1.5.0` | Apache-2.0 | iOS | compatible |
| `androidx.savedstate:savedstate-ktx:1.5.0` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.savedstate:savedstate:1.5.0` | Apache-2.0 (AndroidX family POM) | Android + iOS | compatible |
| `androidx.sqlite:sqlite-android:2.7.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.sqlite:sqlite-framework-android:2.7.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.sqlite:sqlite-framework:2.7.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.sqlite:sqlite:2.7.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.startup:startup-runtime:1.1.1` | Apache-2.0 (AndroidX family POM) | Android | compatible |
| `androidx.tracing:tracing-android:2.0.5` | Apache-2.0 | Android | compatible |
| `androidx.tracing:tracing-ktx:2.0.5` | Apache-2.0 | Android | compatible |
| `androidx.tracing:tracing:2.0.5` | Apache-2.0 | Android | compatible |
| `androidx.versionedparcelable:versionedparcelable:1.1.1` | Apache-2.0 | Android | compatible |
| `androidx.viewpager:viewpager:1.0.0` | Apache-2.0 | Android | compatible |
| `androidx.window:window-core-android:1.5.0` | Apache-2.0 | Android | compatible |
| `androidx.window:window-core-iosarm64:1.5.0` | Apache-2.0 (AndroidX family POM) | iOS | compatible |
| `androidx.window:window-core:1.5.0` | Apache-2.0 | Android + iOS | compatible |
| `androidx.window:window:1.5.0` | Apache-2.0 | Android | compatible |
| `app.cash.sqldelight:android-driver:2.4.1` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `app.cash.sqldelight:async-extensions-iosarm64:2.4.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `app.cash.sqldelight:async-extensions-jvm:2.4.1` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `app.cash.sqldelight:async-extensions:2.4.1` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `app.cash.sqldelight:coroutines-extensions-iosarm64:2.4.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `app.cash.sqldelight:coroutines-extensions-jvm:2.4.1` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `app.cash.sqldelight:coroutines-extensions:2.4.1` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `app.cash.sqldelight:native-driver-iosarm64:2.4.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `app.cash.sqldelight:native-driver:2.4.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `app.cash.sqldelight:runtime-iosarm64:2.4.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `app.cash.sqldelight:runtime-jvm:2.4.1` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `app.cash.sqldelight:runtime:2.4.1` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `co.touchlab:kermit-android:2.2.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `co.touchlab:kermit-core-android:2.2.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `co.touchlab:kermit-core-iosarm64:2.2.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `co.touchlab:kermit-core:2.2.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `co.touchlab:kermit-iosarm64:2.2.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `co.touchlab:kermit:2.2.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `co.touchlab:sqliter-driver-iosarm64:1.3.3` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `co.touchlab:sqliter-driver:1.3.3` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `co.touchlab:stately-concurrency-iosarm64:2.1.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `co.touchlab:stately-concurrency:2.1.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `co.touchlab:stately-strict-iosarm64:2.1.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `co.touchlab:stately-strict:2.1.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.decompose:decompose-android:3.6.2` | Apache-2.0 | Android | compatible |
| `com.arkivanov.decompose:decompose-iosarm64:3.6.2` | Apache-2.0 | iOS | compatible |
| `com.arkivanov.decompose:decompose:3.6.2` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.decompose:extensions-compose-android:3.6.2` | Apache-2.0 | Android | compatible |
| `com.arkivanov.decompose:extensions-compose-experimental-android:3.6.2` | Apache-2.0 | Android | compatible |
| `com.arkivanov.decompose:extensions-compose-experimental-iosarm64:3.6.2` | Apache-2.0 | iOS | compatible |
| `com.arkivanov.decompose:extensions-compose-experimental:3.6.2` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.decompose:extensions-compose-iosarm64:3.6.2` | Apache-2.0 | iOS | compatible |
| `com.arkivanov.decompose:extensions-compose:3.6.2` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.essenty:back-handler-android:2.7.1` | Apache-2.0 | Android | compatible |
| `com.arkivanov.essenty:back-handler-iosarm64:2.7.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.essenty:back-handler:2.7.1` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.essenty:instance-keeper-android:2.7.1` | Apache-2.0 | Android | compatible |
| `com.arkivanov.essenty:instance-keeper-iosarm64:2.7.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.essenty:instance-keeper:2.7.1` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.essenty:lifecycle-android:2.7.1` | Apache-2.0 | Android | compatible |
| `com.arkivanov.essenty:lifecycle-iosarm64:2.7.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.essenty:lifecycle:2.7.1` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.essenty:state-keeper-android:2.7.1` | Apache-2.0 | Android | compatible |
| `com.arkivanov.essenty:state-keeper-iosarm64:2.7.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.essenty:state-keeper:2.7.1` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.essenty:utils-internal-android:2.7.1` | Apache-2.0 | Android | compatible |
| `com.arkivanov.essenty:utils-internal-iosarm64:2.7.1` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.essenty:utils-internal:2.7.1` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-android:4.4.0` | Apache-2.0 | Android | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-extensions-coroutines-android:4.4.0` | Apache-2.0 | Android | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-extensions-coroutines-iosarm64:4.4.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-extensions-coroutines:4.4.0` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-iosarm64:4.4.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-logging-android:4.4.0` | Apache-2.0 | Android | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-logging-iosarm64:4.4.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-logging:4.4.0` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-main-android:4.4.0` | Apache-2.0 | Android | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-main-iosarm64:4.4.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-main:4.4.0` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-timetravel-android:4.4.0` | Apache-2.0 | Android | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-timetravel-iosarm64:4.4.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-timetravel-proto-internal-android:4.4.0` | Apache-2.0 | Android | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-timetravel-proto-internal-iosarm64:4.4.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-timetravel-proto-internal:4.4.0` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin-timetravel:4.4.0` | Apache-2.0 | Android + iOS | compatible |
| `com.arkivanov.mvikotlin:mvikotlin:4.4.0` | Apache-2.0 | Android + iOS | compatible |
| `com.google.guava:listenablefuture:1.0` | No <licenses> in POM; parent guava-parent is Apache-2.0 | Android | compatible (see note) |
| `com.squareup.okio:okio-iosarm64:3.18.2` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `com.squareup.okio:okio-jvm:3.18.2` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `com.squareup.okio:okio:3.18.2` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `dev.bluefalcon:blue-falcon-core-android:3.8.2` | Apache-2.0 | Android | compatible |
| `dev.bluefalcon:blue-falcon-core-iosarm64:3.8.2` | Apache-2.0 | iOS | compatible |
| `dev.bluefalcon:blue-falcon-core:3.8.2` | Apache-2.0 | Android + iOS | compatible |
| `dev.bluefalcon:blue-falcon-engine-android-android:3.8.2` | Apache-2.0 | Android | compatible |
| `dev.bluefalcon:blue-falcon-engine-android:3.8.2` | Apache-2.0 | Android | compatible |
| `dev.bluefalcon:blue-falcon-engine-ios-iosarm64:3.8.2` | Apache-2.0 | iOS | compatible |
| `dev.bluefalcon:blue-falcon-engine-ios:3.8.2` | Apache-2.0 | iOS | compatible |
| `dev.bluefalcon:blue-falcon-peripheral-android:3.8.2` | Apache-2.0 | Android | compatible |
| `dev.bluefalcon:blue-falcon-peripheral-iosarm64:3.8.2` | Apache-2.0 | iOS | compatible |
| `dev.bluefalcon:blue-falcon-peripheral:3.8.2` | Apache-2.0 | Android + iOS | compatible |
| `dev.chrisbanes.haze:haze-android:2.2.0` | Apache-2.0 | Android | compatible |
| `dev.chrisbanes.haze:haze-blur-android:2.2.0` | Apache-2.0 | Android | compatible |
| `dev.chrisbanes.haze:haze-blur-iosarm64:2.2.0` | Apache-2.0 | iOS | compatible |
| `dev.chrisbanes.haze:haze-blur:2.2.0` | Apache-2.0 | Android + iOS | compatible |
| `dev.chrisbanes.haze:haze-iosarm64:2.2.0` | Apache-2.0 | iOS | compatible |
| `dev.chrisbanes.haze:haze-utils-android:2.2.0` | Apache-2.0 | Android | compatible |
| `dev.chrisbanes.haze:haze-utils-iosarm64:2.2.0` | Apache-2.0 | iOS | compatible |
| `dev.chrisbanes.haze:haze-utils:2.2.0` | Apache-2.0 | Android + iOS | compatible |
| `dev.chrisbanes.haze:haze:2.2.0` | Apache-2.0 | Android + iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-bigint-iosarm64:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-bigint-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-bigint:0.6.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-bom:0.6.0` | Apache-2.0 (POM, Maven Central) | Android (BOM, no code) | compatible |
| `dev.whyoleg.cryptography:cryptography-core-iosarm64:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-core-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-core:0.6.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-base-iosarm64:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-base-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-base:0.6.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-cryptokit-iosarm64:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-cryptokit:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-jdk-bc-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-jdk-bc:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-jdk-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-provider-jdk:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-random-iosarm64:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-random-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-random:0.6.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-asn1-iosarm64:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-asn1-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-asn1-modules-iosarm64:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-asn1-modules-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-asn1-modules:0.6.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-asn1:0.6.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-pem-iosarm64:0.6.0` | Apache-2.0 (POM, Maven Central) | iOS | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-pem-jvm:0.6.0` | Apache-2.0 (POM, Maven Central) | Android | compatible |
| `dev.whyoleg.cryptography:cryptography-serialization-pem:0.6.0` | Apache-2.0 (POM, Maven Central) | Android + iOS | compatible |
| `dev.zacsweers.metro:runtime-iosarm64:1.6.0` | Apache-2.0 | iOS | compatible |
| `dev.zacsweers.metro:runtime-jvm:1.6.0` | Apache-2.0 | Android | compatible |
| `dev.zacsweers.metro:runtime:1.6.0` | Apache-2.0 | Android + iOS | compatible |
| `eu.anifantakis:ksafe-android:3.3.2` | Apache-2.0 | Android | compatible |
| `eu.anifantakis:ksafe-iosarm64:3.3.2` | Apache-2.0 | iOS | compatible |
| `eu.anifantakis:ksafe:3.3.2` | Apache-2.0 | Android + iOS | compatible |
| `io.github.alexzhirkevich:qrose-android:1.3.1` | MIT | Android | compatible |
| `io.github.alexzhirkevich:qrose-core-android:1.3.1` | MIT | Android | compatible |
| `io.github.alexzhirkevich:qrose-core-iosarm64:1.3.1` | MIT | iOS | compatible |
| `io.github.alexzhirkevich:qrose-core:1.3.1` | MIT | Android + iOS | compatible |
| `io.github.alexzhirkevich:qrose-encoder-core-android:1.3.1` | MIT | Android | compatible |
| `io.github.alexzhirkevich:qrose-encoder-core-iosarm64:1.3.1` | MIT | iOS | compatible |
| `io.github.alexzhirkevich:qrose-encoder-core:1.3.1` | MIT | Android + iOS | compatible |
| `io.github.alexzhirkevich:qrose-encoder-matrix-android:1.3.1` | MIT | Android | compatible |
| `io.github.alexzhirkevich:qrose-encoder-matrix-iosarm64:1.3.1` | MIT | iOS | compatible |
| `io.github.alexzhirkevich:qrose-encoder-matrix:1.3.1` | MIT | Android + iOS | compatible |
| `io.github.alexzhirkevich:qrose-iosarm64:1.3.1` | MIT | iOS | compatible |
| `io.github.alexzhirkevich:qrose:1.3.1` | MIT | Android + iOS | compatible |
| `io.github.alexzhirkevich:compottie-core:2.4.0` | MIT | Android + iOS | compatible |
| `io.github.alexzhirkevich:compottie:2.4.0` | MIT | Android + iOS | compatible |
| `io.github.alexzhirkevich:keight-core:0.0.07` | MIT | Android + iOS | compatible |
| `io.github.alexzhirkevich:keight:0.0.07` | MIT | Android + iOS | compatible |
| `org.bouncycastle:bcprov-jdk18on:1.83` | Bouncy Castle Licence (MIT-style) (POM, Maven Central) | Android | compatible (see note) |
| `org.jetbrains.androidx.lifecycle:lifecycle-common-iosarm64:2.11.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-common-jvm:2.11.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-common:2.11.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime-android:2.11.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose-android:2.11.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose-iosarm64:2.11.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime-iosarm64:2.11.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime:2.11.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-iosarm64:2.11.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate-iosarm64:2.11.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-savedstate:2.11.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel:2.11.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.androidx.navigationevent:navigationevent-compose-iosarm64:1.1.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.androidx.navigationevent:navigationevent-compose:1.1.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.androidx.savedstate:savedstate-compose-uikitarm64:1.3.6` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.androidx.savedstate:savedstate-compose:1.3.6` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.androidx.savedstate:savedstate:1.3.6` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.androidx.window:window-core-iosarm64:1.5.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.androidx.window:window-core:1.5.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.animation:animation-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.animation:animation-core-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.animation:animation-core-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.animation:animation-core:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.animation:animation-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.animation:animation:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.annotation-internal:annotation:1.10.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.collection-internal:collection:1.10.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.components:components-resources-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.components:components-resources-iosArm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.components:components-resources:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.foundation:foundation-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.foundation:foundation-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.foundation:foundation-layout-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.foundation:foundation-layout-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.foundation:foundation-layout:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.foundation:foundation:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.material3.adaptive:adaptive-android:1.3.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.material3.adaptive:adaptive-iosarm64:1.3.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.compose.material3.adaptive:adaptive:1.3.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.material3:material3-adaptive-navigation-suite-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.material3:material3-adaptive-navigation-suite-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.material3:material3-adaptive-navigation-suite:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.material3:material3-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.material3:material3-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.material3:material3-ripple-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.material3:material3-ripple-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.material3:material3-ripple:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.material3:material3:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.material:material-ripple-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.material:material-ripple-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.material:material-ripple:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.runtime:runtime-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.runtime:runtime-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.runtime:runtime-saveable-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.runtime:runtime-saveable-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.runtime:runtime-saveable:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.runtime:runtime:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.ui:ui-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-backhandler-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-backhandler:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-geometry-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-geometry-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-geometry:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.ui:ui-graphics-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-graphics-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-graphics:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.ui:ui-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-skiko-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-skiko:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-text-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-text-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-text:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.ui:ui-tooling-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-tooling-data-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-tooling-data:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-tooling-preview-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-tooling-preview-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-tooling-preview:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.ui:ui-tooling:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-uikit-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-uikit:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-unit-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-unit-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-unit:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.ui:ui-util-android:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.compose.ui:ui-util-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.compose.ui:ui-util:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.compose.ui:ui:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.kotlin:kotlin-stdlib:2.5.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.kotlinx:atomicfu-jvm:0.28.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.kotlinx:atomicfu-iosarm64:0.32.1` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.kotlinx:atomicfu:0.32.1` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.11.0` | Apache-2.0 | Android (BOM, no code) | compatible |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-iosarm64:1.11.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.11.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-datetime-iosarm64:0.8.0` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-datetime-jvm:0.8.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.kotlinx:kotlinx-datetime:0.8.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-io-bytestring-iosarm64:0.9.3` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-io-bytestring-jvm:0.9.3` | Apache-2.0 | Android | compatible |
| `org.jetbrains.kotlinx:kotlinx-io-bytestring:0.9.3` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-io-core-iosarm64:0.9.3` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-io-core-jvm:0.9.3` | Apache-2.0 | Android | compatible |
| `org.jetbrains.kotlinx:kotlinx-io-core:0.9.3` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-bom:1.13.0` | Apache-2.0 | Android (BOM, no code) | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-core-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-json-iosarm64:1.13.0` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:1.13.0` | Apache-2.0 | Android | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0` | Apache-2.0 | Android + iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-protobuf-iosarm64:1.7.3` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.7.3` | Apache-2.0 (JetBrains family POM) | iOS | compatible |
| `org.jetbrains.skiko:skiko-iosarm64:0.156.1` | Apache-2.0 | iOS | compatible |
| `org.jetbrains.skiko:skiko:0.156.1` | Apache-2.0 | iOS | compatible |
| `org.jetbrains:annotations:26.1.0` | Apache-2.0 | Android | compatible |
| `org.jspecify:jspecify:1.0.0` | Apache-2.0 | Android | compatible |

## 4. What needs action

1. **Replace the placeholder app icons** (iOS JetBrains-wizard icon, Android Studio default robot) with original artwork before any store submission. Third-party branding cannot go to the stores.
2. **Add an "Open-source licenses" / notices screen or file** to both apps. It should hold the Apache-2.0 text and the NOTICE contents (AndroidX, Compose, Kotlin, etc.), plus the MIT (QRose), Bouncy Castle and BSD-3 (protobuf, Skia, libwebp) notices, and the HarfBuzz, ICU/Unicode, expat, libpng, libjpeg-turbo/IJG, zlib and DNG SDK notices bundled by skiko on iOS. This is a condition of those licenses, and the App Store permission does not remove it.
3. **Write the GPLv3 §7 additional permission** so that it covers only code the owner holds copyright in, plus contributions under a CLA or DCO. Keep the dependency policy at "no GPL, LGPL or AGPL dependencies" and recheck at each dependency bump. Nothing shipped today blocks the permission.
4. (Optional, not a license issue) `ui-tooling` and MVIKotlin `timetravel`/`logging` sit on the Android **release** runtime classpath. Consider moving `ui-tooling` to `debugImplementation` and leaving out timetravel in release builds.
5. No action for Bouncy Castle, cryptography-kotlin, Blue Falcon, KSafe, Kermit, Metro, Decompose, MVIKotlin or SQLDelight. All are permissive and GPLv3-compatible. No Google Play or Firebase artifacts are present.

Caveat: this is an engineering audit, not legal advice. POM license fields were taken as given. Skiko's bundled native libraries were identified by file name inside the klib; confirm the exact upstream notices from skiko's `THIRD_PARTY_NOTICES` when you build the notices screen.
