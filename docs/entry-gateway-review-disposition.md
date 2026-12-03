# Entry gateway review disposition

Cycle 1 addresses the two P2 findings in `paintball-entry-final-review.json`. Hermes verified the final 119-test worker package with isolated MariaDB, zero failures/errors/skips, and all five Paper startup branches. Independent read-only re-review passed with no remaining P1/P2 in scope. The same artifact was installed and its live startup and bytes verified; real-client acceptance remains open.

## P2 — Play permission changes during world transfer

The entry gateway checks the target player's `paintball.play` when entry begins and again on the destination tick before calling lobby admission. Moderator commands retain the ability to select another online player and apply the same target permission checks.

`LifecycleReviewTest.menuEntryRejectsPlayPermissionRevokedDuringWorldTransfer` queues a real lobby menu action from Spawn. The fixture grants permission in Spawn and denies it as soon as teleport moves the player to the Paintball world. It verifies that the deferred callback reports denial and leaves membership, the inventory snapshot, and player inventory untouched.

## P2 — Leave races with a queued lobby menu click

Leave cancels pending entry and invalidates the player's open Paintball menu before checking membership or performing inventory recovery. The menu holder carries the invalidation, and deferred dispatch checks that the same inventory is still open and valid. Leave closes only a Paintball menu owned by the player.

`LifecycleReviewTest.leaveInvalidatesLobbyClickBeforeTheMenuCallbackRuns` clicks the lobby list, calls leave before the deferred click runs, then drains the queue including any callbacks added during the drain. It verifies that the menu closes and the player stays in Spawn with no teleport, membership, snapshot, or inventory change.

The existing 117 Java tests remain in place. The lifecycle fixture models Bukkit's default play permission and inventory view changes on open and close. Both new regressions passed within the final 119-test suite. See `operator-handoff.md` for the installed artifact hash, rollback checkpoints and the remaining client test checklist.

## Menu compass follow-up

The optional event compass checks the pending-entry token, lobby membership and departure, and pending inventory recovery before issuance. Inventory snapshots exclude the marked item, and recovery discards marked copies from older snapshots. Return reconciliation runs on the next tick after the restore call and departure cleanup, so it sees the returned player inventory.

The separate inventory cleanup flag defaults to false. Skipping cleanup at join leaves subsequent reconciliation limited to marked compass copies and issuance in a vacant fifth hotbar slot.

- **High — Recovery before join cleanup.** A successful `ItemUtil` restore records a receipt with a weak key for the exact `Player` object. Join cleanup checks that receipt along with pending backup and active restore state. `MenuCompassTest` exercises real recovery before and after the compass join callback, checks that recovered items survive, and checks that the same UUID can receive normal cleanup on a fresh connection.
- **Medium — Cleanup world scope.** The cleanup world name must be exactly `Spawn`. The regression covers both `paintball` and lowercase `spawn` in the compass allowlist and verifies that each world gets compass issuance without inventory cleanup.
- **Low — Compass ownership.** Ownership requires `minecraftpaintball:menu_compass` with byte value `1`. The regression preserves normal compasses and checks the correct key with values `0` and `2`, plus the wrong namespace with value `1`. Transfer checks cover creative cursor placement, cursor and slot drops, and double-click collection.

Implementation and regression tests are ready for Hermes's focused and full worker runs and independent re-review.
