# AGENTS.md: BitMessage

A Kotlin Multiplatform app for **Android and iOS** with a shared **Compose Multiplatform** UI. The base is the
JetBrains KMP wizard (Android + iOS, shared Compose UI, tests); the build conventions, `core/` modules and
architecture are the ones every project of ours uses (Decompose + MVIKotlin + Metro).

The template's `Note` sample is gone (M1); `feature/tab/chats` and `feature/chat` show the shape every feature keeps.

## Architecture documents

The BLE mesh messenger architecture lives in [docs/architecture/](docs/architecture/README.md): module graph,
interfaces, data flows, state machines, wire format, storage, concurrency, stability, testing, risks,
milestones and the ADRs in [docs/architecture/adr/](docs/architecture/adr/README.md). Read the relevant
document before you change a module boundary, a packet, a table or a state machine; a change to a fixed
decision needs a new ADR. The developer's decisions are recorded in ADRs 006, 010, 016, 017 and 019-025.

## Principles

Clean Architecture, SOLID, KISS, YAGNI. In practice:

- Build only what a feature needs today. No speculative abstractions, modules or targets.
- Dependencies point inward: `feature → core:domain ← core:data`. Features never see data or database types.
- All logic below the UI (components, stores, repositories) is shared Kotlin; the UI is shared Compose.
- One responsibility per module; a module exposes interfaces, not its implementation details.

## Platforms and modules

