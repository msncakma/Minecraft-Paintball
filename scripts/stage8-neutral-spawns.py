#!/usr/bin/env python3
"""Propose neutral Paintball spawns from private inputs on the event worker."""

import argparse
from collections import deque
from hashlib import sha256
import io
import json
import os
from pathlib import Path
import re
import socket
import stat
import struct
import sys
import zlib

WORKER_HOME = Path("/home/worker")
EVENT = WORKER_HOME / "etkinlik"
LIVE_SCHEMATICS = EVENT / "plugins/WorldEdit/schematics"
MAX_INPUT = 32 * 1024 * 1024
MAX_VOLUME = 12_000_000
MAX_REACHABLE = 500_000
SEPARATION = 12
LIMIT = 8
TEAMS = ("ember", "ice")
AIR = {"minecraft:air", "minecraft:cave_air", "minecraft:void_air"}
# Exact states only. Omit falling blocks, ice, partial blocks, and all
# stateful blocks, even ones which have solid variants.
SOLID = {"minecraft:" + name for name in (
    "stone", "cobblestone", "mossy_cobblestone", "smooth_stone",
    "granite", "diorite", "andesite", "polished_granite", "polished_diorite",
    "polished_andesite", "stone_bricks", "mossy_stone_bricks",
    "cracked_stone_bricks", "chiseled_stone_bricks", "bricks", "bedrock",
    "dirt", "coarse_dirt", "grass_block[snowy=false]", "sandstone",
    "smooth_sandstone", "red_sandstone", "deepslate", "cobbled_deepslate",
    "polished_deepslate", "deepslate_bricks", "deepslate_tiles", "tuff",
    "obsidian", "crying_obsidian", "quartz_block", "smooth_quartz",
    "oak_planks", "spruce_planks", "birch_planks", "jungle_planks",
    "acacia_planks", "dark_oak_planks", "mangrove_planks", "cherry_planks",
    "terracotta", "glass", "prismarine", "prismarine_bricks", "dark_prismarine",
)}
SOLID.update("minecraft:" + color + "_" + material
             for color in ("white", "orange", "magenta", "light_blue", "yellow",
                           "lime", "pink", "gray", "light_gray", "cyan", "purple",
                           "blue", "brown", "green", "red", "black")
             for material in ("concrete", "terracotta", "wool"))
STATE = re.compile(r"[a-z0-9_.-]+:[a-z0-9_./-]+(?:\[[a-z0-9_=-]+(?:,[a-z0-9_=-]+)*\])?")
CARDINAL = ((-1, 0), (0, -1), (0, 1), (1, 0))


class Rejected(ValueError):
    pass


def require(condition, message):
    if not condition:
        raise Rejected(message)


def tag(mapping, key, kind):
    value = mapping.get(key)
    require(isinstance(value, kind), f"Missing or invalid NBT tag {key}")
    return value


def keys(mapping, allowed):
    extra = set(mapping) - set(allowed.split())
    require(not extra, f"Unsupported NBT fields: {', '.join(sorted(extra))}")


def decode_blocks(data, palette, volume):
    """Decode exactly volume canonical, nonnegative signed-int VarInts."""
    blocks = bytearray()
    value = shift = 0
    for byte in data:
        payload = byte & 127
        require(shift < 28 or (payload <= 7 and byte < 128), "VarInt overflow")
        value |= payload << shift
        if byte & 128:
            shift += 7
            continue
        require(not shift or payload != 0, "Overlong VarInt")
        require(value in palette, "Unknown palette ID in block data")
        require(len(blocks) < volume, "Extra block data")
        blocks.append(palette[value])
        value = shift = 0
    require(shift == 0, "Truncated VarInt")
    require(len(blocks) == volume, "Truncated block data")
    return blocks


def decode_palette(palette, int_tag):
    result = {}
    for state, index in palette.items():
        require(STATE.fullmatch(state), "Malformed palette block state")
        require(isinstance(index, int_tag) and index >= 0, "Invalid palette ID")
        require(index not in result, "Palette ID collision")
        result[int(index)] = 1 if state in AIR else 2 if state in SOLID else 0
    require(result, "Empty block palette")
    return result


