# Stage 6 packaged Paper smoke

The dedicated worker uses Python 3.11+ and JDK 21 at `/usr/lib/jvm/java-21-openjdk-amd64`. Its SSH alias is `ai-worker` and its kernel hostname is `tbsisik`. Run with the unprivileged worker account, the staged source checkout, and the Hermes-verified packaged JAR. The command assumes acceptance of the Minecraft EULA for the disposable instances.

The worker-owned `~/workspace` must be a canonical directory without symlinks. Its shared mode `0775` is supported. The dedicated `~/workspace/paintball-nightly-stage6` base, each fresh run, and the optional Stage 6 `fixtures` input directory when used must be worker-owned with mode `0700`.

The harness stages the checked-in arena and lobby YAML and generates `smoke.schem` under the fresh worker run's seed directory. The Sponge v2 schematic contains 121 stone blocks with inclusive clipboard bounds `(0, 0, 0)` through `(10, 0, 10)`, origin `(0, 0, 0)`, and no entities or block entities. The configured paste at `(0, 80, 0)` puts the platform beneath both team spawns and the lobby spawn at Y=81. [WorldEdit 7.2.9 Sponge reader](https://github.com/EngineHub/WorldEdit/blob/7.2.9/worldedit-core/src/main/java/com/sk89q/worldedit/extent/clipboard/io/SpongeSchematicReader.java)

