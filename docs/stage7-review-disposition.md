# Stage 7 review disposition

The three P2 fixes passed Hermes's remote verification and configuration restaging. The reviewed checkpoint has 104 passing Java tests and five passing isolated Paper startup branches, including private MariaDB and the actual TAB/msnChat versions. A later entry-gateway change is a separate verification gate.

| Finding | Change | Regression coverage |
| --- | --- | --- |
| Elimination score changed during results | Completion captures both team scores for the Bukkit sidebar, TAB snapshot and completed round record. | An Ember winner leaves a 1–0 round while an observer stays. The score remains 1–0 and the record includes the deciding elimination. |
| The FFA history ranking could be mistaken for the official result | Both round sidebars display the official winner or draw and label the top three as all-participant K/D counts. Current observers receive the result announcement, and observers joining during results receive the outcome on entry. | A departed leader stays first in the history while an eligible player wins on timeout. The suite also checks a timed draw with shared ranks and the decisive kill in a score-limit win. |
| Ordinary chat repeated the round summary | The staged chat placeholder publishes only the colored role and optional team. | Snapshot checks cover player and observer labels before and after an elimination changes the sidebar rankings. |

Hermes ran the new regressions in the 104-test worker suite with isolated MariaDB: zero failures, errors or skips. The event configuration was restaged, and all five isolated Paper startup branches passed, including TAB/msnChat together. Real-client rendering and multiplayer behavior remain unverified. The staged match and observer boards both consume `%paintball_round_outcome%`.

Keep FFA out of the event rotation until operators add and validate distinct, safe neutral spawns in-world.