def check_nbt_envelope(payload):
    """Bound standard big-endian NBT lengths before nbtlib builds objects."""
    source = io.BytesIO(payload)
    budget = 75_000
    fixed_sizes = (0, 1, 2, 4, 8, 4, 8)

    def take(size):
        require(0 <= size <= len(payload) - source.tell(), "Truncated NBT or invalid length")
        return source.read(size)

    def skip_string():
        take(struct.unpack(">H", take(2))[0])

    def visit(kind, depth):
        nonlocal budget
        budget -= 1
        require(budget >= 0 and depth <= 32 and 1 <= kind <= 12, "Unsafe NBT structure")
        if kind <= 6:
            take(fixed_sizes[kind])
        elif kind in (7, 11, 12):
            count = struct.unpack(">i", take(4))[0]
            take(count * {7: 1, 11: 4, 12: 8}[kind])
        elif kind == 8:
            skip_string()
        elif kind == 9:
            subtype, count = struct.unpack(">Bi", take(5))
            require(0 <= count <= budget and 0 <= subtype <= 12 and (subtype or not count),
                    "Unsafe NBT list")
            for _ in range(count):
                visit(subtype, depth + 1)
        else:
            while child := take(1)[0]:
                skip_string()
                visit(child, depth + 1)

    require(take(1) == b"\x0a", "Expected an NBT root compound")
    skip_string()
    visit(10, 0)
    require(source.tell() == len(payload), "Trailing NBT data")


def read_schematic(raw, paste):
    import nbtlib as nbt

    inflater = zlib.decompressobj(wbits=31)  # Exactly one gzip member.
    payload = inflater.decompress(raw, MAX_INPUT + 1)
    require(len(payload) <= MAX_INPUT, "Expanded schematic exceeds input limit")
    require(inflater.eof and not inflater.unused_data, "Truncated gzip or trailing data")
    check_nbt_envelope(payload)
    root = nbt.File.parse(io.BytesIO(payload))
    canonical = io.BytesIO()
    root.write(canonical)
    require(canonical.getvalue() == payload, "Duplicate or noncanonical NBT")
    return schematic_geometry(root, paste, nbt)


def schematic_geometry(root, paste, nbt):
    version3 = root.root_name == "" and set(root) == {"Schematic"}
    require(version3 or root.root_name == "Schematic", "Unsupported schematic root")
    schema = tag(root, "Schematic", nbt.Compound) if version3 else root
    version = int(tag(schema, "Version", nbt.Int))
    require(version == (3 if version3 else 2), "Unsupported schematic version/root pair")
    data_version = int(tag(schema, "DataVersion", nbt.Int))
    require(0 < data_version <= 3700, "Unsupported DataVersion for Paper 1.20.4")
    dimensions = tuple(int(tag(schema, axis, nbt.Short))
                       for axis in ("Width", "Height", "Length"))
    width, height, length = dimensions
    volume = width * height * length
    require(min(dimensions) > 0 and volume <= MAX_VOLUME, "Unsafe schematic dimensions")

    def vector(mapping, name):
        values = tag(mapping, name, nbt.IntArray)
        require(len(values) == 3, f"Invalid {name} vector length")
        return tuple(int(value) for value in values)

    offset = vector(schema, "Offset")
    metadata = tag(schema, "Metadata", nbt.Compound) if "Metadata" in schema else {}
    common = "Version DataVersion Width Height Length Offset Metadata Entities"
    metadata_common = "Name Author Date RequiredMods WorldEdit"
    if version3:
        keys(schema, common + " Blocks")
        keys(metadata, metadata_common)
        container = tag(schema, "Blocks", nbt.Compound)
        keys(container, "Palette Data BlockEntities")
        data_key = "Data"
        worldedit = tag(metadata, "WorldEdit", nbt.Compound) if "WorldEdit" in metadata else {}
        keys(worldedit, "Origin Version EditingPlatform Platforms")
        origin = vector(worldedit, "Origin") if "Origin" in worldedit else (0, 0, 0)
        minimum = tuple(a + b for a, b in zip(offset, origin))
    else:
        keys(schema, common + " Palette PaletteMax BlockData BlockEntities TileEntities")
        keys(metadata, metadata_common + " WEOffsetX WEOffsetY WEOffsetZ")
        container, data_key = schema, "BlockData"
        legacy = ("WEOffsetX", "WEOffsetY", "WEOffsetZ")
        if any(axis in metadata for axis in legacy):
            relative = tuple(int(tag(metadata, axis, nbt.Int)) for axis in legacy)
        else:
            require(offset == (0, 0, 0), "Nonzero v2 Offset without WorldEdit origin metadata")
            relative = (0, 0, 0)
        if "WorldEdit" in metadata:
            worldedit = tag(metadata, "WorldEdit", nbt.Compound)
            keys(worldedit, "Offset Version EditingPlatform Platforms")
            if "Offset" in worldedit:
                require(vector(worldedit, "Offset") == relative, "Conflicting v2 offsets")
        minimum = offset
        origin = tuple(a - b for a, b in zip(minimum, relative))

    if "RequiredMods" in metadata:
        require(len(tag(metadata, "RequiredMods", nbt.List)) == 0, "Schematic requires mods")
    for parent, entity_keys in ((schema, ("Entities",)),
                                (container, ("BlockEntities", "TileEntities"))):
        for name in entity_keys:
            if name in parent:
                require(len(tag(parent, name, nbt.List)) == 0, f"Unsupported nonempty {name}")

    require(all(-(2**31) <= coord <= 2**31 - 1
                for coords in (origin, minimum, tuple(a + b - 1 for a, b in zip(minimum, dimensions)))
                for coord in coords), "Clipboard coordinates overflow")
    world_min = tuple(p + m - o for p, m, o in zip(paste, minimum, origin))
    world_max = tuple(a + b - 1 for a, b in zip(world_min, dimensions))
    require(all(-29_999_984 <= bounds[i] < 29_999_984
                for bounds in (world_min, world_max) for i in (0, 2))
            and -64 <= world_min[1] <= world_max[1] <= 319,
            "Paste exceeds supported Paper 1.20.4 Overworld coordinates")
    palette = decode_palette(tag(container, "Palette", nbt.Compound), nbt.Int)
    if "PaletteMax" in schema:
        require(tag(schema, "PaletteMax", nbt.Int) == len(palette), "PaletteMax mismatch")
    data = tag(container, data_key, nbt.ByteArray).tobytes()
    blocks = decode_blocks(data, palette, volume)
    return Geometry(dimensions, world_min, blocks), {
        "version": version, "data_version": data_version, "dimensions": dimensions,
        "clipboard_min": minimum, "clipboard_origin": origin,
        "world_min": world_min, "world_max": world_max, "paste_target": paste,
    }