Point `--jar` at the actual verified artifact if Hermes staged it elsewhere. Hermes stages the official GitHub 5.4.0 release asset as `ProtocolLib.jar`. Pass its canonical path via the required `--protocol-jar` argument. The harness validates the root `plugin.yml` name and version, relocated Byte Buddy class `com/comphenix/net/bytebuddy/dynamic/scaffold/subclass/ConstructorStrategy.class`, and the published SHA-256 before launching any branch. The Maven compile artifact failed on the worker with `ClassNotFoundException` for `net.bytebuddy.dynamic.scaffold.subclass.ConstructorStrategy`. [ProtocolLib 5.4.0 release assets](https://github.com/dmulloy2/ProtocolLib/releases/expanded_assets/5.4.0)

To use existing clean-room map fixtures, pass the reviewed donor `arenas.yml`, `lobbies.yml`, and each referenced schematic via explicit paths. Set `--world-name` to the overworld referenced in the two configs and give the independently expected positive counts. Use `--region-dir /absolute/path/to/fixture-world/region` when the smoke needs existing synthetic terrain. The harness stages only the named fixture YAML files, the named schematics, and optional `r.*.mca` and `c.*.mcc` terrain files from that directory. Review the files before selection, including schematic basenames and block entity data in optional terrain. The fixture YAML should reference only the named fixture world and schematic basenames.

Paper bootstrap input is limited to `paper.jar`, JAR files under `libraries/` and `versions/`, and `cache/mojang_1.20.4.jar` when available. The only plugins copied from the donor are FAWE 2.9.2 and PlaceholderAPI 2.12.3. The donor stays read-only. Each branch has fresh Paper and plugin configs, an offline identity store with an empty enforced whitelist, and a listener at `127.0.0.1` on the selected port. The harness generates the service settings, leaving player data, production credentials, LuckPerms, shared DB settings, and proxy configuration outside the run. The loopback restriction applies to inbound player traffic. Paper and its dependencies can still attempt outbound bootstrap or service requests.

Each run prints the path to its `summary.json`. The report records the SHA-256 of the staged source JAR, branch outcomes and assertions, and links to the corresponding console log paths. A nonzero exit indicates a failed or incomplete matrix. The smoke requires Paper 1.20.4, the loopback bind, Paintball's enable and end-of-enable PlaceholderAPI registration, the exact counts, the backend selected for that branch, and shutdown completion. With glow off, both glow-specific messages must be absent. With glow on and ProtocolLib absent, Paintball must emit the exact dependency warning and finish enable. With glow on and ProtocolLib 5.4.0 present, the ProtocolLib enable log and Paintball's exact activation log must appear. Any severe/error/fatal server log, fixture load error, or forced shutdown fails the branch. The verifier recognizes both console `[HH:MM:SS LEVEL]:` and file-log `[thread/LEVEL]:` records. Paintball must log its disable after the INFO-level `Stopping server` record. An early disable of either plugin fails the branch. The default startup deadline is four minutes. The harness sends `stop` over the server child's stdin and escalates only against that child after the shutdown deadline.

These are packaged server startup and shutdown checks. Arena registration checks that the schematic file exists. Decoding and pasting the schematic, client rendering, packet delivery, match play, and persistence of match results require separate coverage.

## Local verifier checks

From the checkout root, these Python checks use fixture strings and temporary ZIP files.

```bash
PYTHONPYCACHEPREFIX=/tmp/paintball-stage6-pycache python3 -m py_compile scripts/stage6-paper-smoke.py
PYTHONDONTWRITEBYTECODE=1 PYTHONPATH=scripts python3 -m unittest -v stage6-paper-smoke
```

## Private MariaDB variant

Hermes passes `--mariadb-tools` to run a fourth branch, with glow disabled and no ProtocolLib in that branch. The flag points to the extracted Stage 4 MariaDB tools, which the harness uses read-only. Omitting the flag keeps the three local branches and records MariaDB as `not_run`. An explicit path with missing tools fails the MariaDB branch.

The harness initializes a fresh data directory with `mariadb-install-db --no-defaults` as the unprivileged worker. The data directory, Unix socket, PID file, logs, home, temp, and cache are within the private Stage 6 run. The fixture listens at `127.0.0.1:34647`, separate from Paper on `34646` and the Stage 4 database on `34641`. The harness checks the socket's `@@datadir`, `@@port`, and `@@bind_address` before creating the empty `pb` schema and a random application account restricted to `127.0.0.1`. Its privileges are `SELECT, INSERT, CREATE, DROP, CREATE VIEW` on `pb.*`. The Stage 4 database and system MariaDB services are outside this run. [Stage 4 persistence](stage4-persistence.md)

The fourth Paper branch sets `persistence.backend: mariadb` and receives the JDBC URL, random username and password, and loopback TLS setting through its child environment. The cleartext password is supplied only to Paper. The socket client receives the account provisioning SQL and password verifier over stdin. Credentials are excluded from command arguments and reports, and MariaDB query logging is disabled.

After Paper reports `Done`, the harness allows up to 30 seconds for the packaged JDBC driver and Hikari pool to initialize the schema. The private socket must return `1` for `SELECT MAX(version) FROM pb_schema` and `0` for `SELECT COUNT(*) FROM pb_round_results`. The Paper log must also contain `Paintball istatistik deposu: mariadb`. The report records the two schema assertions and the fixture identity and shutdown outcomes. Paper stops first. The harness requests MariaDB shutdown over the verified socket and reports failure if it must terminate or kill the daemon it started. Initialization, startup, SQL probes, and shutdown each have bounded deadlines.

## Worker command

Hermes runs this on the dedicated worker as the unprivileged account, using the same Python environment that produced the private Stage 7 bundle.

```bash
cd "$HOME/workspace/paintball-nightly-stage4/source" &&
PAINTBALL_STAGE6_WORKER_HOST=tbsisik python3 scripts/stage6-paper-smoke.py \
  --java-home /usr/lib/jvm/java-21-openjdk-amd64 \
  --jar "$HOME/workspace/paintball-nightly-stage4/source/target/Minecraft-Paintball-1.3.3.jar" \
  --protocol-jar "$HOME/workspace/paintball-nightly-stage6/ProtocolLib.jar" \
  --mariadb-tools "$HOME/workspace/paintball-nightly-stage4/db-tools/usr" \
  --donor "$HOME/workspace/zurna-paintball-dev/paper-smoke-1v0accj_" \
  --presentation-stage "$HOME/workspace/paintball-nightly-stage7/staged-configs" \
  --event-plugin-dir /home/worker/etkinlik/plugins \
  --synthetic-fixture --world-name smoke_world --arena-count 1 --lobby-count 1 --port 34646
```

## Isolated presentation branch

The two presentation flags are optional and must be supplied together. With both flags and `--mariadb-tools`, the matrix runs five branches. The presentation branch starts from its own fresh copy of the Stage 6 seed, with the same arena and lobby fixtures and `smoke-schematics` path. For Paintball, it takes the presentation settings from the normalized `Paintball/config.yml` in the Stage 7 bundle and forces the local backend.

The harness reads only the exact `TAB v6.1.0.jar` and `msnChat-1.0.0-SNAPSHOT.jar` from the pinned event plugin directory. It checks both JARs' metadata, including msnChat API version `1.20`. The branch uses the staged Paintball JAR, donor FAWE and PlaceholderAPI 2.12.3, and the verified ProtocolLib 5.4.0 JAR.

The additional config inputs are TAB's `config.yml`, `groups.yml`, `users.yml`, and `animations.yml` and msnChat's `config.yml`, all from the private Stage 7 bundle. The fixture disables TAB MySQL, proxy support, and the global player list, replacing those sections with disabled settings so connection details and credentials are dropped. msnChat receives its supported presentation settings. The event directory supplies no world files, player data, or plugin configs. After shutdown, the harness compares the source hashes of the six YAML inputs and the plugin JARs used by the branch. Any change or unreadable input fails the presentation result. [TAB 6.1.0 configuration](https://github.com/NEZNAMY/TAB/blob/6.1.0/shared/src/main/resources/config/config.yml)

The presentation branch checks for plugin enables before Paper reports ready, including TAB and msnChat's completion messages, Paintball's placeholder registration, and msnChat's PlaceholderAPI activation. Early disables, severe errors, or TAB config parse errors fail the branch. These checks cover server startup and shutdown. Client rendering remains separate coverage. [TAB 6.1.0 startup code](https://github.com/NEZNAMY/TAB/blob/6.1.0/shared/src/main/java/me/neznamy/tab/shared/TAB.java)
