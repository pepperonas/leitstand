## Summary

<!-- What does this change and why? -->

## Type of change

- [ ] Bug fix
- [ ] New feature
- [ ] Refactor
- [ ] Documentation
- [ ] CI / build

## Checklist

- [ ] `./gradlew :app:testDebugUnitTest` passes
- [ ] `./gradlew :app:lintDebug` passes (run it after the tests, not alongside)
- [ ] New behaviour comes with a test that fails without it
- [ ] User-visible texts are in `res/values/strings.xml` and `res/values-de/strings.xml`
- [ ] User-facing changes are in `CHANGELOG.md` and `CHANGELOG.de.md`
- [ ] Changes to the Mac helper: `cd mac && python3 -m pytest` passes
- [ ] No host names, addresses, keys or personal paths in code, tests or screenshots