class Geometry:
    def __init__(self, dimensions, minimum, blocks):
        self.width, self.height, self.length = dimensions
        self.minimum = minimum
        self.blocks = blocks

    def local(self, world):
        return tuple(a - b for a, b in zip(world, self.minimum))

    def world(self, local):
        return tuple(a + b for a, b in zip(local, self.minimum))

    def block(self, x, y, z):
        return self.blocks[(y * self.length + z) * self.width + x]

    def standing_rejection(self, point):
        x, y, z = point
        if not (0 <= x < self.width and 1 <= y < self.height - 1 and 0 <= z < self.length):
            return "feet, head or floor outside schematic"
        if self.block(x, y - 1, z) != 2:
            return "floor state outside solid whitelist"
        if self.block(x, y, z) != 1 or self.block(x, y + 1, z) != 1:
            return "feet or head state is not recognized air"
        return None

    def spawn_rejection(self, point):
        reason = self.standing_rejection(point)
        if reason:
            return reason
        x, y, z = point
        if any(self.standing_rejection((x + dx, y, z + dz))
               for dx in (-1, 0, 1) for dz in (-1, 0, 1) if dx or dz):
            return "surrounding 3x3 lacks level, solid floor and clear headroom"
        return None

    def component(self, seed, low, high, budget):
        require(budget > 0, "Reachability search exceeded worker budget")
        reached = {seed}
        frontier = deque([seed])
        while frontier:
            x, y, z = frontier.popleft()
            for dx, dz in CARDINAL:
                for next_y in range(max(low, y - 1), min(high, y + 1) + 1):
                    point = (x + dx, next_y, z + dz)
                    if point in reached or self.standing_rejection(point):
                        continue
                    # Above the lower stance must be clear during the jump.
                    lower = (x, y, z) if y < next_y else point
                    if y != next_y and self.block(lower[0], lower[1] + 2, lower[2]) != 1:
                        continue
                    require(len(reached) < budget, "Reachability search exceeded worker budget")
                    reached.add(point)
                    frontier.append(point)
        return reached


def distance_squared(a, b):
    return (a[0] - b[0]) ** 2 + (a[2] - b[2]) ** 2