| Gradle path | Directory | Role |
|---|---|---|
| `:androidApp` | `app/androidApp` | Android entry point: `BitMessageApplication` owns the graph, `MainActivity` the retained root |
| — | `app/iosApp` | iOS app (SwiftUI shell). `AppDelegate` owns `IosApp` (from the static `SharedUI` framework) and forwards state restoration to it; the build phase runs `:sharedUI:embedAndSignAppleFrameworkForXcode` |
| `:sharedUI` | `shared/ui` | Compose UI for both platforms: `screens/root/launch/LaunchContent` (the one UI entry: `App(root)`, `WipeUnfinishedApp` or `DatabaseNewerApp`, by `LaunchComponent`'s stack), one `XxxContent` per component under `ui/screens/` in the same folders as the feature (`screens/tab/settings/list/SettingsContent`). `screens/tab/main/MainTabContent` puts the tabs on `AppNavigationSuiteScaffold`, our copy of Material's (floating bar or rail by window size); search opens in the bar over the tab's list. `iosMain` holds only the UIKit entry `IosApp` (`ApplicationLifecycle`, `ComposeUIViewController`) |
| `:sharedLogic` | `shared/logic` | The Metro application graph: `AppGraph` (common) + `AndroidAppGraph` / `NativeAppGraph` with the platform bindings. `nativeMain`: `AppRoot` (graph, `LaunchComponent`, `StateKeeperDispatcher`) and `StateKeeperUtils` (save/restore through `NSCoder`) |
| `:core:common` | `core/common` | `AppDispatchers`, `Log` (Kermit), Decompose/MVIKotlin glue (`asValue`, `combine`, `coroutineScope`, `PreviewComponentContext`), `CommonBindings` (StoreFactory, dispatchers) |
| `:core:domain` | `core/domain` | Entities, value classes, repository interfaces, pure rules. Plain Kotlin |
| `:core:data` | `core/data` | Repository implementations over the database (and the network when there is one) |
| `:core:database` | `core/database` | SQLDelight `AppDatabase`, DAO interfaces, `SqlDriverFactory` (platform drivers) |
| `:core:resources` | `core/resources` | Compose resources (strings, images; `Res` is public), `AppTheme`, the identity palette |
| `:core:transport` | `core/transport` | BLE links (Blue Falcon in `bleMain`), link frames incl. LINK_ACK, the link state machine |
| `:core:mesh` | `core/mesh` | Packet codec, TLV, fragments, dedup, hop acks; 1 hop until M3 |
| `:core:crypto` | `core/crypto` | Noise XX, transport cipher, fingerprint on cryptography-kotlin (JDK + BC / CryptoKit). No I/O, no coroutines |
| `:core:vault` | `core/vault` | `KeyVault` over KSafe: the identity keys |
| `:core:protocol` | `core/protocol` | `SessionManager` (one Noise session per peer) behind `SessionLayer` |
| `:core:messaging` | `core/messaging` | Outbox, delivery state machine, receiver, the runtime that builds the stack |
| `:core:wipe` | `core/wipe` | `DefaultWipeService`: the hold, the fsynced marker, the erase order of §6.6, resume at launch |
| `:core:audio` | `core/audio` | Voice-note recorder, player, joiner and drafts per platform (interfaces in `core:domain/audio`, ADR-040); not linked into the iOS release while the mic is off |
| `:core:media` | `core/media` | Photos for sending (ADR-049): the platform encoders, our check of JPEG segments, blurhash (interface in `core:domain/photo`). `file/`: the encrypted files of the chats on disk (`FileStore`) |
| `:core:debugtools` | `core/debugtools` | Device-test deep links; debug builds only (release checks guard it) |
| `:core:testing` | `core/testing` | Fake radio, simulated air, in-memory stores (test source sets only) |
| `:feature:root` | `feature/root` | `RootComponent`: onboarding until the identity is Ready, then `:feature:tab:main` (nothing else). `launch/LaunchComponent`, the top of the tree over it: picks the launch's screen from `AppStart` (the root; C11 alone after a failed resumed wipe; the "Update" screen for a newer database) and swaps in a new root after a wipe. The platform entry points choose no screen |
| `:feature:onboarding` | `feature/onboarding` | C1 onboarding |
| `:feature:avatar` | `feature/avatar` | The avatar picker (ADR-055 §8): it only chooses; the screen that shows it keeps it in its own sheet `ChildSlot` and stores the choice |
| `:feature:block` | `feature/block` | The question "Block Sam?" (ADR-060): it blocks and tells its owner the result; each screen that opens it keeps it in its own `ChildSlot` |
| `:feature:verify` | `feature/verify` | The question "Sam scanned your code" with the check code (ADR-013), as `:feature:block`: used by the verify page of the profile and by My QR code in Settings |
| `:feature:chat` | `feature/chat` | The one chat screen: private chats (C3), Saved messages (C16) and the Live area (C5). What a chat shows and allows comes from `ChatKind.capabilities` (ADR-044) |
| `:feature:profile` | `feature/profile` | C7 profile; opened from a chat as the third Chats panel |
| `:feature:wipe` | `feature/wipe` | C11 emergency wipe: hold 3 s, opened from Settings, the Android shortcut or the iOS quick action, in a root `ChildSlot` (ADR-039) |
| `:feature:groupchat`, `:feature:media`, `:feature:pairing` | `feature/<name>` | Design-port contracts and previews for M6-M10 (C4, media, C13); not reachable in the app yet (review 2026-12-08) |
| `:feature:tab:main` | `feature/tab/main` | `TabComponent` (Chats, People, Outbox, Settings; `bringToFront`) and the `ChildPanels` hosts: Chats + Chat, Settings + subpage (About). The UI sets the panels mode from the window width |
| `:feature:tab:chats` | `feature/tab/chats` | C2 Chats: the chat rows |
| `:feature:tab:people` | `feature/tab/people` | C6 People (content with M3) |
| `:feature:tab:outbox` | `feature/tab/outbox` | C9 Outbox (content with M4) |
| `:feature:tab:settings` | `feature/tab/settings` | C10 Settings list (dialogs in a `ChildSlot`), About, Edit nickname |

KMP targets: Android, `iosArm64`, `iosSimulatorArm64` (set once in `configureKotlinMultiplatform`).

Apple code goes in `nativeMain`, not `iosMain`, so a `macosArm64` target can be added later by adding it in
`configureKotlinMultiplatform` alone. Only UIKit-bound code stays in `iosMain` (today: `IosApp` in `:sharedUI`,
because `ComposeUIViewController` and Essenty's `ApplicationLifecycle` do not exist on macOS).

## Data flow

UI (`sharedUI`) → `XxxComponent` (Decompose, exposes `Value<Model>`) → `XxxStore` (MVIKotlin) → repository
interface (`core:domain`) → implementation (`core:data`) → DAO (`core:database`). Changes come back as `Flow`s
collected by the store's executor; the component maps `State → Model` in `mapper/`.

## Components and DI

- **Implementations stay `internal` to their module.** Each module contributes them to the app graph from one
  `di/<Module>Bindings` container (`@ContributesTo(AppScope::class) @BindingContainer abstract class`) with
  `@Binds internal abstract val Impl.bindX: Interface` and, for third-party types, `@Provides` in its companion.
  Containers: `CommonBindings`, `DatabaseBindings`, `DataBindings`, and one per feature (`RootBindings`, `PeopleBindings`).
- Platform-only inputs (Android `Context`, `SqlDriverFactory`, later HTTP engines) are provided by the platform
  graphs in `sharedLogic` (`AndroidAppGraph`, `NativeAppGraph`).
- Each component is `interface XxxComponent` (with a nested `fun interface Factory`) +
  `internal class DefaultXxxComponent` (`ComponentContext by componentContext`) +
  `internal class DefaultXxxComponentFactory` (`@Inject`), bound in the feature's bindings container.
- A parent receives its children's `Factory` types through its own factory's constructor; Metro wires the chain.
  Nothing calls a `Default…` constructor outside its own module.
- State is exposed as Decompose `Value`; navigation configs are private `@Serializable` types.
- Feature layout: `XComponent`, `DefaultXComponent`, `PreviewXComponent`, `store/XStore` + `store/XStoreFactory`
  (MVIKotlin, created with `instanceKeeper.getStore`), `mapper/XStateMapper` (`State → Model`), `di/XBindings`.
  A module with several components puts each in a folder named for its role, with its own `store/` and
  `mapper/` (`feature/tab/settings`: `list/`, `dialog/`, `about/`). The UI in `shared/ui` mirrors those folders.
- Navigation leaves a component through a single `Output` callback in its factory (or `onBack` when that is
  all); the parent maps child outputs to its own. A component with no state of its own has no store.
- Navigation models: screens in a `ChildStack`; tabs in a `ChildStack` switched with `bringToFront`; a dialog
  or sheet in a `ChildSlot` owned by the component that shows it (a store never holds "dialog open" state);
  a list with its detail in `ChildPanels` (`handleBackButton = true`). The panels mode is UI input: the
  UI picks `DUAL` from an expanded window width and passes it down (`TabComponent.setPanelsMode`), so a large
  screen shows Chats + Chat and Settings + About side by side. A list never takes its selection as input;
  the UI derives it from `panels.details` and highlights it only in two-pane mode. Rendering `ChildPanels`
  needs `decompose-compose-experimental`.
- Page transition and back gesture: `CupertinoTransition` (`ui/common/CupertinoPredictiveBack`) is the one push, pop
  and back-gesture animation on both platforms: the top page slides, the page under it moves a quarter and dims;
  reduce motion crossfades and the page does not follow the finger. Tabs with details use `AppChildPanels`
  (`ui/common`), never Decompose's `ChildPanels` directly: without animators it shows pages at once. A full page kept
  in a `ChildSlot` (Archived, Verify, group members) goes through `AppPageSlot`; its owner is a `BackHandlerOwner`, so
  the page can follow the gesture. On two panes pages change at once. `RootContent` slides Onboarding -> Tab only.
  Android gets system back through `retainedComponent` (`enableOnBackInvokedCallback` is on); Apple platforms
  have no system back, so `AppRoot` owns a `BackDispatcher` and `IosApp` drives it with Decompose's
  `PredictiveBackGestureOverlay` (leading edge only).
- The apps run `launchApp(...)` and make one `LaunchComponent` with `launchComponent(componentContext, start.launch)`
  on the main thread; it creates the root with `graph.rootComponentFactory` when there is a graph. Android:
  `retainedComponent` (state saved with the Activity). iOS: `AppRoot(ApplicationLifecycle())` with a `StateKeeperDispatcher`; the Swift
  `AppDelegate` calls `saveState` / `restoreState` from `application(_:shouldSave/RestoreSecureApplicationState:)`,
  and `LaunchComponent` is created lazily after any restore.

### Adding a feature

1. `feature/<name>/build.gradle.kts` with `alias(libs.plugins.local.feature)`; `include(":feature:<name>")`.
2. Component + store + mapper + `di/<Name>Bindings` as in `feature/tab/chats`.
3. A child in the parent that owns it, taking `<Name>Component.Factory`: `TabComponent` for a tab
   (`feature/tab/<name>`, `include(":feature:tab:<name>")`), otherwise the panel or stack that opens it.
   `RootComponent` only switches between onboarding and the main tab.
4. `<Name>Content` in `shared/ui/.../ui/screens/<same folders as the feature>/` and a branch in the
   parent's `Children` (or `ChildPanels`).
5. Store test in `commonTest` (fake repositories, `DefaultStoreFactory`, `Dispatchers.setMain`).

## Build conventions (`build-logic/convention`)

| Plugin alias | What it does |
|---|---|
| `local.kotlin.multiplatform` | KMP + Android KMP library + serialization; Android + iOS targets; JDK 17; host tests on; coroutines, datetime and serialization in `commonMain`; the `testing` bundle in `commonTest`. Android namespace from the path: `:core:common` → `<app.basePackage>.core.common` |
| `local.compose.multiplatform` | Compose plugin + compiler; runtime, foundation, ui, material3, adaptive, resources, previews |
| `local.feature` | `local.kotlin.multiplatform` + Metro; `api(:core:domain)`, `:core:common`, Decompose and MVIKotlin bundles |
| `local.sqlDelight` | SQLDelight with `generateAsync = true`; Android, native and JDBC (host tests) drivers; `-lsqlite3` for native |

New modules use these plugins. Add every dependency to `gradle/libs.versions.toml` first; never put versions in
build files. Reference modules with typesafe accessors (`implementation(projects.core.domain)`), never
`project(":…")`; the one exception is `build-logic`, where the accessors do not exist.

The base package lives in one place: `app.basePackage` in `gradle.properties` (also the Android applicationId
and the iOS bundle id). `scripts/rename.sh <package> <Name> ["Display Name"]` renames the package and its
directories, every `BitMessage` name (Gradle project, Xcode product, `BitMessageApplication`) and the display
name; a repository created from the GitHub template runs it on its first push
(`.github/workflows/template-init.yml`, names derived from the repository).

## Stack

Kotlin 2.4 · Compose Multiplatform (Material 3, adaptive, navigation suite) · Decompose + Essenty · MVIKotlin · Metro DI · kotlinx (coroutines,
serialization, datetime) · SQLDelight · Kermit · Compose resources. Tests: kotlin-test, coroutines-test, Turbine. Releases: fastlane.

## Commands

```bash
./gradlew :androidApp:assembleDebug                       # Android app
./gradlew testAndroidHostTest                             # all JVM unit tests (fast)
./gradlew iosSimulatorArm64Test                           # all iOS simulator tests
./gradlew :sharedUI:compileKotlinIosSimulatorArm64        # iOS compile check
./gradlew :sharedUI:linkDebugFrameworkIosSimulatorArm64   # iOS framework link check
app/androidApp/check-minified.sh emulator-5554             # crypto on the release build as R8 leaves it; after a change of R8 rules, crypto library or AGP
```

iOS: open `app/iosApp/iosApp.xcodeproj` and run. For a device build make `app/iosApp/Configuration/Local.xcconfig` with the
one line `TEAM_ID=<your Apple team id>`; git ignores it, and the team is never committed.

## CI and releases (`.github/workflows`, `fastlane/`)

- `ci.yml` (pull requests, `main`): Android host tests and a debug APK; iOS simulator tests and a simulator build.
- `release.yml` (tags `v*.*.*`): fastlane builds a signed AAB/APK (Play internal track, draft; APK on the GitHub
  Release) and a signed IPA (TestFlight). Version name = tag, version code = run number. Secrets: `fastlane/README.md`.
- `template-init.yml`: one-time renaming of a repository created from the template.
- Store metadata lives in `fastlane/metadata/{android,ios}/<locale>/`; every upload lane leaves a draft.

## Rules for agents

- Verify a change with the narrowest Gradle task that covers it; run the iOS compile task too when you change
  `commonMain` or `iosMain`.
- Never log, print or persist secrets.
- Every random byte comes from `RandomBytes` (the platform CSPRNG). `kotlin.random`, `java.util.Random` and
  similar are banned in production sources; `./gradlew checkNoKotlinRandom` enforces it (tests are exempt).
- Do not edit the generated `Res` class or SQLDelight output; change `composeResources/` or `.sq` files.
- Skills for this stack are in `.agents/skills/` (index: `.agents/AGENTS.md`). Use them before writing
  Decompose, MVIKotlin, Metro or Compose code.
