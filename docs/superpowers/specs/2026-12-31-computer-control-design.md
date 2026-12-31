# Screen, lock and sound of the Mac from the app

> **Changed the same day (0.35.0):** unlocking was asked for, tried on a real Mac and built after all. The user chooses between
> entering the password each time and keeping it encrypted on the phone. How: CLAUDE.md and mac/README.md.

Asked for and approved on 2026-12-31.

**Goal:** switch the screen off and on, lock the Mac, change the volume and mute it, from the host card.
**Not:** unlocking. macOS has no command for it; typing the password by simulated keys would be brittle, need the
accessibility permission and put the Mac's password into the app. macOS screen sharing is the way for that.

- **App:** the pencil on the host card makes room for one button, "Control", when the computer can do it (remembered per host).
  It opens a sheet: state, volume, mute, screen off/on, lock, and "Edit computer". Elsewhere the pencil stays.
- **Helper:** its own socket (`control.sock`, `serve --control`), because iTerm2 is silent exactly when the Mac is locked and
  busy. The same rule who may connect. The daemon does the work: locking needs the user's graphical session.
- **State is read, not assumed.** Every request has a number, every state names the last one done; the app holds what was
  tapped until then.
- macOS only for now.

Alternatives: requests on the existing bridge (dead whenever iTerm2 does not answer), one SSH command per tap (cannot lock,
slow start under load), five more buttons on the card (no room beside the name).
