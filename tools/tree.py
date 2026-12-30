#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Build TREE.md from the code that is actually on disk.

The file list, the relations and the stale/unmapped checks all come from the working tree,
so the document cannot claim a file that does not exist or hide one that does. The only human
input is docs/owners.yml: who owns which paths, and one line saying what each file is for.

Read the header of docs/owners.yml for the sidecar format.

Usage
  python3 tools/tree.py                 write TREE.md at the repo root
  python3 tools/tree.py --check         write nothing, exit 1 when TREE.md is out of date
  python3 tools/tree.py --stdout        print TREE.md instead of writing it

Exit status is 0 whenever TREE.md was produced. Problems with the sidecar are written into
TREE.md itself, not turned into a build failure, so this step can never block the app build.
"""

import argparse
import fnmatch
import os
import re
import subprocess
import sys

SIDECAR = "docs/owners.yml"
OUTPUT = "TREE.md"

SKIP_DIRS = {".git", "build", ".gradle", ".idea", "out", ".kotlin", ".cxx", "__pycache__"}

CODE_EXT = {".kt", ".java"}
TEXT_EXT = {".xml", ".kts", ".gradle", ".properties", ".yml", ".yaml", ".md", ".py",
            ".json", ".toml", ".pro", ".txt"}
# Files whose text is scanned for references to other files by path.
PATH_SCAN_EXT = {".yml", ".yaml", ".kts", ".gradle", ".properties", ".py", ".json", ".md", ".toml"}
# Files that name other files by path without meaning "depends on": they list everything.
PATH_SCAN_SKIP = {SIDECAR, OUTPUT, "README.md"}

MODIFIERS = (r"(?:(?:public|internal|private|protected|abstract|open|sealed|data|enum|"
             r"annotation|inline|value|const|lateinit|override|suspend|operator|infix|"
             r"tailrec|external|actual|expect)\s+)*")
KOTLIN_DECL = re.compile(
    r"^" + MODIFIERS + r"(?:fun\s+interface|class|object|interface|fun|val|var|typealias)\s+([A-Za-z_]\w*)",
    re.MULTILINE)
JAVA_DECL = re.compile(
    r"^\s*(?:(?:public|protected|private|abstract|final|static|sealed)\s+)*"
    r"(?:class|interface|enum|record)\s+([A-Za-z_]\w*)",
    re.MULTILINE)
KOTLIN_IMPORT = re.compile(r"^import\s+([A-Za-z_][\w.]*)", re.MULTILINE)
XML_NAME = re.compile(r'android:name\s*=\s*"([^"]+)"')
# Every name a file declares anywhere, member or local: if a file has its own `fmt`, the
# `fmt` in another file is not the one it is using.
ANY_DECL = re.compile(r"\b(?:val|var|fun|class|object|interface|typealias)\s+([A-Za-z_]\w*)")

ANNOTATIONS = re.compile(r"^@[A-Za-z_]\w*(?:\([^)]*\))?\s*", re.MULTILINE)


# ---------------------------------------------------------------- files on disk

def git_files(root):
    try:
        out = subprocess.run(["git", "-C", root, "ls-files", "-z"],
                             capture_output=True, check=True).stdout
    except Exception:
        return None
    names = [n for n in out.decode("utf-8", "replace").split("\0") if n]
    return sorted(names) or None


def walk_files(root):
    found = []
    for base, dirs, files in os.walk(root):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for name in sorted(files):
            full = os.path.join(base, name)
            found.append(os.path.relpath(full, root).replace(os.sep, "/"))
    return sorted(found)


def read_text(root, rel):
    try:
        with open(os.path.join(root, rel), "rb") as fh:
            raw = fh.read()
    except OSError:
        return None
    if b"\0" in raw[:8000]:
        return None
    try:
        return raw.decode("utf-8")
    except UnicodeDecodeError:
        return raw.decode("utf-8", "replace")


# ---------------------------------------------------------------- the sidecar

def unquote(value):
    value = value.strip()
    if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
        return value[1:-1]
    return value


def split_kv(text):
    key, sep, value = text.partition(":")
    if not sep:
        return None, None
    return key.strip(), unquote(value)


def parse_sidecar(text):
    """Parse exactly the shape documented in docs/owners.yml. Anything else is an error."""
    errors = []
    areas = []
    files = {}
    section = None
    area = None
    entry = None

    for number, raw in enumerate(text.splitlines(), 1):
        line = raw.rstrip()
        if not line.strip():
            continue
        stripped = line.lstrip(" ")
        indent = len(line) - len(stripped)
        if stripped.startswith("#"):
            continue
        if "\t" in line[:indent + 1]:
            errors.append("line %d: tabs are not allowed, use two spaces" % number)
            continue

        if indent == 0:
            key, value = split_kv(stripped)
            area, entry = None, None
            if key in ("areas", "files") and not value:
                section = key
            elif key in ("version", "title", "note"):
                section = None
            else:
                errors.append("line %d: unexpected top-level line" % number)
            continue

        if section == "areas":
            if indent == 2 and stripped.startswith("- "):
                key, value = split_kv(stripped[2:])
                if key != "id" or not value:
                    errors.append("line %d: an area starts with '- id: <name>'" % number)
                    area = None
                    continue
                area = {"id": value, "title": "", "owner": "", "paths": []}
                areas.append(area)
                continue
            if area is None:
                errors.append("line %d: an entry before any '- id:'" % number)
                continue
            if indent >= 4 and stripped.startswith("- "):
                area["paths"].append(unquote(stripped[2:]))
                continue
            key, value = split_kv(stripped)
            if key in ("title", "owner") and value:
                area[key] = value
            elif key == "paths" and not value:
                pass
            else:
                errors.append("line %d: unknown area field %r" % (number, key))
            continue

        if section == "files":
            if indent == 2:
                key, value = split_kv(stripped)
                if not key:
                    errors.append("line %d: expected a path" % number)
                    entry = None
                    continue
                entry = {"purpose": value or "", "owner": ""}
                files[key] = entry
                continue
            if entry is None:
                errors.append("line %d: an entry before any path" % number)
                continue
            key, value = split_kv(stripped)
            if key in ("purpose", "owner"):
                entry[key] = value
            else:
                errors.append("line %d: unknown file field %r" % (number, key))
            continue

        errors.append("line %d: line outside of 'areas:' or 'files:'" % number)

    for area in areas:
        if not area["paths"]:
            errors.append("area %r has no paths" % area["id"])
    return areas, files, errors


def matches(pattern, path):
    if pattern.endswith("/**"):
        return path == pattern[:-3] or path.startswith(pattern[:-3] + "/")
    if pattern.endswith("/"):
        return path.startswith(pattern)
    return fnmatch.fnmatchcase(path, pattern)


# ---------------------------------------------------------------- relations

def strip_comments(text):
    """Drop comments and string literals, so a name inside a sentence is not read as a use."""
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.DOTALL)
    text = re.sub(r"(?m)//[^\n]*", " ", text)
    text = re.sub(r'"(?:\\.|[^"\\])*"', '""', text)
    return text


def declarations(rel, text):
    """Top-level names other files can see. A private declaration is not one of them."""
    text = ANNOTATIONS.sub("", text)
    pattern = KOTLIN_DECL if rel.endswith(".kt") else JAVA_DECL
    names = set()
    for match in pattern.finditer(text):
        if re.search(r"\bprivate\b", match.group(0)):
            continue
        name = match.group(1)
        if len(name) < 2:
            continue
        names.add(name)
    return sorted(names)


def build_symbols(files, texts):
    """symbol -> list of files that declare it (a symbol in two files is ambiguous)."""
    symbols = {}
    for rel in files:
        if os.path.splitext(rel)[1] not in CODE_EXT:
            continue
        text = texts.get(rel)
        if text is None:
            continue
        for name in declarations(rel, text):
            symbols.setdefault(name, []).append(rel)
    return symbols


def local_names(rel, text):
    return set(ANY_DECL.findall(strip_comments(text)))


def relations(files, texts, symbols):
    """{file: {other_file: set(symbols)}} for code, XML components and path mentions."""
    edges = {rel: {} for rel in files}
    own = {rel: local_names(rel, texts[rel]) for rel in files
           if os.path.splitext(rel)[1] in CODE_EXT and texts.get(rel) is not None}

    def add(src, dst, why):
        if src == dst or dst not in edges:
            return
        edges[src].setdefault(dst, set()).add(why)

    # 1. code: one file names a symbol another file declares, or imports it.
    for rel in files:
        if os.path.splitext(rel)[1] not in CODE_EXT:
            continue
        text = texts.get(rel)
        if text is None:
            continue
        body = strip_comments(text)
        mine = own.get(rel, set())
        for name, owners in symbols.items():
            if rel in owners or len(owners) > 1 or name in mine:
                continue
            if re.search(r"\b%s\b" % re.escape(name), body):
                add(rel, owners[0], name)
        for imported in KOTLIN_IMPORT.findall(body):
            name = imported.rsplit(".", 1)[-1]
            owners = symbols.get(name)
            if owners and len(owners) == 1 and owners[0] != rel:
                add(rel, owners[0], "import " + name)

    # 2. XML: the manifest names components by class.
    for rel in files:
        if not rel.endswith(".xml"):
            continue
        text = texts.get(rel)
        if text is None:
            continue
        for value in XML_NAME.findall(text):
            name = value.rsplit(".", 1)[-1].lstrip(".")
            owners = symbols.get(name)
            if owners and len(owners) == 1:
                add(rel, owners[0], name)

    # 3. config and docs: a file spells out the path of another file.
    known = [rel for rel in files if rel not in PATH_SCAN_SKIP]
    for rel in files:
        if os.path.splitext(rel)[1] not in PATH_SCAN_EXT or rel in PATH_SCAN_SKIP:
            continue
        text = texts.get(rel)
        if text is None:
            continue
        for other in known:
            if other == rel:
                continue
            if other in text:
                add(rel, other, "path")
                continue
            tail = "/".join(other.split("/")[-2:])
            if len(tail) >= 8 and tail in text:
                add(rel, other, "path")
    return edges


# ---------------------------------------------------------------- rendering

def tree_lines(files, owner_of):
    """Draw the folder tree, collapsing a folder that holds a single folder into one line."""
    root = {}
    for rel in files:
        node = root
        parts = rel.split("/")
        for part in parts[:-1]:
            node = node.setdefault(part + "/", {})
        node[parts[-1]] = None

    out = []

    def walk(node, prefix, path):
        items = sorted(node.items(), key=lambda kv: (kv[1] is None, kv[0].lower()))
        for index, (name, child) in enumerate(items):
            last = index == len(items) - 1
            branch = "└── " if last else "├── "
            here = path + name
            if child is None:
                area = owner_of.get(here, "")
                tag = "  `%s`" % area if area else "  **UNMAPPED**"
                out.append(prefix + branch + name + tag)
                continue
            while len(child) == 1:
                only, grandchild = next(iter(child.items()))
                if grandchild is None:
                    break
                name = name + only
                here = here + only
                child = grandchild
            out.append(prefix + branch + name)
            walk(child, prefix + ("    " if last else "│   "), here)

    walk(root, "", "")
    return out


def short_names(files):
    """The shortest name that still picks out one file: the file name, or the path when it repeats."""
    base = {}
    for rel in files:
        base.setdefault(rel.rsplit("/", 1)[-1], []).append(rel)
    return {rel: (rel.rsplit("/", 1)[-1] if len(base[rel.rsplit("/", 1)[-1]]) == 1 else rel)
            for rel in files}


def cell(text, limit=150):
    text = " ".join(text.split())
    if len(text) > limit:
        text = text[:limit - 1].rstrip() + "…"
    return text.replace("|", "\\|")


def render(root, files, texts, areas, sidecar, sidecar_errors):
    owner_of = {}
    conflicts = {}
    for rel in files:
        override = sidecar.get(rel, {}).get("owner")
        hits = [a["id"] for a in areas if any(matches(p, rel) for p in a["paths"])]
        if override:
            owner_of[rel] = override
        elif len(hits) == 1:
            owner_of[rel] = hits[0]
        elif len(hits) > 1:
            owner_of[rel] = "CONFLICT"
            conflicts[rel] = hits

    short = short_names(files)
    symbols = build_symbols(files, texts)
    edges = relations(files, texts, symbols)

    unmapped_purpose = [r for r in files if not sidecar.get(r, {}).get("purpose")]
    unmapped_owner = [r for r in files if r not in owner_of]
    stale = sorted(set(sidecar) - set(files))

    used_by = {rel: {} for rel in files}
    for src, targets in edges.items():
        for dst, why in targets.items():
            used_by[dst].setdefault(src, set()).update(why)

    lines = []
    add = lines.append

    add("# TREE.md — the map of this repository")
    add("")
    add("Generated by `tools/tree.py` from the files that are actually on disk plus "
        "`docs/owners.yml`.")
    add("Do not edit this file by hand: the next push overwrites it. To change a purpose or an "
        "owner, edit `docs/owners.yml`.")
    add("")
    add("| | |")
    add("|---|---|")
    add("| files | %d |" % len(files))
    add("| areas | %d |" % len(areas))
    add("| files with no purpose | %d |" % len(unmapped_purpose))
    add("| files with no owner | %d |" % len(unmapped_owner))
    add("| files claimed by two areas | %d |" % len(conflicts))
    add("| sidecar entries for files that are gone | %d |" % len(stale))
    add("| sidecar errors | %d |" % len(sidecar_errors))
    add("")

    if sidecar_errors:
        add("## Sidecar errors — fix these in `docs/owners.yml`")
        add("")
        add("`docs/owners.yml` could not be read completely, so ownership below is "
            "incomplete until it is fixed.")
        add("")
        for error in sidecar_errors:
            add("- " + error)
        add("")

    if conflicts:
        add("## Two areas claim the same file — stop and settle it")
        add("")
        for rel in sorted(conflicts):
            add("- `%s`: %s" % (rel, ", ".join(conflicts[rel])))
        add("")

    if stale:
        add("## Stale sidecar entries — the file is gone")
        add("")
        for rel in stale:
            add("- `%s`" % rel)
        add("")

    if unmapped_purpose or unmapped_owner:
        add("## UNMAPPED — real files with no entry in docs/owners.yml")
        add("")
        add("Whoever added the file adds its entry in the same push.")
        add("")
        for rel in unmapped_purpose:
            add("- `%s` — no purpose" % rel)
        for rel in unmapped_owner:
            add("- `%s` — no owner area" % rel)
        add("")

    add("## The tree")
    add("")
    add("```")
    lines.extend(tree_lines(files, owner_of))
    add("```")
    add("")

    add("## Areas")
    add("")
    add("| area | owner | what it is | files |")
    add("|---|---|---|---|")
    for area in areas:
        count = len([r for r in files if owner_of.get(r) == area["id"]])
        add("| `%s` | %s | %s | %d |" % (area["id"], area.get("owner") or "—",
                                          cell(area.get("title") or "—"), count))
    add("")

    add("## Files")
    add("")
    add("`depends on` and `used by` are found by reading the code: a file depends on another "
        "when it names a class, object or function that file declares, imports it, or spells out "
        "its path. Names declared in more than one file are left out, so the map never guesses.")
    add("")
    add("| file | purpose | owner area | depends on | used by |")
    add("|---|---|---|---|---|")
    for rel in files:
        entry = sidecar.get(rel, {})
        purpose = entry.get("purpose") or "**UNMAPPED**"
        owner = owner_of.get(rel)
        if entry.get("owner"):
            owner = "`%s` (this file)" % entry["owner"]
        elif owner == "CONFLICT":
            owner = "**CONFLICT** " + ", ".join(conflicts.get(rel, []))
        elif not owner:
            owner = "**UNMAPPED**"
        else:
            owner = "`%s`" % owner
        deps = sorted(short[d] for d in edges[rel])
        users = sorted(short[u] for u in used_by[rel])
        add("| `%s` | %s | %s | %s | %s |" % (
            rel, cell(purpose), owner,
            cell(", ".join(deps), 100) if deps else "—",
            cell(", ".join(users), 100) if users else "—"))
    add("")

    add("## Edges")
    add("")
    add("Every relation above, one line each, so a change can be traced outward by hand.")
    add("")
    any_edge = False
    for rel in files:
        if not edges[rel]:
            continue
        any_edge = True
        for dst in sorted(edges[rel]):
            add("- `%s` → `%s` (%s)" % (short[rel], short[dst], ", ".join(sorted(edges[rel][dst]))))
    if not any_edge:
        add("- none")
    add("")
    return "\n".join(lines)


# ---------------------------------------------------------------- main

def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                        help="repository root (default: the folder above tools/)")
    parser.add_argument("--check", action="store_true", help="write nothing, exit 1 when stale")
    parser.add_argument("--stdout", action="store_true", help="print TREE.md instead of writing")
    args = parser.parse_args(argv)

    root = os.path.abspath(args.root)
    files = walk_files(root)
    files = [f for f in files if not f.startswith(SKIP_DIRS_TUPLE)]
    texts = {rel: read_text(root, rel) for rel in files}

    sidecar_path = os.path.join(root, SIDECAR)
    areas, sidecar, sidecar_errors = [], {}, []
    if os.path.exists(sidecar_path):
        with open(sidecar_path, "r", encoding="utf-8") as fh:
            areas, sidecar, sidecar_errors = parse_sidecar(fh.read())
    else:
        sidecar_errors.append("%s is missing" % SIDECAR)

    document = render(root, files, texts, areas, sidecar, sidecar_errors)
    if not document.endswith("\n"):
        document += "\n"

    if args.stdout:
        sys.stdout.write(document)
        return 0

    target = os.path.join(root, OUTPUT)
    previous = None
    if os.path.exists(target):
        with open(target, "r", encoding="utf-8") as fh:
            previous = fh.read()

    if args.check:
        if previous != document:
            sys.stderr.write("%s is out of date; run python3 tools/tree.py\n" % OUTPUT)
            return 1
        sys.stdout.write("%s is up to date\n" % OUTPUT)
        return 0

    if previous != document:
        with open(target, "w", encoding="utf-8") as fh:
            fh.write(document)
        sys.stdout.write("wrote %s (%d files)\n" % (OUTPUT, len(files)))
    else:
        sys.stdout.write("%s unchanged (%d files)\n" % (OUTPUT, len(files)))

    if sidecar_errors:
        sys.stdout.write("%d sidecar error(s) written into %s\n" % (len(sidecar_errors), OUTPUT))
    return 0


SKIP_DIRS_TUPLE = tuple(d + "/" for d in SKIP_DIRS)

if __name__ == "__main__":
    sys.exit(main())
