"""Restore the pinned Riffwren build inputs from a local release source ZIP. No network access."""
import argparse
import hashlib
from pathlib import Path
import re
import stat
import sys
from zipfile import BadZipFile, ZipFile

ROOT = Path(__file__).resolve().parents[1]
ARCHIVE = "Riffwren-0.1.18-source.zip"
ARCHIVE_SHA256 = "ad219b01614c03296d99239e37293af5d2437a15103d4735970e8317d862034b"

# Only these paths may be written. Reuse the package and source checksum manifests.
GROUPS = (
    ("verification/engines.sha256", "engines/", r"libvlc-[\w-]+\.aar", 4),
    ("verification/runtime.sha256", "dependencies/runtime/", r"[\w.+-]+\.(?:aar|jar)", 22),
    ("verification/analysis.sha256", "dependencies/analysis/", r"[\w.+-]+\.jar", 5),
    ("third-party/jvm/SOURCES.txt", "third-party/jvm/", r"[\w.+-]+-sources\.jar", 22),
    ("third-party/analysis/SOURCES.txt", "", r"third-party/analysis/[\w.+-]+-sources\.jar", 5),
    ("third-party/UPSTREAM.sha256.txt", "", r"third-party/ndk/(?:r21e|r29)/[\w.+-]+\.tar\.gz", 24),
)


def pins(root):
    result = {}
    for manifest, prefix, pattern, expected_count in GROUPS:
        count = 0
        for line in (root / manifest).read_text(encoding="utf-8").splitlines():
            digest, name, *_ = line.split()
            if not re.fullmatch(pattern, name, re.ASCII):
                continue  # Mixed source indexes also list POM files and other metadata.
            relative = prefix + name
            if relative in result or not re.fullmatch(r"[0-9a-f]{64}", digest):
                raise ValueError(f"Invalid or duplicate pin for {relative}")
            result[relative] = digest
            count += 1
        if count != expected_count:
            raise ValueError(f"{manifest} has {count} matching entries, expected {expected_count}")
    return result


def sha256(stream):
    return hashlib.file_digest(stream, "sha256").hexdigest()


def destination(root, relative):
    """Reject symlinks and Windows junctions, including those in parent directories."""
    path = root
    for part in relative.split("/"):
        path = path / part
        try:
            info = path.lstat()
        except FileNotFoundError:
            continue
        if stat.S_ISLNK(info.st_mode) or getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
            raise ValueError(f"Refusing linked path {path}")
    return path


def missing_inputs(root, expected):
    missing = []
    for relative, digest in expected.items():
        path = destination(root, relative)
        if not path.exists():
            missing.append(relative)
            continue
        if not path.is_file():
            raise ValueError(f"Expected a regular file at {relative}")
        with path.open("rb") as stream:
            if sha256(stream) != digest:
                raise ValueError(f"Modified file {relative}. Move it aside before restoring the release copy.")
    return missing


def restore(root, archive, expected):
    with archive.open("rb") as stream:
        if sha256(stream) != ARCHIVE_SHA256:
            raise ValueError(f"Wrong SHA-256 for {archive.name}. Use the {ARCHIVE} release asset.")
        stream.seek(0)
        with ZipFile(stream) as z:
            if len(z.namelist()) != len(set(z.namelist())):
                raise ValueError("Duplicate archive members")
            missing = missing_inputs(root, expected)
            # Preflight every missing input before writing anything. Never extract arbitrary ZIP paths.
            for relative in missing:
                with z.open("Riffwren/" + relative) as member:
                    if sha256(member) != expected[relative]:
                        raise ValueError(f"Unexpected SHA-256 for {relative} in the archive")
            for relative in missing:
                data = z.read("Riffwren/" + relative)
                if hashlib.sha256(data).hexdigest() != expected[relative]:
                    raise ValueError(f"Archive changed while reading {relative}")
                path = destination(root, relative)
                path.parent.mkdir(parents=True, exist_ok=True)
                with path.open("xb") as output:
                    output.write(data)
    return len(missing)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    mode = cli.add_mutually_exclusive_group(required=True)
    mode.add_argument("archive", nargs="?", type=Path, help=f"local path to {ARCHIVE}")
    mode.add_argument("--check", action="store_true", help="verify installed inputs without changing files")
    args = cli.parse_args()
    try:
        expected = pins(ROOT)
        if args.archive:
            print(f"Restored {restore(ROOT, args.archive, expected)} files from the verified ZIP.")
        missing = missing_inputs(ROOT, expected)
        if missing:
            raise ValueError(f"{len(missing)} missing files, including {missing[0]}. "
                             f"Run python verification/setup_inputs.py <path-to-{ARCHIVE}>")
        print(f"Verified all {len(expected)} input checksums.")
    except (OSError, BadZipFile, KeyError, ValueError) as error:
        cli.exit(1, f"Setup failed. {error}\n")


if __name__ == "__main__":
    main()