def spread(candidates, reference):
    if not candidates:
        return []
    first = min(candidates, key=lambda p: (-distance_squared(p, reference), p))
    chosen = [first]
    scores = {point: distance_squared(point, first) for point in candidates}
    while len(chosen) < LIMIT:
        point = min(scores, key=lambda p: (-scores[p], p))
        if scores[point] < SEPARATION ** 2:
            break
        chosen.append(point)
        for candidate in scores:
            scores[candidate] = min(scores[candidate], distance_squared(candidate, point))
    return chosen


def coordinates(value, spawn):
    require(isinstance(value, str), "Coordinate record must be a string")
    parts = {}
    for item in value.split(","):
        key, sep, part = item.partition("=")
        require(sep and part and "=" not in part and key not in parts, "Malformed coordinate record")
        parts[key] = part
    expected = {"x", "y", "z", "facing"} if spawn else {"x", "y", "z", "world"}
    require(set(parts) == expected, "Unexpected coordinate fields")
    if spawn:
        require(parts["facing"].lower() in {"north", "east", "south", "west"},
                "Unsupported team facing")
    values = [parts[axis] for axis in "xyz"]
    require(all(re.fullmatch(r"[+-]?[0-9]{1,10}", value) for value in values),
            "Expected integer block coordinates")
    point = tuple(map(int, values))
    require(all(-(2**31) <= coord <= 2**31 - 1 for coord in point), "Coordinate overflow")
    return point


def propose(geometry, spawns, report):
    valid = {team: set() for team in TEAMS}
    occupied = set()
    checks = report["team_spawns"] = {}
    for team in TEAMS:
        markers = spawns.get(team, [])
        require(isinstance(markers, list), f"Expected a list for {team} spawns")
        checks[team] = []
        for index, marker in enumerate(markers, 1):
            check = {"index": index}
            checks[team].append(check)
            try:
                world = coordinates(marker, spawn=True)
                check["point"] = world
                point = geometry.local(world)
                occupied.add(point)
                reason = geometry.spawn_rejection(point)
                if reason:
                    check["rejection"] = reason
                else:
                    check["geometry_passed"] = True
                    valid[team].add(point)
            except Rejected as exc:
                check["rejection"] = str(exc)
    require(all(valid.values()), "Need geometry-validated anchors from both teams")
    anchors = valid[TEAMS[0]] | valid[TEAMS[1]]
    low, high = min(p[1] for p in anchors), max(p[1] for p in anchors)
    report["feet_y_band"] = [geometry.minimum[1] + y for y in (low, high)]
    visited = set()
    best = set()
    for seed in sorted(valid[TEAMS[0]]):
        if seed in visited:
            continue
        component = geometry.component(seed, low, high, MAX_REACHABLE - len(visited))
        visited.update(component)
        if valid[TEAMS[1]] & component and len(component) > len(best):
            best = component
    require(best, "No connected component contains geometry-validated anchors from both teams")
    candidates = {p for p in best - occupied if geometry.spawn_rejection(p) is None}
    reference = min(best & valid[TEAMS[0]])
    picked = spread(candidates, reference)
    report.update(component_size=len(best), eligible_sites=len(candidates),
                  separated_candidates=[geometry.world(p) for p in picked])
    require(len(picked) >= 2, "Fewer than two candidates satisfy horizontal separation")
    return [f"x={x},y={y},z={z},facing=north" for x, y, z in report["separated_candidates"]]


def private(path, directory):
    info = path.stat()
    expected = stat.S_ISDIR if directory else stat.S_ISREG
    require(expected(info.st_mode) and info.st_uid == os.getuid() and not info.st_mode & 0o077,
            f"Expected an owner-only {'directory' if directory else 'file'}: {path}")


def bounded_read(path, limit):
    require(path.is_file(), f"Expected a regular file: {path}")
    with path.open("rb") as stream:
        data = stream.read(limit + 1)
    require(len(data) <= limit, f"Input size limit exceeded: {path.name}")
    return data


