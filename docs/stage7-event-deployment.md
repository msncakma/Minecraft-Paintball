# Stage 7 event deployment handoff

Hermes owns worker verification and the authorized event-only deployment. The target is `/home/worker/etkinlik`, Paper 1.20.4 build 499, Java 21, tmux socket `zurna-event`, session `etkinlik`, with the existing Java 21 `while true` loop in `/home/worker/etkinlik/start.sh`. Existing event dependencies are TAB 6.1.0, msnChat 1.0.0, PlaceholderAPI 2.12.3, FAWE 2.9.2 and PacketEvents 2.13.0. Use the separately staged official ProtocolLib 5.4.0 JAR. Deployment scope, backup gates and rollback are recorded in [deployment authorization](deployment-authorization.md).

## Prepare a private config bundle

Use a private directory outside the event root. Copy the files listed below from the event's **actual** plugin data directories into the canonical input layout. Copy only the selected ZurnaSMP TAB config and animation files into a separate private style directory from an approved read-only export. Confirm the design and logo names from that export. Stage 3's samples contain no ZurnaSMP header, footer or logo frames.

```text
event-configs/
  Paintball/{config,arenas,lobbies}.yml
  TAB/{config,groups,users,animations}.yml
  msnChat/config.yml
zurnasmp-tab/
  config.yml
  animations.yml
```

The preparer requires Python 3.9+ and `ruamel.yaml` in the operator's tooling environment. From the worker source checkout:

```bash
umask 077
python3 scripts/stage7-prepare.py "$private/event-configs" \
  --style "$private/zurnasmp-tab" --design "$design" --logo "$logo" --backend mariadb
python3 scripts/stage7-prepare.py "$private/event-configs" \
  --style "$private/zurnasmp-tab" --design "$design" --logo "$logo" --backend mariadb \
  --stage "$private/stage7"
```

Select `--backend local` for isolated file-backed checks. A successful stage yields six files under `stage7` with the plugin-relative paths above, excluding `arenas.yml` and `lobbies.yml`, which are validated in place. The output directory must be new. The tool preserves existing YAML values and comments through round-trip parsing where supported. Blank TAB users files become an empty mapping. Compare the six staged files privately against the captured inputs. Record file hashes and the operator's selected style names, never the configuration contents or credentials. Before installing, recompare the six source hashes and the two arena/lobby hashes against the stopped event. Restage from a fresh capture if any changed.

