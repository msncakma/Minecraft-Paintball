# Stage 8 neutral spawn proposals

Run on `tbsisik` as the worker account, with a private copy of the actual six-arena `arenas.yml`. The script reads individual `.schem` files from `/home/worker/etkinlik/plugins/WorldEdit/schematics` or an approved private copy inside the workspace. If event configuration resolves schematics elsewhere, Hermes should use an approved copy of the exact files referenced by that configuration. Compare input hashes with the reviewed event inputs.

## Paste coordinates

`PbArena.fromYml` reads the configured paste position as integer world block coordinates. `LocationUtil.cleanSpawn` centers X/Z and floors Y. `SchemUtil.pasteClipboard` targets the same block coordinates through `createPaste(...).to(...)`. Its backup code explicitly computes the pasted minimum as `target + clipboardMinimum - clipboardOrigin`. There is no rotation or mirroring in that path. A stored spawn's X/Y/Z are absolute world block coordinates, with Y denoting the feet block. [PbArena](../src/main/java/me/gorgeousone/paintball/arena/PbArena.java), [SchemUtil](../src/main/java/me/gorgeousone/paintball/util/SchemUtil.java), [ConfigUtil](../src/main/java/me/gorgeousone/paintball/util/ConfigUtil.java), [LocationUtil](../src/main/java/me/gorgeousone/paintball/util/LocationUtil.java).

- Sponge v2 uses a named `Schematic` compound and flat `Palette`/`BlockData`. WorldEdit 7.2.9 takes clipboard minimum from `Offset` and origin from `minimum - Metadata.WEOffset{X,Y,Z}`. The parser accepts the complete legacy triplet, checks a redundant `Metadata.WorldEdit.Offset` for agreement when present, and only accepts an absent triplet when `Offset` is zero. A nonzero plain v2 `Offset` is ambiguous across the specification and readers. [Sponge v2](https://github.com/SpongePowered/Schematic-Specification/blob/master/versions/schematic-2.md), [WorldEdit 7.2.9 reader](https://github.com/EngineHub/WorldEdit/blob/7.2.9/worldedit-core/src/main/java/com/sk89q/worldedit/extent/clipboard/io/SpongeSchematicReader.java).
- Sponge v3 uses an unnamed root containing `Schematic`, with `Blocks.Palette` and `Blocks.Data`. Its clipboard minimum is `Offset + origin`, with origin drawn from `Metadata.WorldEdit.Origin` or zero. The pasted minimum is therefore `target + Offset`. Both formats index cells with X fastest, then Z, then Y. [Sponge v3](https://github.com/SpongePowered/Schematic-Specification/blob/master/versions/schematic-3.md), [WorldEdit v3 reader](https://github.com/EngineHub/WorldEdit/blob/version/7.4.x/worldedit-core/src/main/java/com/sk89q/worldedit/extent/clipboard/io/sponge/SpongeSchematicV3Reader.java).

The repo compiles against WorldEdit 7.2.9 and the Stage 7 event notes identify FAWE 2.9.2. The worker JAR and actual schematics were unavailable during authoring. Before passing `--verified-reader-transform`, Hermes must confirm from the installed reader's source or bytecode that the format detection, index order and minimum/origin math match the rules above for the input formats in use. A reader mismatch or missing evidence blocks the worker run. This can be checked offline. [Stage 7 event notes](stage7-event-deployment.md).

## Selection and review

The tool checks original team markers against the same geometry rules as proposed points. Each spawn requires a level 3×3 patch with two recognized air blocks over an exact allowlisted full block in every column. Beds, liquids, waterlogged states, magma, partial blocks, out-of-bounds cells and unknown states provide no valid support or clearance. A team's marker can fail without losing or changing the original config value. The search starts only from validated anchors and stays between the lowest and highest validated anchor feet Y. It visits cardinally connected standing cells, with one-block changes in elevation allowed only with extra jump clearance. It uses the largest component reached from both teams and excludes exact team marker cells from neutral selection.

The first candidate is the one farthest horizontally from the first sorted Ember anchor in that component. Subsequent candidates maximize their minimum horizontal distance from the chosen set. Coordinate order breaks ties. The greedy result is capped at eight and requires pairwise horizontal separation of at least 12 blocks. At least two are required before adding `spawns.neutral`. The tool preserves populated neutral lists. A report capacity of zero means this run staged zero new spawns for the arena. The separated candidates in a rejected arena are diagnostic only.

The parser rejects unrecognized layout or offset fields, nonempty entity or block-entity lists, biome payloads, malformed or truncated NBT and VarInts, repeated palette IDs, invalid bounds, and inputs exceeding its size or search limits. The coordinate checks use standard Paper 1.20.4 Overworld build bounds. The CLI reads inputs and creates a fresh mode-0700 output directory with mode-0600 `arenas.yml` and `report.json` inside the private workspace. Exit 0 means all six arenas received proposals, 2 means a staged pair exists with at least one arena receiving none, and 1 means setup failed. Read the report alongside the staged YAML. A missing report means the staged pair is incomplete.

The report describes schematic geometry and the capacity of this run. PbArena pastes with `ignoreAirBlocks(true)`, so schematic air can leave pre-existing blocks untouched. Hermes must validate the destination after paste, including actual headroom, floors, world bounds and the play area, before applying the staged file. Fairness and client behavior require independent review.

## Worker invocation

Use an existing private workspace at `/home/worker/stage8-private` with mode 0700 and an owner-only `arenas.yml` copied there. Hermes provisions Python 3.10+ and `nbtlib==2.0.4` with its NumPy dependency, plus `ruamel.yaml==0.18.16`, in worker tooling. The proposal command is offline. From the repo root on the worker, with that environment active and after verifying the reader transform, run:

```bash
python3 -B -m unittest discover -s tests -p 'test_stage8_neutral_spawns.py' -v
python3 -B scripts/stage8-neutral-spawns.py \
  --workspace /home/worker/stage8-private \
  --arenas /home/worker/stage8-private/arenas.yml \
  --schematics /home/worker/etkinlik/plugins/WorldEdit/schematics \
  --output proposal-01 \
  --verified-reader-transform
```
