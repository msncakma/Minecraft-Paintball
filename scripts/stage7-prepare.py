#!/usr/bin/env python3
"""Prepare only the event configuration files intended for installation."""
import argparse
import io
import os
from pathlib import Path
import re
import shutil
import sys
import warnings

try:
    from ruamel.yaml import YAML
    from ruamel.yaml.comments import CommentedMap
except ImportError:
    sys.exit("Install ruamel.yaml in the operator's isolated Python environment.")

PRODUCTION = Path("/home/worker/etkinlik")
ARENAS = ("The_Painted_Gardens", "1984", "Mushroom_Grove", "Cookie_Town",
          "Chilly_Falls", "Sonic_Hills")
PREFIX = "%paintball_list_prefix%"
CHAT = "<papi:paintball_chat_context>"
YAML_CODEC = YAML()
YAML_CODEC.preserve_quotes = True


class Invalid(Exception):
    pass


def mapping(value, label):
    if not isinstance(value, dict):
        raise Invalid(f"{label} must be a YAML mapping.")
    return value


def load(root, name, allow_empty=False):
    path = root / name
    if path.resolve() != path or not path.is_file():
        raise Invalid(f"Expected a regular, non-symlink file at {name}.")
    try:
        with warnings.catch_warnings():
            warnings.simplefilter("error")
            value = YAML_CODEC.load(path.read_text(encoding="utf-8"))
    except Exception:
        raise Invalid(f"Cannot parse {name}. Inspect it privately.") from None
    if value is None and allow_empty:
        return CommentedMap()
    return mapping(value, name)


def section(data, key):
    return mapping(data.setdefault(key, CommentedMap()), key)


def event_header_footer(tab):
    headers = section(tab, "header-footer")
    headers["enabled"] = True
    designs = section(headers, "designs")
    if "stage7-event" in designs:
        del designs["stage7-event"]
    designs.insert(0, "stage7-event", {
        "display-condition": "%world%=Spawn|%world%=paintball",
        "header": ["Paintball · Etkinlik"],
        "footer": ["Oyuncu: %online%"],
    })


def tab_prefixes(data):
    for key, value in data.items():
        entry = mapping(value, "TAB group/user entry")
        if key in ("per-world", "per-server"):
            for scoped in entry.values():
                tab_prefixes(mapping(scoped, "TAB scoped entries"))
        elif "tabprefix" in entry:
            original = entry["tabprefix"]
            if not isinstance(original, str):
                raise Invalid("TAB tabprefix must be a string.")
            if not original.endswith(PREFIX):
                entry["tabprefix"] = original + PREFIX


def chat_format(data, required=False):
    original = data.get("format")
    if original is None or original == "":
        if required:
            raise Invalid("An enabled msnChat format must be present in the input.")
        return
    if not isinstance(original, str):
        raise Invalid("msnChat format must be a string.")
    if not original.startswith(CHAT):
        data["format"] = CHAT + original


def event_world(location, label):
    match = re.search(r"(?:^|,)world=([^,]+)", location) if isinstance(location, str) else None
    if match is None or match[1] not in ("Spawn", "paintball"):
        raise Invalid(f"{label}: expected a location in Spawn or paintball.")
    return match[1]


def arena_checks(root):
    arenas = section(load(root, "Paintball/arenas.yml"), "arenas")
    lobbies = section(load(root, "Paintball/lobbies.yml"), "lobbies")
    arena_keys = {str(key).casefold(): key for key in arenas}
    lobby_keys = {str(key).casefold(): key for key in lobbies}
    if set(arena_keys) != {name.casefold() for name in ARENAS} or len(arenas) != len(ARENAS):
        raise Invalid("Expected the six Stage 7 event arenas.")
    if set(lobby_keys) != {"paintball"} or len(lobbies) != 1:
        raise Invalid("Expected the single Paintball event lobby.")
    lobby = mapping(lobbies[lobby_keys["paintball"]], "Paintball lobby")
    world = event_world(lobby.get("spawn"), "Paintball lobby spawn")
    if "exit" in lobby:
        event_world(lobby["exit"], "Paintball lobby exit")
    linked = lobby.get("arenas")
    if (not isinstance(linked, list) or len(linked) != len(ARENAS)
            or {str(key).casefold() for key in linked} != set(arena_keys)):
        raise Invalid("Paintball lobby must link the six event arenas.")
    for name in ARENAS:
        arena = mapping(arenas[arena_keys[name.casefold()]], "Event arena")
        if not isinstance(arena.get("schematic"), str) or not arena["schematic"].strip():
            raise Invalid(f"{name}: missing schematic reference.")
        if event_world(arena.get("position"), name) != world:
            raise Invalid(f"{name}: schematic and lobby spawn must share a world.")
        spawns = mapping(arena.get("spawns"), "Arena spawns")
        counts = {}
        for team in ("ember", "ice", "neutral"):
            points = spawns.get(team, [])
            if not isinstance(points, list) or not all(isinstance(point, str) for point in points):
                raise Invalid(f"{name}: invalid {team} spawn list.")
            counts[team] = len(points)
        print(f"{name}: recorded spawns Ember={counts['ember']} Ice={counts['ice']} "
              f"FFA={counts['neutral']}; physical validation required.")


