"""Small in-memory fixtures for the Stage 8 proposal tool."""

import gzip
import importlib.util
import io
import json
from argparse import Namespace
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location(
    "stage8", Path(__file__).resolve().parents[1] / "scripts/stage8-neutral-spawns.py")
stage8 = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(stage8)

try:
    import nbtlib as nbt
except ImportError:
    nbt = None


def platform(width, length, break_column=None):
    floor = bytearray(0 if x == break_column else 2
                      for _ in range(length) for x in range(width))
    air = bytearray([1]) * (2 * width * length)
    return stage8.Geometry((width, 3, length), (0, 80, 0), floor + air)


def marker(x, z):
    return f"x={x},y=81,z={z},facing=north"


class GeometryTests(unittest.TestCase):
    def test_truncated_varint_and_stream(self):
        for data, message in ((b"\x80", "Truncated VarInt"), (b"", "Truncated block"),
                              (b"\x00\x00", "Extra block"), (b"\x81\x00", "Overlong"),
                              (b"\xff\xff\xff\xff\x08", "overflow")):
            with self.subTest(data=data), self.assertRaisesRegex(stage8.Rejected, message):
                stage8.decode_blocks(data, {0: 2}, 1)
        self.assertEqual(stage8.decode_blocks(b"\x80\x01", {128: 2}, 1), b"\x02")

    def test_palette_collision_and_unsafe_states(self):
        with self.assertRaisesRegex(stage8.Rejected, "Palette ID collision"):
            stage8.decode_palette({"minecraft:stone": 0, "minecraft:air": 0}, int)
        palette = stage8.decode_palette({"minecraft:magma_block": 0, "minecraft:air": 1,
                                        "minecraft:stone": 2, "minecraft:water[level=0]": 3,
                                        "minecraft:oak_slab[type=double,waterlogged=true]": 4}, int)
        self.assertEqual(palette, {0: 0, 1: 1, 2: 2, 3: 0, 4: 0})
        geometry = platform(7, 7)
        geometry.blocks[3 * 7 + 3] = palette[0]
        self.assertIn("floor", geometry.spawn_rejection((3, 1, 3)))
        self.assertIn("surrounding", geometry.spawn_rejection((2, 1, 2)))
        self.assertIn("surrounding", geometry.spawn_rejection((0, 1, 2)))
        geometry.blocks[2 * 49 + 5 * 7 + 5] = palette[3]
        self.assertIn("head", geometry.spawn_rejection((5, 1, 5)))

    def test_disconnected_surfaces_and_team_checks(self):
        geometry = platform(36, 20, break_column=10)
        report = {}
        spawns = {"ember": [marker(3, 3), marker(10, 3)], "ice": [marker(5, 12)]}
        picks = stage8.propose(geometry, spawns, report)
        self.assertGreaterEqual(len(picks), 2)
        self.assertIn("floor", report["team_spawns"]["ember"][1]["rejection"])
        points = report["separated_candidates"]
        self.assertTrue(all(p[0] < 10 for p in points))
        self.assertTrue(all(stage8.distance_squared(p, q) >= 144
                            for i, p in enumerate(points) for q in points[:i]))
        self.assertEqual(picks, stage8.propose(geometry, spawns, {}))
        spawns["ice"] = [marker(20, 12)]
        with self.assertRaisesRegex(stage8.Rejected, "No connected component"):
            stage8.propose(geometry, spawns, {})

    def test_insufficient_separation(self):
        report = {}
        with self.assertRaisesRegex(stage8.Rejected, "Fewer than two"):
            stage8.propose(platform(8, 8), {"ember": [marker(2, 2)], "ice": [marker(5, 5)]},
                           report)
        self.assertEqual(len(report["separated_candidates"]), 1)
        self.assertEqual(len(stage8.spread([(0, 0, 0), (0, 25, 0)], (0, 0, 0))), 1)
        self.assertEqual(len(stage8.spread([(0, 0, 0), (12, 0, 0)], (0, 0, 0))), 2)


