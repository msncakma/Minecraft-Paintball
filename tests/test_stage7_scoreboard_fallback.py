"""Regression fixtures for the Stage 7 event TAB player list and sidebar."""

import importlib.util
import io
from pathlib import Path
import re
import sys
import unittest
from unittest.mock import Mock, patch

SPEC = importlib.util.spec_from_file_location(
    "stage7", Path(__file__).resolve().parents[1] / "scripts/stage7-prepare.py")
stage7 = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(stage7)

LEGACY_BOARDS = """\
scoreboard-1.20.3+:
  display-condition: '%player-version-id%>=765'
  title: '&6ZurnaSMP'
  lines: ['Money %coinsengine_balance_coins%', 'Shards %coinsengine_balance_shards%']
scoreboard:
  title: '&6Survival'
  lines: ['%vault_eco_balance%', '%luckperms_meta_team%', '%statistic_deaths%']
"""

EXPECTED_ORDER = ["stage7-observer", "stage7-match", "stage7-idle", "stage7-welcome"]

FALLBACK_DESIGNS = """\
other-world:
  display-condition: '%world%=other'
  header: ['%animation:other-logo%']
default:
  footer: ['Default footer']
"""


def generate(inherited=LEGACY_BOARDS, designs=FALLBACK_DESIGNS, *, compass=None):
    tab = stage7.YAML_CODEC.load("""\
layout: {enabled: false}
global-playerlist: {enabled: false}
mysql: {enabled: false}
scoreboard-teams: {enabled: true}
scoreboard:
  enabled: false
  toggle-command: /sidebar
  remember-toggle-choice: true
  scoreboards: {}
""")
    tab["scoreboard"]["scoreboards"] = stage7.YAML_CODEC.load(inherited)
    tab["header-footer"] = {"enabled": False, "designs": stage7.YAML_CODEC.load(designs)}
    configs = {
        "Paintball/config.yml": {"menu-compass": {"enabled": True, "clear-inventory-on-join": True}},
        "TAB/config.yml": tab,
        "TAB/groups.yml": {},
        "TAB/users.yml": {},
        "TAB/animations.yml": {},
        "msnChat/config.yml": {"format": "{message}"},
    }
    with patch.object(stage7, "arena_checks"), patch.object(
            stage7, "load", side_effect=lambda root, name, **kwargs: configs[name]):
        if compass is not None:
            return stage7.prepare(Path("event"), "local", menu_compass=compass)["Paintball/config.yml"]
        generated = stage7.prepare(Path("event"), "local")
    serialized = io.StringIO()
    stage7.YAML_CODEC.dump(generated["TAB/config.yml"], serialized)
    return stage7.YAML_CODEC.load(serialized.getvalue())


def visible_board(boards, placeholders):
    """Evaluate the equality conjunctions used by the generated Paintball boards."""
    for name, board in boards.items():
        condition = board.get("display-condition")
        if condition is None:
            return name
        if all(placeholders.get(key, key) == expected
               for key, expected in (part.split("=", 1) for part in condition.split(";"))):
            return name
    return None


class MenuCompassConfigTests(unittest.TestCase):
    def test_event_preparer_requires_opt_in_and_limits_compass_to_spawn(self):
        self.assertEqual(generate(compass=False)["menu-compass"],
                         {"enabled": False, "allowed-worlds": ["Spawn"], "clear-inventory-on-join": False})
        self.assertEqual(generate(compass=True)["menu-compass"],
                         {"enabled": True, "allowed-worlds": ["Spawn"], "clear-inventory-on-join": True})

    def test_cli_passes_explicit_opt_in_to_preparer(self):
        private_input = Mock()
        with patch.object(stage7.Path, "resolve", return_value=private_input), patch.object(
                stage7.os, "umask"), patch.object(stage7, "prepare", return_value={}) as prepare:
            for flags, enabled in (([], False), (["--menu-compass"], True)):
                with self.subTest(flags=flags), patch.object(
                        sys, "argv", ["stage7-prepare.py", "event", "--backend", "local", *flags]):
                    stage7.main()
                    prepare.assert_called_with(private_input, "local", menu_compass=enabled)


class PlayerListTests(unittest.TestCase):
    def test_replaces_legacy_event_design_with_compact_static_copy(self):
        legacy = FALLBACK_DESIGNS + """\
stage7-event:
  header: ['%animation:logo%', '--------', '/discord /yardım /website']
  footer: ['/pb menu', 'example.com', '%ping%']
"""
        tab = generate(designs=legacy)
        headers = tab["header-footer"]
        self.assertTrue(headers["enabled"])
        event = headers["designs"]["stage7-event"]
        self.assertEqual(event, {
            "header": ["Paintball · Etkinlik"],
            "footer": ["Oyuncu: %online%"],
            "display-condition": "%world%=Spawn|%world%=paintball",
        })
        content = " ".join(event["header"] + event["footer"])
        self.assertNotRegex(content, r"%animation:|/discord|/yardım|/website|/pb menu|%ping%|example\.com")
        self.assertTrue(tab["tablist-name-formatting"]["enabled"])
        self.assertFalse(tab["layout"]["enabled"])
        self.assertFalse(tab["global-playerlist"]["enabled"])

    def test_event_design_precedes_world_specific_and_default_fallbacks(self):
        designs = generate()["header-footer"]["designs"]
        self.assertEqual(list(designs), ["stage7-event", "other-world", "default"])
        self.assertEqual(dict(list(designs.items())[1:]),
                         stage7.YAML_CODEC.load(FALLBACK_DESIGNS))


