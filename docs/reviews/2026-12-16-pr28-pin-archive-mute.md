# Review: PR #28, pin, archive and mute in Chats (schema 7)

Head `bd7f8cf6`, against `origin/main` `118aa341`. One pass, 2026-12-16.

**Verdict: merge after fixes (1).** Migration 7 and the DAO rules are correct. One major: a chat archived by swipe can be archived again by itself when a new message brings it back.

## Findings

1. **Major. A swiped chat archives itself again when it comes back.** `shared/ui/.../tab/chats/component/ChatRow.kt`, `rememberSwipeToDismissBoxState` with the `LaunchedEffect(state)` below it. The file is not in the diff, but this PR makes its swipes live for the first time.
   - Cause: the state is saveable and `LazyColumn` keeps it per row key. The archived row leaves the list while `state.reset()` still animates, so "EndToStart" is saved. When the same key returns, the row starts as swiped and the effect runs `onSwipe` again.
   - Case: swipe Sam left and stay on the list (one pane, or two). Sam writes. The DAO unarchives the chat, the row appears and archives itself. The user never sees the message. Unarchive by swipe on the Archived page uses the same row.
   - Evidence: a temporary iOS simulator test with the real `ChatRow` in a `LazyColumn`: swipe left, remove the row N ms after the callback, put it back. The callback ran **twice** for N = 16 and 50, once for 100, 200 and 1000. N stands for the database write plus the new list; I did not measure it on a phone. Pin (the row moves but stays in the list) ran once. With reduced motion the state snaps back at once, so it should not happen there (read only).
   - Opening a chat on one pane or the Archived page in between should drop the saved state (read only), so on a phone it will look random.
   - Test to add: the one above, expecting one call for every N.
2. **Minor. Search can open during a selection.** `ChatsContent.kt`, `HomeScreen`: `SelectionBar` shows whenever `model.selection != null`, also while searching, and the floating bar with its search button stays. Case: select two chats, tap search: "2 selected" stays over the results, a tap on a result opens the chat instead of selecting it, and Archive acts on two chats that are not visible. Read only. Test: opening search ends the selection (or the button is hidden while selecting).
3. **Minor. No query uses the new index.** `6.sqm:7`, `Chat.sq:35`. `EXPLAIN QUERY PLAN` for `chatSummaries` is the same with and without `chat_sections`: `SCAN c USING INDEX chat_activity`. The query reads all private chats and the sections are made in the mapper. 06-storage asks for the index, so the PR follows the document; the cost is one more index to update per message. Lead: keep it, or drop it from the document and from `6.sqm` now. After the merge that needs another migration.
4. **Minor. Migration test gaps.** No test runs the migration on the native driver; the 8 iOS database tests cover only files, the gate and the version check. `SchemaSevenMigrationTest` says "the test data covers every table", but it fills only peer, chat, message and `live_seen`. My temporary native test (6 to 7, with a setting row) passed, so this is about the next migration.
5. **Minor. Back order is tested with a stand-in.** `ChatsPanelComponentTest` registers a plain `BackCallback` on a preview component. Nothing tests the page over a selection, or the page after recreation. Both work (temporary tests).

## Migration 7 against ADR-027 (amendment of 2026-12-11)

| The amendment requires | PR |
|---|---|
| "a branch never edits a table without a migration" | Yes: `6.sqm`; `1.sqm` to `5.sqm` are untouched |
| CI runs `verifySqlDelightMigration`, which "fails when the migrations do not turn every kept `.db` into the current schema" | Passes |
| Baseline `1.db` is kept | Unchanged |
| "the schema of each released build is kept as `<version>.db`" | Not due: no outside build yet |
| "test phones are upgraded, never reset" | Every row is kept, flags start at 0 |

