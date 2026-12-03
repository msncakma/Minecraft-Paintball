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


def first(data, key, value):
    if key in data and data[key] != value:
        raise Invalid(f"Existing {key} conflicts with the Stage 7 entry.")
    if key in data:
        del data[key]
    data.insert(0, key, value)


def selected_style(tab, animations, source, design_key, logo):
    config = load(source, "config.yml")
    designs = section(section(config, "header-footer"), "designs")
    design = mapping(designs.get(design_key), "Selected source design")
    copied = CommentedMap()
    for key in ("header", "footer"):
        lines = design.get(key)
        if not isinstance(lines, list) or not all(isinstance(line, str) for line in lines):
            raise Invalid("Selected source design must have header and footer string lists.")
        copied[key] = list(lines)
    references = re.compile(r"%animation:([^%]+)%")
    pending = references.findall("\n".join(copied["header"] + copied["footer"]))
    if logo not in pending:
        raise Invalid("Selected design must reference the selected logo animation.")
    definitions = load(source, "animations.yml")
    copied_names = set()
    while pending:
        name = pending.pop()
        if name in copied_names:
            continue
        animation = mapping(definitions.get(name), "Referenced source animation")
        frames = animation.get("texts")
        interval = animation.get("change-interval")
        if (not isinstance(frames, list) or not frames
                or not all(isinstance(frame, str) for frame in frames)
                or type(interval) is not int or interval < 1):
            raise Invalid("Referenced source animation has invalid texts or change-interval.")
        if name in animations and animations[name] != animation:
            raise Invalid("A selected animation conflicts with an event animation.")
        if name not in animations:
            animations[name] = animation
        copied_names.add(name)
        pending.extend(references.findall("\n".join(frames)))
    copied["display-condition"] = "%world%=Spawn|%world%=paintball"
    headers = section(tab, "header-footer")
    headers["enabled"] = True
    first(section(headers, "designs"), "stage7-event", copied)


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
        "&7Mod &f%paintball_mode%", "&7Rol &f%paintball_role% %paintball_team%",
        "&7Arena &f%paintball_arena%", "&7Tur &f%paintball_round_state% · %paintball_seconds% sn",
        "&f%paintball_round_score%", "&6%paintball_round_outcome%",
        "&6Tüm katılımcılar · İlk3(K/D)",
        "&f%paintball_round_top_1%", "&f%paintball_round_top_2%", "&f%paintball_round_top_3%",
        "&7Oturum &f%paintball_session%",
    ]
    for key, condition, lines in (
        ("stage7-observer", "%paintball_observer%=true;%paintball_round_active%=true",
         active + ["&7Katılımcı &f%paintball_participants% · &7İzleyici &f%paintball_spectators%"]),
        ("stage7-match", "%paintball_active%=true;%paintball_round_active%=true", active),
        ("stage7-idle", "%paintball_active%=true;%paintball_round_active%=false", [
            "&7Lobi &f%paintball_lobby%", "&7Mod &f%paintball_mode%",
            "&7Rol &f%paintball_role%", "&7Oturum &f%paintball_session%",
            "&7Katılımcı &f%paintball_participants% · &7İzleyici &f%paintball_spectators%",
        ]),
    ):
        boards[key] = {"display-condition": condition, "title": title, "lines": lines}
    boards["stage7-welcome"] = {
        "title": title,
        "lines": [
            "&6Paintball etkinliğine hoş geldin!",
            "&7Oynamak için &f/pb menu",
            "&7Yardım için &f/pb menu help",
            "&7Modlar &fEleme · TDM · FFA",
        ],
    }
    scoreboard["scoreboards"] = boards


def prepare(root, style, design, logo, backend):
    arena_checks(root)
    files = {name: load(root, name, allow_empty=name == "TAB/users.yml") for name in (
        "Paintball/config.yml", "TAB/config.yml", "TAB/groups.yml", "TAB/users.yml",
        "TAB/animations.yml", "msnChat/config.yml")}
    paintball = files["Paintball/config.yml"]
    section(paintball, "presentation").update(
        {"teammate-glow": True, "bukkit-sidebar": False, "external-chat": True})
    section(paintball, "persistence")["backend"] = backend

    tab = files["TAB/config.yml"]
    for key in ("layout", "global-playerlist"):
        if section(tab, key).get("enabled") is not False:
            raise Invalid(f"TAB {key}.enabled must already be false on the event.")
    if tab.get("enable-mysql") or mapping(tab.get("mysql", {}), "TAB mysql").get("enabled"):
        raise Invalid("TAB must load groups and users from event YAML.")
    section(tab, "tablist-name-formatting")["enabled"] = True
    section(tab, "scoreboard-teams")["enabled"] = False
    event_scoreboards(tab)
    selected_style(tab, files["TAB/animations.yml"], style, design, logo)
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
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path, help="Private event plugin-config snapshot")
    parser.add_argument("--style", type=Path, required=True, help="Private ZurnaSMP TAB config snapshot")
    parser.add_argument("--design", required=True, help="Selected ZurnaSMP header-footer.designs key")
    parser.add_argument("--logo", required=True, help="Selected ZurnaSMP animation key")
    parser.add_argument("--backend", required=True, choices=("local", "mariadb"))
    parser.add_argument("--stage", type=Path, help="New output directory. Omit for dry-run.")
    args = parser.parse_args()
    os.umask(0o077)
    root, style = args.input.resolve(strict=True), args.style.resolve(strict=True)
    output = None
    if args.stage:
        output = args.stage.parent.resolve(strict=True) / args.stage.name
        if output.exists() or output.is_symlink() or any(
                output.is_relative_to(path) or path.is_relative_to(output)
                for path in (root, style, PRODUCTION, PRODUCTION.resolve())):
            raise Invalid("Output must be new and separate from inputs and production.")
    files = prepare(root, style, args.design, args.logo, args.backend)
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