class ScoreboardFallbackTests(unittest.TestCase):
    def test_replaces_inherited_survival_boards_with_fixed_event_order(self):
        tab = generate()
        scoreboard = tab["scoreboard"]
        boards = scoreboard["scoreboards"]
        self.assertEqual(list(boards), EXPECTED_ORDER)
        renamed = LEGACY_BOARDS.replace("scoreboard-1.20.3+", "custom-survival").replace(
            "\nscoreboard:", "\ncustom-fallback:")
        self.assertEqual(generate(renamed)["scoreboard"]["scoreboards"], boards)
        self.assertTrue(scoreboard["enabled"])
        self.assertEqual(scoreboard["toggle-command"], "/sidebar")
        self.assertTrue(scoreboard["remember-toggle-choice"])
        self.assertEqual(tab["mysql"], {"enabled": False})
        self.assertTrue(tab["scoreboard-teams"]["enabled"])

    def test_every_board_uses_only_event_content(self):
        boards = generate()["scoreboard"]["scoreboards"]
        for name, board in boards.items():
            with self.subTest(board=name):
                content = " ".join([board["title"], *board["lines"],
                                    board.get("display-condition", "")])
                self.assertNotRegex(content.lower(),
                                    r"coinsengine|money|shards?|smp|meta|survival|statistic")
                for placeholder in re.findall(r"%[^%]+%", content):
                    self.assertTrue(placeholder.startswith("%paintball_"), placeholder)
        self.assertIn("stage7-welcome", boards)
        welcome = boards["stage7-welcome"]
        self.assertNotIn("display-condition", welcome)
        self.assertIn("Paintball", welcome["title"])
        self.assertTrue(any(line.endswith("/pb menu") for line in welcome["lines"]))
        self.assertTrue(any(line.endswith("/pb menu help") for line in welcome["lines"]))
        self.assertNotIn("%", " ".join(welcome["lines"]))

    def test_sidebar_layout_is_compact(self):
        boards = generate()["scoreboard"]["scoreboards"]
        active_fields = [
            "mode", "arena", "role", "team", "round_score",
            "round_top_1", "round_top_2", "round_top_3",
        ]
        for name, max_lines, fields in (
            ("stage7-observer", 7, active_fields),
            ("stage7-match", 7, active_fields),
            ("stage7-idle", 3, ["mode", "participants", "spectators"]),
            ("stage7-welcome", 2, []),
        ):
            with self.subTest(board=name):
                board = boards[name]
                self.assertLessEqual(len(board["lines"]), max_lines)
                content = " ".join([board["title"], *board["lines"]])
                # Round activity is a display-condition input only.
                self.assertNotRegex(
                    content, r"%paintball_(?:round_state|round_active|seconds|session|round_outcome)%")
                self.assertEqual(re.findall(r"%paintball_(\w+)%", content), fields)
        self.assertTrue(any(line.endswith("/pb menu") for line in boards["stage7-idle"]["lines"]))

    def test_membership_transitions_and_observer_priority(self):
        boards = generate()["scoreboard"]["scoreboards"]
        for label, states, expected in (
            ("fresh", ("false", "false", "false"), "stage7-welcome"),
            ("queued", ("true", "false", "false"), "stage7-idle"),
            ("active", ("true", "true", "false"), "stage7-match"),
            ("observer also active", ("true", "true", "true"), "stage7-observer"),
            ("observer without active round", ("true", "false", "true"), "stage7-idle"),
            ("observer with unresolved round", ("true", None, "true"), "stage7-welcome"),
            ("after leave", ("false", "false", "false"), "stage7-welcome"),
            ("nonmember with stale round flag", ("false", "true", "false"), "stage7-welcome"),
            ("unresolved membership with active round", (None, "true", "false"), "stage7-welcome"),
            ("unresolved", (None, None, None), "stage7-welcome"),
            ("initial round state", ("true", "", "false"), "stage7-welcome"),
        ):
            with self.subTest(state=label):
                placeholders = dict(zip(
                    ("%paintball_active%", "%paintball_round_active%", "%paintball_observer%"),
                    states))
                self.assertEqual(visible_board(boards, placeholders), expected)