class StagingTests(unittest.TestCase):
    def test_private_stage_preserves_config_and_refuses_overwrite(self):
        from ruamel.yaml import YAML

        yaml = YAML(typ="safe")
        with tempfile.TemporaryDirectory() as temporary:
            home = Path(temporary)
            workspace = home / "private"
            workspace.mkdir(mode=0o700)
            schematics = workspace / "schematics"
            schematics.mkdir()
            (schematics / "map.schem").write_bytes(b"test stub")
            source = workspace / "arenas.yml"
            document = {"setting": "unchanged", "arenas": {}}
            for index in range(6):
                document["arenas"][f"map{index}"] = {
                    "schematic": "map.schem",
                    "position": "world=arena,x=0,y=80,z=0",
                    "spawns": {"ember": [marker(3, 3)], "ice": [marker(5, 12)]},
                }
            original_neutral = [marker(4, 4)]
            document["arenas"]["map5"]["spawns"]["neutral"] = original_neutral
            with source.open("w") as stream:
                yaml.dump(document, stream)
            source.chmod(0o600)
            source_bytes = source.read_bytes()
            args = Namespace(workspace=workspace, arenas=source, schematics=schematics,
                             output="proposal")
            with patch.object(stage8, "WORKER_HOME", home), \
                    patch.object(stage8, "read_schematic", return_value=(platform(36, 20), {})), \
                    patch("sys.stdout", new_callable=io.StringIO):
                self.assertEqual(stage8.stage(args), 2)
                with self.assertRaisesRegex(stage8.Rejected, "already exists"):
                    stage8.stage(args)
            directory = workspace / "proposal"
            self.assertEqual(source.read_bytes(), source_bytes)
            self.assertEqual(directory.stat().st_mode & 0o777, 0o700)
            for artifact in directory.iterdir():
                self.assertEqual(artifact.stat().st_mode & 0o777, 0o600)
            result = yaml.load((directory / "arenas.yml").read_text())
            report = json.loads((directory / "report.json").read_text())
            self.assertEqual(report["arenas"]["map5"]["status"], "preserved_existing")
            self.assertEqual(result["arenas"]["map5"]["spawns"]["neutral"], original_neutral)
            for index in range(5):
                name = f"map{index}"
                neutral = result["arenas"][name]["spawns"].pop("neutral")
                self.assertGreaterEqual(len(neutral), 2)
                self.assertEqual(len(neutral), report["arenas"][name]["capacity"])
            self.assertEqual(result, document)

    def test_nbt_envelope_rejects_oversized_end_list(self):
        # Empty-name compound with a named list and a positive TAG_End count.
        with self.assertRaisesRegex(stage8.Rejected, "Unsafe NBT list"):
            stage8.check_nbt_envelope(b"\x0a\x00\x00\x09\x00\x01x\x00\x7f\xff\xff\xff")


@unittest.skipIf(nbt is None, "worker dependency nbtlib unavailable")
class NbtTests(unittest.TestCase):
    def fixture(self, version):
        schema = nbt.Compound({
            "Version": nbt.Int(version), "DataVersion": nbt.Int(3700),
            "Width": nbt.Short(4), "Height": nbt.Short(3), "Length": nbt.Short(5),
        })
        palette = nbt.Compound({"minecraft:stone": nbt.Int(0), "minecraft:air": nbt.Int(1)})
        blocks = nbt.ByteArray([0] * 20 + [1] * 40)
        if version == 2:
            schema.update(Offset=nbt.IntArray([100, 20, 300]), Palette=palette, BlockData=blocks,
                          Metadata=nbt.Compound(dict(zip(("WEOffsetX", "WEOffsetY", "WEOffsetZ"),
                                                         map(nbt.Int, (-4, -2, 7))))))
            return nbt.File(schema, root_name="Schematic")
        schema.update(Offset=nbt.IntArray([-4, -2, 7]),
                      Blocks=nbt.Compound(dict(Palette=palette, Data=blocks)),
                      Metadata=nbt.Compound({"WorldEdit": nbt.Compound(
                          {"Origin": nbt.IntArray([104, 22, 293])})}))
        return nbt.File({"Schematic": schema}, root_name="")

    def encode(self, root):
        stream = io.BytesIO()
        root.write(stream)
        return gzip.compress(stream.getvalue())

    def test_worldedit_min_origin_for_v2_and_v3(self):
        for version in (2, 3):
            with self.subTest(version=version):
                geometry, transform = stage8.read_schematic(self.encode(self.fixture(version)),
                                                           (-100, 80, -300))
                self.assertEqual(transform["clipboard_min"], (100, 20, 300))
                self.assertEqual(transform["clipboard_origin"], (104, 22, 293))
                self.assertEqual(transform["world_min"], (-104, 78, -293))
                self.assertEqual(geometry.world((1, 1, 2)), (-103, 79, -291))
                self.assertIsNone(geometry.spawn_rejection(geometry.local((-103, 79, -291))))
                self.assertIsNotNone(geometry.standing_rejection((1, 2, 2)))

    def test_reject_incomplete_offsets_entities_and_truncated_nbt(self):
        root = self.fixture(2)
        del root["Metadata"]["WEOffsetY"]
        with self.assertRaisesRegex(stage8.Rejected, "WEOffsetY"):
            stage8.read_schematic(self.encode(root), (0, 80, 0))
        root = self.fixture(3)
        root["Schematic"]["Entities"] = nbt.List[nbt.Compound]([nbt.Compound()])
        with self.assertRaisesRegex(stage8.Rejected, "nonempty Entities"):
            stage8.read_schematic(self.encode(root), (0, 80, 0))
        raw = gzip.decompress(self.encode(self.fixture(2)))
        with self.assertRaisesRegex(stage8.Rejected, "Truncated NBT"):
            stage8.read_schematic(gzip.compress(raw[:-1]), (0, 80, 0))


if __name__ == "__main__":
    unittest.main()
