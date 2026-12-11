#!/usr/bin/env python3
"""Regression test: forge.py must read .forge files through virtual RomFS paths."""
import os
import struct
import sys
import tempfile
from pathlib import Path

TOOLS = Path(__file__).resolve().parents[2] / "gfx" / "tools"
sys.path.insert(0, str(TOOLS))
import forge  # noqa: E402

HEADER = struct.Struct("<8sQQQ")
ENTRY = struct.Struct("<QQIHBB")


def make_image(path: Path, name: bytes, payload: bytes) -> None:
    index = (
        ENTRY.pack(1, 1, 0, 0, 0, 0)
        + ENTRY.pack(HEADER.size, len(payload), 0, len(name), 1, 0)
        + name
    )
    index_offset = HEADER.size + len(payload)
    path.write_bytes(
        HEADER.pack(b"DMROMFS1", index_offset, len(index), 2) + payload + index
    )


def main() -> None:
    payload = b"scimitar\0"
    with tempfile.TemporaryDirectory() as directory:
        root = Path(directory)
        image = root / "RomFS.img"
        make_image(image, b"DataNX.forge", payload)

        # This path resolves to a file inside RomFS.img, not a host filesystem file.
        virtual_path = os.fspath(image) + "/DataNX.forge"
        assert list(forge.shader_blocks(virtual_path, virtual_path)) == []

        # Ordinary extracted files must continue to use the normal filesystem path.
        ordinary = root / "DataNX.forge"
        ordinary.write_bytes(payload)
        assert list(forge.shader_blocks(os.fspath(ordinary), os.fspath(ordinary))) == []

    print("forge.py: virtual RomFS and ordinary .forge reads passed")


if __name__ == "__main__":
    main()