def stage(args):
    from ruamel.yaml import YAML
    from ruamel.yaml.events import AliasEvent, ScalarEvent
    from ruamel.yaml.error import YAMLError

    workspace = args.workspace.resolve(strict=True)
    require(workspace.is_relative_to(WORKER_HOME) and workspace != WORKER_HOME
            and not workspace.is_relative_to(EVENT), "Workspace must be private and outside the event tree")
    private(workspace, directory=True)
    source = args.arenas.resolve(strict=True)
    require(source.is_relative_to(workspace) and source.name == "arenas.yml",
            "Use an explicit private arenas.yml copy inside the workspace")
    private(source, directory=False)
    schematics = args.schematics.resolve(strict=True)
    require(schematics.is_dir() and (schematics == LIVE_SCHEMATICS or schematics.is_relative_to(workspace)),
            "Use the event WorldEdit schematics directory or a private copy inside the workspace")
    require(re.fullmatch(r"[A-Za-z0-9_-]+", args.output), "Output must be a new directory name")
    output = workspace / args.output
    require(not os.path.lexists(output), "Output directory already exists")

    yaml = YAML()
    yaml.preserve_quotes = True
    try:
        original = bounded_read(source, 1024 * 1024)
        for event in yaml.parse(original):
            require(not isinstance(event, AliasEvent)
                    and getattr(event, "tag", None) is None
                    and not (isinstance(event, ScalarEvent) and event.value == "<<"),
                    "YAML aliases, merge keys and explicit tags are unsupported")
        config = yaml.load(original)
        require(isinstance(config, dict) and isinstance(config.get("arenas"), dict)
                and len(config["arenas"]) == 6, "Expected the actual six-arena configuration")
    except YAMLError as exc:
        raise Rejected("Invalid or unsupported arenas YAML") from exc

    report = {"input_sha256": sha256(original).hexdigest(),
              "minimum_horizontal_separation": SEPARATION,
              "maximum_candidates_per_arena": LIMIT,
              "scope": "schematic geometry only; destination air, fairness and clients unverified",
              "arenas": {}}
    for name, arena in config["arenas"].items():
        result = report["arenas"][str(name)] = {"capacity": 0}
        try:
            require(isinstance(name, str) and isinstance(arena, dict), "Invalid arena record")
            file_name = arena.get("schematic")
            require(isinstance(file_name, str) and Path(file_name).name == file_name
                    and file_name.endswith(".schem"), "Expected an exact .schem basename")
            schematic = schematics / file_name
            require(not schematic.is_symlink(), "Schematic symlinks are unsupported")
            result["schematic"] = file_name
            paste = coordinates(arena.get("position"), spawn=False)
            spawns = arena.get("spawns")
            require(isinstance(spawns, dict), "Missing spawns section")
            if "neutral" in spawns:
                require(isinstance(spawns["neutral"], list), "Existing neutral field is not a list")
                result["existing_neutral_count"] = len(spawns["neutral"])
            raw = bounded_read(schematic, MAX_INPUT)
            result["schematic_sha256"] = sha256(raw).hexdigest()
            geometry, transform = read_schematic(raw, paste)
            result["transform"] = transform
            proposed = propose(geometry, spawns, result)
            if spawns.get("neutral"):
                result["status"] = "preserved_existing"
                continue
            spawns["neutral"] = proposed
            result.update(status="proposed", capacity=len(proposed), neutral=proposed)
        except (OSError, ValueError, EOFError, KeyError, TypeError, RecursionError, zlib.error) as exc:
            result.update(status="rejected", reason=str(exc))

    staged = io.StringIO()
    yaml.dump(config, staged)
    contents = {"arenas.yml": staged.getvalue(), "report.json": json.dumps(report, indent=2) + "\n"}
    output.mkdir(mode=0o700)
    created = []
    try:
        for name, content in contents.items():
            path = output / name
            with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600),
                           "w", encoding="utf-8") as stream:
                created.append(path)
                stream.write(content)
                stream.flush()
                os.fsync(stream.fileno())
    except BaseException:
        for path in created:
            path.unlink()
        output.rmdir()
        raise
    print(output)
    return 0 if all(item["capacity"] >= 2 for item in report["arenas"].values()) else 2


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workspace", type=Path, required=True)
    parser.add_argument("--arenas", type=Path, required=True)
    parser.add_argument("--schematics", type=Path, required=True)
    parser.add_argument("--output", required=True, help="new directory name within the workspace")
    parser.add_argument("--verified-reader-transform", action="store_true",
                        help="confirm the worker reader matches the documented transforms")
    args = parser.parse_args()
    if socket.gethostname().lower().split(".")[0] != "tbsisik":
        parser.exit(1, "Stage 8 may only run on tbsisik.\n")
    if not args.verified_reader_transform:
        parser.exit(1, "Worker clipboard reader transform needs offline verification. See Stage 8 docs.\n")
    try:
        import nbtlib  # Check tooling before processing any arena.
        return stage(args)
    except (Rejected, OSError, ImportError) as exc:
        parser.exit(1, f"Stage 8: {exc}\n")


if __name__ == "__main__":
    sys.exit(main())