- Paintball sets teammate glow on, hands the sidebar to TAB and chat to msnChat, and selects the explicitly supplied persistence backend. Hermes supplies `PAINTBALL_DB_URL`, `PAINTBALL_DB_USER`, `PAINTBALL_DB_PASSWORD` and `PAINTBALL_DB_TLS` through the private environment described below. Use the dedicated Paintball database and verify persistence readiness. [Persistence and migration](stage4-persistence.md)
- TAB receives the selected header/footer for `Spawn` and `paintball` and the animation definitions those lines reference. Review the selected lines for SMP-specific links, resource-pack glyphs and placeholders unavailable on the event before approving them. TAB name formatting appends the Paintball role/color to existing YAML tab prefixes. Event TAB scoreboard-team management is disabled for the whole event process to avoid a handoff race while Paintball creates or removes teams. This also removes TAB's nametag styling, collision control and team-based sorting outside rounds on the event. Paintball still attaches its team scoreboard without displaying a Bukkit sidebar. TAB's list formatting, header/footer and sidebar stay enabled, and the preparer requires layout and global playerlist to remain off. Existing header/footer designs remain fallback entries. Check existing name-formatting disable conditions and scoreboard toggle preferences on the event clients. [TAB 6.1.0 configuration](https://raw.githubusercontent.com/NEZNAMY/TAB/6.1.0/shared/src/main/resources/config/config.yml)
- The prepended `<papi:paintball_chat_context>` supplies only the colored role and optional team label. Mode, score, official outcome and top-three history remain on the sidebar and round summary, not on every ordinary chat line. Existing player/message components, permissions and sprites stay in the template. An empty context leaves ordinary chat intact. The installed event msnChat JAR was inspected: version 1.0.0-SNAPSHOT, API 1.20. Its PAPI activation and isolated startup alongside TAB 6.1.0 were verified; actual client chat rendering still needs acceptance.
- The dedicated event preparer owns the entire TAB `scoreboard.scoreboards` list. It generates observer, match, idle and welcome boards in that order, independent of inherited board IDs. The unconditional Turkish welcome board appears on fresh joins, after leaving Paintball and while Paintball membership or round placeholders are unresolved. It shows the menu commands and modes without economy, shard or survival stats.
- An idle lobby sidebar shows the selected mode and roster. Match and observer boards use Ember/Ice survivors for elimination, team kills and the limit for TDM, and individual ranking plus the kill limit in FFA. K/D rows use the round's kill/death counts and ordering and shared ranks for ties, as in the end-of-round chat. Session and career rankings are separate views. The published presentation snapshot refreshes every five ticks. TAB and chat may display adjacent snapshots during a transition because they refresh independently.

Run the focused scoreboard regression from the worker checkout in the preparer's Python environment.

```bash
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s tests -p 'test_stage7_scoreboard_fallback.py'
```

## Event launcher

Provision `$HOME/.config/zurna-paintball.env` privately for the unprivileged `worker` account as a canonical, worker-owned regular file with mode `600` and no symlink. Use trusted shell assignments for `PAINTBALL_DB_URL`, `PAINTBALL_DB_USER`, `PAINTBALL_DB_PASSWORD` and `PAINTBALL_DB_TLS`. Set the URL to `jdbc:mariadb://10.10.0.2:3306/paintball` and TLS to `disable` because the verified WireGuard path from `10.10.0.3` to `10.10.0.2` encrypts the transport.

During the approved event window, Hermes backs up the original launcher and any previous wrapper, then installs `scripts/event-launch.sh` as executable at `/home/worker/etkinlik/event-launch.sh`. The wrapper validates the account, canonical event root and private file, exports the DB settings, and replaces itself with `bash ./start.sh` from the event root. The original Java 21 loop stays in `start.sh`.

## Worker verification, stop, install and rollback

1. Build and test this revision on the worker with `mvn -B -o clean package` in the source checkout. Use the packaged JAR and isolated fixture to rerun the four [Stage 6 branches](stage6-paper-smoke.md). Add an isolated launch with the staged presentation settings and the event plugin versions, their supporting files, and isolated DB settings. Keep the original event data and database out of destructive smoke fixtures. The reported 100 tests and four Paper branches cover the preceding revision.
2. On the event host, use `tmux -L zurna-event list-panes -t '=etkinlik' -F '#{pane_id} #{pane_pid} #{pane_current_path}'`. Verify one intended pane, inspect its process tree and verify the launcher PID, Paper PID, working directory, Java 21 and actual launch command without printing environment variables. Record how to reproduce the original launcher and private environment. The loop will respawn Paper after a normal console stop unless its launcher is held.
3. During the approved window, drain the event, verify the exact parent shell and its Paper descendant, then hold only the verified loop shell using `kill -STOP "$launcher_pid"`. Confirm the shell is stopped and Paper still accepts console input. Send `tmux -L zurna-event send-keys -t "$event_pane" -l stop` followed by `tmux -L zurna-event send-keys -t "$event_pane" Enter`. Verify world saves and graceful shutdown in the log, the Paper PID gone, and no replacement event JVM. Keep the loop held until the old launcher is retired. If the process tree differs or Paper fails to stop, halt the procedure and resolve that before taking a backup.
4. While stopped, create a dated private rollback bundle of both loaded worlds including `playerdata`, the changed configs and JARs, plugin data including recovery/journal files, arena/lobby records, schematics, and the event launcher. Capture a consistent event Paintball DB backup or confirmed clean initial state. Confirm archive contents with `tar -tf "$rollback_archive"` and verify from the manifest directory with `sha256sum -c SHA256SUMS`. Record the original restore paths. Compare the event file hashes with the staging inputs. Verify schematic files resolve under `schematics-folder` (FAWE default `plugins/FastAsyncWorldEdit/schematics`).
5. Install the event wrapper, six reviewed configuration files, tested Paintball JAR and staged ProtocolLib 5.4.0 into the confirmed event paths as the event account. Preserve ownership and expected file access and keep one JAR per plugin. After rechecking the stopped launcher PID and that it has no remaining descendants, retire it with `kill -KILL "$launcher_pid"`. Verify the old tmux session exited before recreating it. Recreate the session with `tmux -L zurna-event new-session -d -s etkinlik -c /home/worker/etkinlik /home/worker/etkinlik/event-launch.sh`. Keep secret values out of tmux arguments and shell history. Use a full process start for all changes.
6. Check `logs/latest.log` privately for Paper build 499, expected plugin enable/version records, `Loaded 6 arenas`, `Loaded 1 lobbies`, `PlaceholderAPI için Paintball alanları eklendi.`, `Takım arkadaşı parlaması etkin (ProtocolLib 5.4.0).`, and `Done`. Confirm msnChat's PAPI activation, TAB's configuration and resolved placeholders, absence of plugin/arena/packet errors, and actual persistence readiness. `Paintball istatistik deposu: mariadb` only identifies the requested backend. Use `/papi parse me %paintball_stats_status%` and expect `synced` after the online player cache warms, and confirm the schema version on the dedicated event database using Hermes's private DB tooling. Check `/pb list arenas` and `/pb list lobbies` against the recorded event names, plus `/pb arena list-spawns <arena>` for each of the six maps.
7. On a failed gate, hold the new loop and stop Paper as above. Preserve post-install writes separately, then restore the recorded previous artifacts and stopped world/plugin/DB state as appropriate to the failure. Review schema compatibility and avoid discarding legitimate new results. Start the original `./start.sh` once with the recorded prior settings using `tmux -L zurna-event new-session -d -s etkinlik -c /home/worker/etkinlik ./start.sh`, then recheck the previous baseline. Follow the existing two-failure limit. No reload commands and no changes to SMP, authentication, the separate lobby server or proxy.

## Arena setup and one client acceptance session

The preparer reports recorded team and neutral spawn counts. Distinct, safe blocks and usable schematic placement require in-world checks. Review **Lobi yönetimi → Paintball → Arena rotasyonu** for neutral counts. In the linked arena's actual world, stand on a verified clear spawn block inside the playable area and use `/pb arena add-spawn <arena> neutral`. Inspect with `/pb arena list-spawns <arena>`; correct mistakes with `/pb arena remove-spawn <arena> neutral <index>`. Configure at least one separate safe neutral block per intended FFA player on every eligible map. Confirm each map also has capacity for each intended team roster, including three safe starts per side for fixed 3v3, and no shared spawn conflict. Verify actual round starts, map reset and spawn safety before scheduling the mode.

Use an isolated event rehearsal with six players for 3v3 and a spare observer, then do the approved event checks with the same scenarios:

- Open `/pb menu help`, player and admin menus, kits and Arena rotasyonu. Check Turkish text, permissions and one idle Paintball board. Verify real list prefixes, selected logo animation, header and footer in both event worlds. Confirm ordinary chat still uses the existing format.
- Play 1v1 elimination, 2v2 TDM and 3v3 team play. Confirm fixed-size gates, elimination survivor counts, TDM score increments and respawn, scoreboard/chat agreement and scoreboard transitions. Check the teammate nametag and outline through cover, hidden enemy nametag and lack of enemy outline, and observer views from separate clients.
- Run an FFA round on a validated map. Verify separate neutral spawns, no teammate glow or team name, individual kills, respawns, score-limit completion and rankings. In a multi-round session with spare roster capacity, join mid-round, verify observer privacy in entity view and TAB, then verify promotion and kit/inventory handoff at the next eligible round. Exercise disconnect/rejoin and leave while observing.
- Finish the session and check top three and tie ranks against the end-of-round chat, `/pb stats` and session/career rankings as applicable. Check inventory, armor, game mode and prior visibility after leave or cleanup. Confirm the dedicated statistics store recorded the rounds and session once. Preserve the real-client results and any failures in Hermes's handoff.

The 104-test Stage 7 checkpoint passed all five isolated Paper startup branches, including private MariaDB and TAB/msnChat, and was installed on the authorized event target. The event loaded six arenas and one lobby. These results establish startup and automated regression coverage, not real-client acceptance. Any later entry-gateway patch needs its own worker and startup verification before installation.
