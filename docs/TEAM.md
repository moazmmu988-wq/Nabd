# docs/TEAM.md — how we work on نَبْض without stepping on each other

Several workers (agents) build this app at the same time. This page is the rule set. The map that
follows from it is [`TREE.md`](../TREE.md), and the file it is built from is
[`docs/owners.yml`](owners.yml).

## The two files that hold the map

- **`docs/owners.yml`** — the only file we edit by hand. It says which paths belong to which
  area, who owns the area, and one line saying what each file is for.
- **`TREE.md`** — generated. The folder tree with an owner on every file, and a table of every
  file with its purpose, its owner, what it depends on and what uses it. Written by
  `tools/tree.py`, committed by CI on every push.

Never edit `TREE.md` by hand. The next push overwrites it, and a hand edit is a lie the generator
has to erase.

## The areas

[`docs/SPLIT.md`](SPLIT.md) is the working split: the owners and the exact files each one holds,
plus the shared list that goes through main. Two of them do not write app code: `tests` writes the
proof, and `verification` owns no files and proves a build on a real Android.

Each area in `docs/owners.yml` is a set of paths and one owner. The current split is in `docs/owners.yml`; the table
in `TREE.md` shows it with file counts. In short:

| area | owns |
|---|---|
| `orb-and-design` | the orb, the splash, the palette, the home screen, `res/` |
| `overlay-and-voice` | the floating orb service, the cursor, the mic, the speaker, the wake word |
| `execution` | the accessibility service, app knowledge, Settings screens, device state, lessons |
| `brain` | commands, numbers, Gemini, the store, the timer service, notifications, the log |
| `app-shell` | `MainActivity`, the two manifests |
| `tests` | every test, the debug harness and the debug bridge |
| `shared` | build files, CI, `keys/`, `docs/`, `tools/`, `README.md`. Owned by main |

## The rules

1. **One owner per file.** A worker edits only the files of the areas it owns. Do not edit another
   area's files, not even to fix a typo: say what is wrong and ask.
2. **Anything shared is requested through main.** Build files, CI, the manifests, `keys/`, and
   the two files that hold the map are `shared`. Main changes them or says who does.
3. **A new file is documented in the same push that adds it.** Add its path to an area's `paths`
   and a line under `files:`. If you do not, `TREE.md` shows it as **UNMAPPED** and the next
   worker sees a file nobody owns.
4. **A deleted file loses its entry in the same push.** Otherwise it shows up as a **stale**
   entry, and the map starts describing a repository that no longer exists.
5. **Two areas must never claim the same file.** If they do, `TREE.md` reports a **CONFLICT** at
   the top. Stop, do not pick a side, and ask main to reassign it.
6. **Pull before you push.** `git pull --rebase` first. If the push is rejected, rebase and push
   again; never force-push `main`.
7. **Run the generator before you commit.** `python3 tools/tree.py` then `git add TREE.md`.
   CI does it anyway, but doing it locally means you see the UNMAPPED and CONFLICT sections
   before anyone else does.

## How the relations are found

`tools/tree.py` reads the code, it does not trust a list:

- a Kotlin or Java file depends on another when it names a class, object, interface, function or
  value the other file declares at the top level, or imports it;
- a name declared in two files is ambiguous and is left out, and a name a file declares itself is
  never counted as a use of someone else's;
- the manifest's `android:name` entries point at the components they name;
- a build or CI file depends on a file whose path it spells out.

That is why the map can be trusted after a refactor: rename a class and the edges move with it.

## The generator and CI

- `tools/tree.py` uses the Python standard library only. It has no dependency on Gradle, the
  Android SDK or the network, so it runs anywhere.
- `.github/workflows/tree.yml` runs it on every push to `main` and commits `TREE.md` back with
  `[skip ci]`.
- That workflow is separate from `build.yml` and every step in it is allowed to fail. **A broken
  map never blocks an APK.** If the generator cannot run, the build is unaffected and `TREE.md`
  stays as it was; the next good push regenerates it.
- Locally: `python3 tools/tree.py` writes the file, `python3 tools/tree.py --check` exits non-zero
  when it is out of date, `python3 tools/tree.py --stdout` prints it without writing.

## When the map is wrong

The map is only as good as `docs/owners.yml`. If a purpose line is stale, fix the line in the
same push that made it stale. If a file exists that the map does not know, the map says so
instead of hiding it, and the fix is one entry.