def event_scoreboards(tab):
    """Generate the complete sidebar set for the dedicated event server."""
    scoreboard = section(tab, "scoreboard")
    scoreboard["enabled"] = True
    boards = CommentedMap()
    title = "&6&lZurnaCraft &8· &fPaintball"
    active = [
        "&f%paintball_mode% &8· &f%paintball_arena%",
        "&7Rol &f%paintball_role% %paintball_team%",
        "&f%paintball_round_score%",
        "&6İlk 3 (K/D)",
        "&f%paintball_round_top_1%", "&f%paintball_round_top_2%", "&f%paintball_round_top_3%",
    ]
    for key, condition, lines in (
        ("stage7-observer", "%paintball_observer%=true;%paintball_round_active%=true",
         active.copy()),
        ("stage7-match", "%paintball_active%=true;%paintball_round_active%=true", active),
        ("stage7-idle", "%paintball_active%=true;%paintball_round_active%=false", [
            "&7Mod &f%paintball_mode%",
            "&7Katılımcı &f%paintball_participants% · &7İzleyici &f%paintball_spectators%",
            "&7Menü &f/pb menu",
        ]),
    ):
        boards[key] = {"display-condition": condition, "title": title, "lines": lines}
    boards["stage7-welcome"] = {
        "title": title,
        "lines": [
            "&7Oynamak için &f/pb menu",
            "&7Yardım için &f/pb menu help",
        ],
    }
    scoreboard["scoreboards"] = boards


def prepare(root, backend, *, menu_compass=False):
    arena_checks(root)
    files = {name: load(root, name, allow_empty=name == "TAB/users.yml") for name in (
        "Paintball/config.yml", "TAB/config.yml", "TAB/groups.yml", "TAB/users.yml",
        "TAB/animations.yml", "msnChat/config.yml")}
    paintball = files["Paintball/config.yml"]
    section(paintball, "presentation").update(
        {"teammate-glow": True, "bukkit-sidebar": False, "external-chat": True})
    section(paintball, "persistence")["backend"] = backend
    section(paintball, "menu-compass").update(
        {"enabled": menu_compass, "allowed-worlds": ["Spawn"],
         "clear-inventory-on-join": menu_compass})

    tab = files["TAB/config.yml"]
    for key in ("layout", "global-playerlist"):
        if section(tab, key).get("enabled") is not False:
            raise Invalid(f"TAB {key}.enabled must already be false on the event.")
    if tab.get("enable-mysql") or mapping(tab.get("mysql", {}), "TAB mysql").get("enabled"):
        raise Invalid("TAB must load groups and users from event YAML.")
    section(tab, "tablist-name-formatting")["enabled"] = True
    event_scoreboards(tab)
    event_header_footer(tab)
    groups = files["TAB/groups.yml"]
    section(groups, "_DEFAULT_").setdefault("tabprefix", "")
    tab_prefixes(groups)
    tab_prefixes(files["TAB/users.yml"])
    chat = files["msnChat/config.yml"]
    chat_format(chat, required=True)
    if "bedrock" in chat and section(chat, "bedrock").get("enabled", True):
        chat_format(chat["bedrock"], required=True)
    if "console" in chat and section(chat, "console").get("enabled", True):
        chat_format(chat["console"])
    return files


def main():
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog="Stages a compact TAB player-list header and online count for Spawn and paintball.",
    )
    parser.add_argument("input", type=Path, help="Private event plugin-config snapshot")
    parser.add_argument("--backend", required=True, choices=("local", "mariadb"))
    parser.add_argument("--menu-compass", action="store_true",
                        help=("Enable the slot 5 menu compass and delete carried items, armor, offhand and cursor "
                              "items on eligible Spawn joins"))
    parser.add_argument("--stage", type=Path, help="New output directory. Omit for dry-run.")
    args = parser.parse_args()
    os.umask(0o077)
    root = args.input.resolve(strict=True)
    output = None
    if args.stage:
        output = args.stage.parent.resolve(strict=True) / args.stage.name
        if output.exists() or output.is_symlink() or any(
                output.is_relative_to(path) or path.is_relative_to(output)
                for path in (root, PRODUCTION, PRODUCTION.resolve())):
            raise Invalid("Output must be new and separate from inputs and production.")
    files = prepare(root, args.backend, menu_compass=args.menu_compass)
    serialized = {}
    for name, config in files.items():
        buffer = io.StringIO()
        YAML_CODEC.dump(config, buffer)
        serialized[name] = buffer.getvalue()
    if output:
        output.mkdir(mode=0o700)
        try:
            for name, content in serialized.items():
                path = output / name
                path.parent.mkdir(mode=0o700, exist_ok=True)
                with path.open("x", encoding="utf-8") as stream:
                    stream.write(content)
        except (OSError, UnicodeError):
            shutil.rmtree(output)
            raise
    print("Staged files:" if output else "Dry-run; would stage these files:")
    for name in files:
        print(f"  {name}")


if __name__ == "__main__":
    try:
        main()
    except Invalid as error:
        sys.exit(str(error))
    except Exception:
        sys.exit("Stage 7 preparation failed. Inspect permissions and YAML privately.")
