"""Project folders inside the user's home, and what is typed into a new tab.

Pure path logic, no iTerm2: ``server.py`` uses it for ``dirs`` and ``launch``. Every path is
expanded (``~``), resolved (symlinks, ``..``) and must lie inside the home directory.
"""
from __future__ import annotations

import os
import stat
import unicodedata

from .protocol import ProtocolError

MAX_DIRS = 500
MAX_COMMAND = 500
MAX_FOLDER_NAME = 200


def user_home() -> str:
    return os.path.realpath(os.path.expanduser("~"))


def _has_control(s: str) -> bool:
    # Typed into a shell, a control character is a keystroke (^U kills the line, ^C cancels,
    # ESC starts a sequence), even inside quotes: never let one through. Format characters (Cf:
    # U+202E right-to-left override, zero-width spaces) make a name read as something else.
    return any(unicodedata.category(ch) in ("Cc", "Cf") for ch in s)


def _encodable(s: str) -> bool:
    # A lone surrogate (from JSON, or an undecodable file name) is no real path.
    try:
        s.encode("utf-8")
    except UnicodeEncodeError:
        return False
    return True


def _inside(path: str, home: str) -> bool:
    return path == home or path.startswith(home.rstrip(os.sep) + os.sep)


def resolve_dir(path: object, home: str) -> str:
    """The real path of an existing folder inside ``home``.

    ``bad_request``: not a non-empty string, a control character, ``~user``, or relative.
    ``outside_home``: resolves (after symlinks) outside ``home``. ``no_such_dir``: missing or
    not a folder."""
    if not isinstance(path, str) or not path:
        raise ProtocolError("bad_request", "path must be a non-empty string")
    if not _encodable(path):
        raise ProtocolError("bad_request", "path is not valid UTF-8")
    if _has_control(path):
        raise ProtocolError("bad_request", "path contains a control or format character")
    real_home = os.path.realpath(home)
    if path == "~":
        path = real_home
    elif path.startswith("~/"):
        path = os.path.join(real_home, path[2:])
    elif path.startswith("~"):
        raise ProtocolError("bad_request", "only '~' of the current user is expanded")
    if not os.path.isabs(path):
        raise ProtocolError("bad_request", "path must be absolute or start with '~'")
    real = os.path.realpath(path)
    if not _inside(real, real_home):
        raise ProtocolError("outside_home", "path is outside the home directory")
    if "\\" in real:
        # iTerm2 evaluates \(…) in a profile's custom directory (an interpolated string) and
        # documents no escape for it, so such a folder cannot be the start folder.
        raise ProtocolError("bad_request", "folder names with a backslash cannot be used")
    if not os.path.isdir(real):
        raise ProtocolError("no_such_dir", "no such folder")
    return real


def _hidden(entry: os.DirEntry) -> bool:
    if entry.name.startswith("."):
        return True
    try:
        flags = getattr(entry.stat(follow_symlinks=True), "st_flags", 0)
    except OSError:
        return True
    return bool(flags & getattr(stat, "UF_HIDDEN", 0))


def list_dirs(base: object, home: str) -> tuple[str, list[tuple[str, str]], bool]:
    """The resolved ``base``, its direct, visible sub-folders as (name, path), sorted by name
    without regard to case, at most ``MAX_DIRS``, and whether the list was cut. Symlinks are
    followed, but only to folders inside ``home``; names with control or format characters or
    that are not valid UTF-8 are left out (they could not be launched)."""
    real = resolve_dir(base, home)
    real_home = os.path.realpath(home)
    found: list[tuple[str, str]] = []
    try:
        entries = list(os.scandir(real))
    except OSError:
        raise ProtocolError("no_such_dir", "folder cannot be read") from None
    for e in entries:
        if not _encodable(e.name) or _has_control(e.name) or _hidden(e):
            continue
        try:
            if not e.is_dir(follow_symlinks=True):
                continue
        except OSError:
            continue
        if "\\" in e.name:
            continue
        if e.is_symlink():
            target = os.path.realpath(e.path)
            if not _inside(target, real_home) or "\\" in target:
                continue
        found.append((e.name, os.path.join(real, e.name)))
    found.sort(key=lambda t: (t[0].casefold(), t[0]))
    return real, found[:MAX_DIRS], len(found) > MAX_DIRS


def create_dir(parent: object, name: object, home: str) -> str:
    """Creates a visible sub-folder (or relative sub-path like ``a/b``) inside ``parent`` (which
    must resolve inside ``home``) and returns its resolved path.

    Refuses empty names, ``.``/``..`` traversal, hidden dot-folders, backslashes, control/format
    characters, symlinks escaping ``home``, and existing non-directory files (``already_exists``).
    """
    real_parent = resolve_dir(parent, home)
    real_home = os.path.realpath(home)
    if not isinstance(name, str):
        raise ProtocolError("bad_request", "name must be a non-empty string")
    trimmed = name.strip().strip("/")
    if not trimmed or len(trimmed) > MAX_FOLDER_NAME:
        raise ProtocolError("bad_request", "invalid folder name")
    if not _encodable(trimmed) or _has_control(trimmed) or "\\" in trimmed:
        raise ProtocolError("bad_request", "folder name contains invalid characters")
    if name.strip().startswith("/") or name.strip().startswith("~"):
        raise ProtocolError("bad_request", "folder name must be relative to the current folder")
    parts = trimmed.split("/")
    for seg in parts:
        if not seg or seg in (".", "..") or seg.startswith("."):
            raise ProtocolError("bad_request", "folder name must not be hidden or contain '..'")
    cur = real_parent
    for seg in parts:
        nxt = os.path.join(cur, seg)
        if os.path.lexists(nxt):
            resolved = os.path.realpath(nxt)
            if not _inside(resolved, real_home) or "\\" in resolved:
                raise ProtocolError("outside_home", "path is outside the home directory")
            if not os.path.isdir(resolved):
                raise ProtocolError("already_exists", "a file with that name already exists")
            cur = resolved
        else:
            try:
                os.mkdir(nxt, 0o755)
            except FileExistsError:
                resolved = os.path.realpath(nxt)
                if not os.path.isdir(resolved):
                    raise ProtocolError("already_exists", "a file with that name already exists") from None
                cur = resolved
            except OSError as e:
                raise ProtocolError("bad_request", f"cannot create folder: {type(e).__name__}") from None
            else:
                cur = os.path.realpath(nxt)
                if not _inside(cur, real_home):
                    raise ProtocolError("outside_home", "path is outside the home directory")
    return resolve_dir(cur, home)


def check_command(command: object) -> str:
    if not isinstance(command, str):
        raise ProtocolError("bad_request", "'command' must be a string")
    if len(command) > MAX_COMMAND:
        raise ProtocolError("bad_request", f"'command' is longer than {MAX_COMMAND} characters")
    if _has_control(command):
        raise ProtocolError("bad_request", "'command' contains a control character")
    return command


def plain(path: str) -> bool:
    """Whether a path may become a tab's folder: iTerm2 reads ``\\(…)`` in it as something to evaluate."""
    return "\\" not in path and _encodable(path) and not _has_control(path)


def typed_text(command: str) -> str:
    """What is typed into the new tab: only the command and Enter, nothing for an empty one. The
    folder is never typed; the tab starts in it (initial working directory)."""
    return command + "\n" if command.strip() else ""
