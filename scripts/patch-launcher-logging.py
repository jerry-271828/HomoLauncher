#!/usr/bin/env python3
"""Point PojavLauncher's downloaded Log4j configs at MCDownloader's directory."""
import argparse
import io
import struct
from pathlib import Path
from zipfile import ZipFile

JAR = Path(__file__).resolve().parents[1] / "entry/src/main/resources/resfile/launcher.jar"
CLASS = "net/kdt/pojavlaunch/PojavLauncher.class"


def recipe(directory):
    # This class has exactly one concat with two arguments, DIR_GAME_NEW and
    # logging.client.file.id. Leave the two bundled legacy config paths alone.
    value = b"\1/" + directory + b"\1"
    return b"\1" + struct.pack(">H", len(value)) + value


def patch(data):
    old, new = recipe(b""), recipe(b"assets/log_configs/")
    if data.count(old) + data.count(new) != 1 or b"log4j.configurationFile" not in data:
        raise ValueError("unknown PojavLauncher logging path, inspect its bootstrap methods")
    return data.replace(old, new)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    with ZipFile(JAR) as source:
        raw = source.read(CLASS)
        fixed = patch(raw)
        if raw == fixed:
            print("verified launcher Log4j path")
            return
        if args.check:
            raise SystemExit("run python3 scripts/patch-launcher-logging.py to update launcher.jar")
        output = io.BytesIO()
        with ZipFile(output, "w") as dest:
            for item in source.infolist():
                dest.writestr(item, fixed if item.filename == CLASS else source.read(item))
            dest.comment = source.comment
    staged = JAR.with_suffix(".jar.tmp")
    staged.write_bytes(output.getvalue())
    staged.replace(JAR)


if __name__ == "__main__":
    main()
