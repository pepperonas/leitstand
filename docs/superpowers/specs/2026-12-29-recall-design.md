# Sessions back after a restart (`recall`)

Approved on 2026-12-29.

**Why:** a macOS update restarts the Mac; every iTerm2 tab and the agent in it ends. The conversations
stay on disk. The phone should bring the tabs back with one tap.

**Goals:** the host shows what was open before; a list with check marks (agents on, shells off); one tap
opens a tab per entry in its folder, with the agent continuing *its* conversation; dismiss.
**Non-goals:** running programs, window layout, scrollback, Fire (stays off), tmux on Linux, opening
anything without a tap.

**Approaches:** (a) the helper keeps a record, chosen; (b) iTerm2's own window restoration brings back
empty shells without agents; (c) reopen everything by itself starts many agents nobody needs any more.

## Helper
- `recall.py`, class `Recaller`, in the daemon, looks every 30 s; state `recall.json` (0600).
- Which conversation: never guessed. Claude Code: `~/.claude/sessions/<pid>.json`; Codex: `logs_2.sqlite`
  (process → thread) checked against the rollout's first line; Antigravity: the conversation's lock file the
  process holds open. Unknown → the agent's own picker (`claude --resume`, `codex resume`).
- Lost means: the connection to iTerm2 is a new one and the entry is not there any more. A tab closed while
  connected is forgotten after 3 minutes; the delay covers tabs that die one by one while a Mac shuts down.
- An entry leaves the list when its conversation is open again, when it is reopened, dismissed, or after 30 days.
- Commands are built here from the tool, a checked id and a short list of known flags, never sent by the phone.
- Protocol: cap `recall`; message `lost` `{items:[{id,tool,title,cwd,exact}],seen}` after `tabs`, only on change;
  requests `recall` `{ids,req}` → `recalled` `{opened,failed}`, `forget` `{req}` → `forgotten`.

## App
- A row under the host's tab list header: "7 sessions from before …" → sheet with check marks,
  "Restore n" and "Dismiss". Hidden while there is nothing to restore or the helper is older.
