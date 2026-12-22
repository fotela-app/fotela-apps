#!/usr/bin/env python3
"""Check and write the licences of the libraries that ship in the Android app.

    python3 -I scripts/android-licences.py <libraries> <gradle home> > <file>

<libraries> has one `group:artifact:version` to a line. Each one's licence is read from the POM
Gradle downloaded with it (or its parent's), and has to be on the allow-list in deny.toml, the same
as for the Rust crates, or be accepted for that library in EXCEPTIONS: any other is an error, and so
is a library without one. A library that names several is under all of them, unless EITHER says it is
a choice. The output names every library with
its licence, then gives each licence text and notice once.
"""

import pathlib
import re
import sys
import tomllib
import xml.etree.ElementTree as ET
import zipfile

HERE = pathlib.Path(__file__).parent

# How POMs write the licences met so far. A name or address not here is an error to be looked at.
KNOWN = {
    "the apache software license, version 2.0": "Apache-2.0",
    "the apache license, version 2.0": "Apache-2.0",
    "apache license, version 2.0": "Apache-2.0",
    "apache-2.0": "Apache-2.0",
    "apache 2.0": "Apache-2.0",
    "lgpl-2.1-or-later": "LGPL-2.1-or-later",
}

# Offered under any one of the licences its POM names.
EITHER = {"net.java.dev.jna:jna"}

# Not on the list in deny.toml, and allowed for one library only, so that the next one under it is
# still looked at. BSD-3-Clause: permissive, attribution only; CameraX has libyuv under it. Accepted
# by the user on 2026-12-21.
EXCEPTIONS = {"androidx.camera:camera-core": {"BSD-3-Clause"}}

# Compiled into another library, which does not bring its licence text.
INSIDE = {
    "net.java.dev.jna:jna": ("libffi", "MIT", HERE / "libffi.txt"),
    "androidx.camera:camera-core": ("libyuv", "BSD-3-Clause", HERE / "libyuv.txt"),
}

TEXT = re.compile(r"(^|/)(licen[cs]e|notice|copying)[^/]*$", re.I)


def pom(files, coordinates):
    group, artifact, version = coordinates
    found = sorted(files.glob(f"{group}/{artifact}/{version}/*/{artifact}-{version}.pom"))
    if not found:
        sys.exit(f"no POM of {':'.join(coordinates)} in {files}")
    root = ET.parse(found[0]).getroot()
    return root, (root.tag.split("}")[0] + "}" if root.tag.startswith("{") else "")


def licences(files, coordinates):
    root, ns = pom(files, coordinates)
    names = [(e.findtext(f"{ns}name") or "").strip() for e in root.iterfind(f"{ns}licenses/{ns}license")]
    parent = root.find(f"{ns}parent")
    if not names and parent is not None:
        return licences(files, tuple(parent.findtext(ns + part).strip() for part in ("groupId", "artifactId", "version")))
    return names


def texts(files, coordinates):
    for archive in sorted(files.glob("/".join(coordinates) + "/*/*")):
        if archive.suffix in (".jar", ".aar") and not archive.stem.endswith(("-sources", "-javadoc")):
            with zipfile.ZipFile(archive) as z:
                for name in z.namelist():
                    if TEXT.search(name) and not name.endswith(".class"):
                        yield z.read(name).decode("utf-8", "replace").strip()


def inside_licence(library):
    """The licence whose text INSIDE has for this library."""
    return INSIDE.get(":".join(library[:2]), (None, None, None))[1]


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    libraries = [tuple(line.split(":")) for line in pathlib.Path(sys.argv[1]).read_text().split()]
    if not libraries:
        sys.exit("no libraries: the list is wrong")
    files = pathlib.Path(sys.argv[2]) / "caches/modules-2/files-2.1"
    allowed = tomllib.loads((HERE.parent / "deny.toml").read_text())["licenses"]["allow"]

    taken, by_text, refused = {}, {}, []
    for library in libraries:
        names = licences(files, library)
        known = [KNOWN.get(name.lower(), name) for name in names]
        name = ":".join(library[:2])
        choice = name in EITHER
        accepted = {*allowed, *EXCEPTIONS.get(name, ())}
        needed = [k for k in known if k in accepted][:1] if choice else known
        if not needed or any(k not in accepted for k in needed):
            refused.append(f"{':'.join(library)} ({(' or ' if choice else ' and ').join(names) or 'no licence named'})")
            continue
        taken[library] = needed
        for text in texts(files, library):
            by_text.setdefault(text, []).append(":".join(library[:2]))
    if refused:
        sys.exit("a licence that is not on the list in deny.toml:\n  " + "\n  ".join(refused))

    for name, (inside, licence, file) in INSIDE.items():
        if any(":".join(library[:2]) == name for library in libraries):
            if licence not in {*allowed, *EXCEPTIONS.get(name, ())}:
                sys.exit(f"{inside}, inside {name}, is {licence}")
            by_text.setdefault(file.read_text().strip(), []).append(f"{inside}, inside {name}")

    apache = next((t for t in by_text if "Apache License" in t and "END OF TERMS AND CONDITIONS" in t), None)
    if apache is None and any("Apache-2.0" in needed for needed in taken.values()):
        sys.exit("no library brings the text of Apache-2.0")
    missing = {k for library, needed in taken.items() for k in needed if k not in ("Apache-2.0", inside_licence(library))}
    if missing:
        sys.exit(f"add how the texts of {', '.join(sorted(missing))} are found")

    print("The libraries in the Android app, each used unchanged:\n")
    for library, needed in taken.items():
        print(f"  {':'.join(library)}  ({' and '.join(needed)})")
    line = "-" * 72
    for text, names in by_text.items():
        heading = "Every library above that is under Apache-2.0" if text == apache else ", ".join(dict.fromkeys(names))
        print(f"\n{line}\n{heading}\n{line}\n\n{text}")


main()
