"""Encode the synthetic Stage 6 platform for the worker smoke harness."""

import gzip
from pathlib import Path
import struct


TAG_END = b"\x00"
TAG_SHORT = 2
TAG_INT = 3
TAG_BYTE_ARRAY = 7
TAG_COMPOUND = 10
TAG_INT_ARRAY = 11


def named_tag(kind: int, name: str, payload: bytes) -> bytes:
    encoded = name.encode("ascii")
    return struct.pack(">BH", kind, len(encoded)) + encoded + payload


def write_smoke_schematic(path: Path) -> None:
    """Write an origin-aligned stone floor under all three fixture spawns."""
    # Clipboard bounds (0, 0, 0) through (10, 0, 10), inclusive.
    # The arena paste origin (0, 80, 0) places the floor at world Y=80.
    width, height, length = 11, 1, 11
    # Palette index zero is a one-byte VarInt. Sponge stores X fastest,
    # then Z, then Y. This fixture has only one block state throughout.
    blocks = bytes(width * height * length)
    # WorldEdit 7.2.9 calculates origin as Offset minus WEOffset.
    metadata = b"".join(
        named_tag(TAG_INT, f"WEOffset{axis}", struct.pack(">i", 0))
        for axis in "XYZ"
    ) + TAG_END
    nbt = named_tag(TAG_COMPOUND, "Schematic", b"".join((
        named_tag(TAG_INT, "Version", struct.pack(">i", 2)),
        named_tag(TAG_INT, "DataVersion", struct.pack(">i", 3700)),  # Minecraft 1.20.4
        named_tag(TAG_SHORT, "Width", struct.pack(">h", width)),
        named_tag(TAG_SHORT, "Height", struct.pack(">h", height)),
        named_tag(TAG_SHORT, "Length", struct.pack(">h", length)),
        named_tag(TAG_INT_ARRAY, "Offset", struct.pack(">4i", 3, 0, 0, 0)),
        named_tag(TAG_COMPOUND, "Metadata", metadata),
        named_tag(TAG_INT, "PaletteMax", struct.pack(">i", 1)),
        named_tag(TAG_COMPOUND, "Palette",
                  named_tag(TAG_INT, "minecraft:stone", struct.pack(">i", 0)) + TAG_END),
        named_tag(TAG_BYTE_ARRAY, "BlockData", struct.pack(">i", len(blocks)) + blocks),
        TAG_END,
    )))
    with path.open("xb") as output:
        output.write(gzip.compress(nbt, mtime=0))
