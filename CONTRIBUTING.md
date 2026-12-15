# Contributing

Issues and pull requests are welcome.

- **Bugs:** say which phone and Android version, which app version (Settings → About), whether
  it happened in the SSH terminal or in the iTerm2 mirror, and, for the mirror, the iTerm2 version
  on the Mac. Leave out host names, addresses and keys.
- **Code:** `./gradlew :app:testDebugUnitTest` and then `./gradlew :app:lintDebug` must pass. New
  behaviour comes with a test that fails without it. Every user-visible text goes into
  `res/values/strings.xml` **and** `res/values-de/strings.xml`.
- **Mac helper** (`mac/`): `cd mac && python3 -m pytest`. The helper must never listen on a
  network port and never act outside the user's home folder.
- **Changelog:** user-facing changes go into `CHANGELOG.md` and `CHANGELOG.de.md`, under the same
  headings (`ChangelogTest` compares them).
- **Generated files:** icons, banner and screenshots come from `scripts/art.py` and
  `ScreenshotTest`, the README numbers from `scripts/update-badges.py`. Change the source, then
  run the script; do not edit the output by hand.
- **Scope:** Leitstand has no ads, no tracking and no account, and that stays. The only network
  access besides your own SSH hosts is the update check, which can be switched off.

Security problems: please do not open a public issue, see [SECURITY.md](SECURITY.md).

By contributing you agree that your contribution is licensed under the [MIT License](LICENSE).
Everyone taking part follows the [code of conduct](CODE_OF_CONDUCT.md).
