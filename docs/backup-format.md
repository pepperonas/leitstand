# The backup file of Leitstand

Settings → “Data and backup” writes and reads one JSON file (UTF-8, at most 32 MB). This page describes format version 1, so that
other programs can write it, too.

```json
{
  "format": "leitstand-backup",
  "version": 1,
  "created": "2026-12-30T10:00:00Z",
  "app": "0.37.0",
  "projects": "numbered",
  "computers": [{ "id": "32 hex digits", "name": "MacBook" }],
  "usage": {
    "columns": ["computer", "day", "tool", "model", "project", "input", "cacheRead", "cacheWrite5m", "cacheWrite1h",
                "output", "requests", "added", "changed", "removed"],
    "rows": [[0, "2026-12-30", "claude", "claude-opus-5-6", "Project 1", 1200, 350000, 0, 48000, 9100, 14, 220, 35, 60]]
  },
  "hosts": [{ "name": "MacBook", "address": "mac.example.com", "port": 22, "user": "alex" }],
  "agents": { "unattended": false, "commands": { "claude": "claude --model opus" } },
  "shortcuts": [{ "label": "Tests", "text": "Run all tests", "send": true }]
}
```

Only `format` and `version` are required.

| Field | Meaning |
|---|---|
| `computers[].id` | The helper's number for a computer and user (a hash). Leave it out if you do not know it: the app then asks which computer it is. |
| `usage.columns` | Names the columns of `rows`. All of them must be there, in any order; others are ignored. |
| `computer` | Position in `computers`, from 0. |
| `day` | Local date, `YYYY-MM-DD`. |
| `tool` | `claude`, `codex` or `agy`. |
| `model` | The provider's model name. `@long` or `@fast` after it marks requests that cost more. |
| `project` | Folder name, `Project 1`, … without names, `?` if there is none. |
| `input` | Without cached tokens. Reading and writing the cache have their own columns. |
| `added`, `changed`, `removed` | Lines of code. |

Costs are not in the file; the app works them out.

## What is never in it

Private keys, passwords, host keys, and anything written in a session. The app builds the file from a fixed list of fields, so a new
kind of data does not get in by itself. Names, addresses, start commands and shortcuts are text the user typed: an entry
that looks like it holds a password or key is left out, and the app says which. No filter knows every secret, so the app also shows the commands and shortcuts that are in the file.

## How it is read

- Nothing changes before the user has seen what is in the file and chosen. Start commands and shortcuts are
  not ticked beforehand.
- For a computer and a day, either the file or the phone counts, never both: the one that knows more. Reading a file twice, or an
  old one, changes nothing.
- A computer is the same if address, port and user are. New ones arrive without a key.
- Entries that make no sense are left out: unknown computers, days before 2020 or in the future, ports out of range.

## On your computers

With “Save automatically” the same file goes to `~/.local/share/leitstand/backup/leitstand-<phone>-<UTC time>.json` once a day,
readable only by you (folder 700, file 600). The newest three of each phone stay.
