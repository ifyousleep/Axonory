"""Check or normalize EditorConfig whitespace in tracked Kotlin and Swift sources."""
import argparse
import pathlib
import subprocess
import sys

parser = argparse.ArgumentParser()
parser.add_argument("--write", action="store_true")
args = parser.parse_args()
paths = subprocess.check_output(["git", "ls-files", "-z", "*.kt", "*.kts", "*.swift"])
failed = False
for name in paths.decode().split("\0"):
    if not name:
        continue
    path = pathlib.Path(name)
    if not path.exists():
        continue
    original = path.read_bytes()
    lines = original.decode().split("\n")
    normalized = ("\n".join(line.rstrip(" \t\r") for line in lines).rstrip("\n") + "\n").encode()
    if original != normalized:
        print(path)
        if args.write:
            path.write_bytes(normalized)
        else:
            failed = True
sys.exit(failed)