- **06-storage:** the three columns and the index match §6.1 and §6.2.
- **Number:** 7 is right; `main` is at 6, and #23, #26 and #27 add no migration.
- **Same as a fresh install:** columns, order, defaults and index names by the tests; index columns by the verify task. The schema has no triggers.
- **Drivers:** JDBC and native were run. Android was not run on a device; the statements are plain `ADD COLUMN` with a constant default, which SQLite 3.22 (Android 10) supports.
- **`SchemaSixMigrationTest` is not weakened:** the fresh-install check moved to the schema 7 test, which covers 1 to 7. `chatSummaries()` needs the new columns, so a raw count replaced it.
- **PR #27:** `savedToKeep` accepts schema 6 up to the current version, names its columns and reads only `setting`, `message` and `chat.kind`. It works on 6 and 7. Its `setting` row is not affected.
- **Device runs:** a phone that ran schema 7 refuses a build that is still at 6 (older #23 or #27 builds). Rebuild those from the new `main`.

## Checked

- **DAO rules:** private chats only; archive unpins; pinning an archived chat does nothing; the peer's message unarchives unless muted, after the duplicate and tombstone checks, in the insert's transaction; sending always unarchives; reactions, READ and acks do not. Saved and Live take no flags.
- **Wipe and delete:** the flags are columns of the chat row and go with it or with the file. Deleting messages keeps them.
- **List cost:** same plan, no extra read per chat. The write is inside the existing transaction, so no extra emission. The open Archived page adds one more subscription to `chats()`.
- **Component tree:** `ArchiveComponent` is in a `ChildSlot` of Chats, with no "open" flag in a store. The selection is in the store as a list selection. The open chat is still derived from the panels in the UI.
- **Back:** one pane: chat, page, selection. Two panes: page, selection; the chat stays (Decompose source).
- **UI:** right is Pin or Unpin, left is Archive, right on the Archived page is Unarchive; the labels match what the store does. Screen-reader actions offer the same, and none on Saved messages. Search finds archived chats. With every chat archived the Archived row replaces "No chats yet". A selected chat that leaves the list is unselected.
- **Ownership:** only `Chat.kt` and `ChatRepository.kt` in `core:domain` are outside the area, and the task approves them.

## Other pull requests

No text conflicts with `main`, #23 or #27; #26 is already in `main`. With `main`, #27 and #23 applied together, everything compiled and the host tests passed. #23 and #27 add no new `ChatRepository` fake.

## Before task 6 (unread counts)

Nothing in this branch blocks it. Three points for its brief:
- `read_up_to` moves only when read receipts are on (`DefaultChatRepository.markRead`), so it cannot tell which messages are unread. The reset needs its own write in `core:data` or `core:database`.
- The count goes next to `unarchiveForPeerMessage` in `insertIncoming`. `unread` is 0 in every existing row, so old messages do not show as unread. A new column would be `7.sqm`.
- A muted archived chat collects unread messages that only the Archived page shows. Decide whether the Archived row should show them.

## What was run

In a temporary worktree (removed), head merged with `main`:
- Host tests, all passed: database 59, data 54, chats 30, tab main 66, chat 112, profile 8, outbox 8, sharedLogic 23.
- `verifySqlDelightMigration`, `checkNoKotlinRandom`, `:core:database:iosSimulatorArm64Test` (8) and `:sharedUI:compileKotlinIosSimulatorArm64`: passed.
- Seven mutations, all caught: index columns changed (only by the verify task), index missing, `muted DEFAULT 1`, peer message ignores muted, archive keeps the pin, `setArchived` on any kind, unarchive before the duplicate check.
- Temporary tests: native migration, swipe, back order, recreation. `EXPLAIN` used desktop SQLite 3.53.
- CI on the PR is green for Android and iOS.

Only read: the screens apart from `ChatRow`, TalkBack and VoiceOver, PR #27's wipe code. Not run: `:androidApp:assembleDebug`, any phone.

Merge after fixes (1).

## Re-check of points 1 and 2 (lead, 2026-12-16): merge

Head `ca3997e1`. Its two new commits change only `ChatRow.kt`, `Chat.sq` and `6.sqm`.

- **Point 1, fixed.** A Compose UI test on the iOS simulator swipes a row, takes it off the list 16, 50, 100, 200 and
  1000 ms after the action and puts it back, in both directions. Old row code: the action ran twice in 4 of 10 cases.
  New code: once in all 10. The test goes to stream A as a patch, for the later PR.
- **Point 2, fixed.** Nothing names `chat_sections` any more. `verifySqlDelightMigration`, the host and iOS simulator tests of
  `core:database` and the host tests of `core:data` pass. 06-storage no longer lists the index.
- Points 3-5 follow in a later PR. The iOS check on GitHub had not finished at the time of this note.

After the merge (2026-12-17): the two later commits, `39529630` (Compose UI test library, iOS tests only) and `ee39ef75` (stream A's own
swipe test), are right. The test fails with the old row code and passes with the new one. The iOS simulator tests of `sharedUI`,
`core:database`, `core:data`, `feature:tab:chats` and `sharedLogic` pass on main `008b04d9` merged with PR 32.
