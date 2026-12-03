# Entry gateway review disposition

Cycle 1 addresses the two P2 findings in `paintball-entry-final-review.json`. Hermes verified the final 119-test worker package with isolated MariaDB, zero failures/errors/skips, and all five Paper startup branches. Independent read-only re-review passed with no remaining P1/P2 in scope. The same artifact was installed and its live startup and bytes verified; real-client acceptance remains open.

## P2 — Play permission changes during world transfer

The entry gateway checks the target player's `paintball.play` when entry begins and again on the destination tick before calling lobby admission. Moderator commands retain the ability to select another online player and apply the same target permission checks.

`LifecycleReviewTest.menuEntryRejectsPlayPermissionRevokedDuringWorldTransfer` queues a real lobby menu action from Spawn. The fixture grants permission in Spawn and denies it as soon as teleport moves the player to the Paintball world. It verifies that the deferred callback reports denial and leaves membership, the inventory snapshot, and player inventory untouched.

## P2 — Leave races with a queued lobby menu click

Leave cancels pending entry and invalidates the player's open Paintball menu before checking membership or performing inventory recovery. The menu holder carries the invalidation, and deferred dispatch checks that the same inventory is still open and valid. Leave closes only a Paintball menu owned by the player.

`LifecycleReviewTest.leaveInvalidatesLobbyClickBeforeTheMenuCallbackRuns` clicks the lobby list, calls leave before the deferred click runs, then drains the queue including any callbacks added during the drain. It verifies that the menu closes and the player stays in Spawn with no teleport, membership, snapshot, or inventory change.

The existing 117 Java tests remain in place. The lifecycle fixture models Bukkit's default play permission and inventory view changes on open and close. Both new regressions passed within the final 119-test suite. See `operator-handoff.md` for the installed artifact hash, rollback checkpoints and the remaining client test checklist.
