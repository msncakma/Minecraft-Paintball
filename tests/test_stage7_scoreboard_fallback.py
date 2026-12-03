"""Regression fixtures for the Stage 7 event TAB sidebar."""

import importlib.util
import io
from pathlib import Path
import re
import unittest
from unittest.mock import patch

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


def generate(inherited=LEGACY_BOARDS):
    tab = stage7.YAML_CODEC.load("""\
layout: {enabled: false}
global-playerlist: {enabled: false}
mysql: {enabled: false}
scoreboard:
  enabled: false
  toggle-command: /sidebar
  remember-toggle-choice: true
  scoreboards: {}
""")
    tab["scoreboard"]["scoreboards"] = stage7.YAML_CODEC.load(inherited)
    configs = {
        "Paintball/config.yml": {},
        "TAB/config.yml": tab,
        "TAB/groups.yml": {},
        "TAB/users.yml": {},
        "TAB/animations.yml": {},
        "msnChat/config.yml": {"format": "{message}"},
        "config.yml": stage7.YAML_CODEC.load(
            "header-footer: {designs: {event: {header: ['%animation:logo%'], footer: ['Event']}}}"),
        "animations.yml": {"logo": {"texts": ["Event"], "change-interval": 1000}},
    }
    with patch.object(stage7, "arena_checks"), patch.object(
            stage7, "load", side_effect=lambda root, name, **kwargs: configs[name]):
        generated = stage7.prepare(Path("event"), Path("style"), "event", "logo", "local")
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
        self.assertFalse(tab["scoreboard-teams"]["enabled"])
        self.assertEqual(tab["header-footer"]["designs"]["stage7-event"]["footer"], ["Event"])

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

    def test_membership_transitions_and_observer_priority(self):
        boards = generate()["scoreboard"]["scoreboards"]
        for label, states, expected in (
            ("fresh", ("false", "false", "false"), "stage7-welcome"),
            ("queued", ("true", "false", "false"), "stage7-idle"),
            ("active", ("true", "true", "false"), "stage7-match"),
            ("observer also active", ("true", "true", "true"), "stage7-observer"),
            ("after leave", ("false", "false", "false"), "stage7-welcome"),
            ("nonmember with stale round flag", ("false", "true", "false"), "stage7-welcome"),
            ("unresolved", (None, None, None), "stage7-welcome"),
            ("initial round state", ("true", "", "false"), "stage7-welcome"),
        ):
            with self.subTest(state=label):
                placeholders = dict(zip(
                    ("%paintball_active%", "%paintball_round_active%", "%paintball_observer%"),
                    states))
                self.assertEqual(visible_board(boards, placeholders), expected)
