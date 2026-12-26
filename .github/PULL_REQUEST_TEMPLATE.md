## Summary
Describe what changed and why.

## Changes
- List observable changes and affected platforms.

## Verification
- [ ] `python3 scripts/format.py`
- [ ] `./gradlew checkBoundaries :detekt`
- [ ] `./gradlew :shared:allTests`
- [ ] `./gradlew :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug`
- [ ] `./macosApp/build.sh test` (when touching `:core:*`, `:shared`, or `macosApp`)
- [ ] `swift test --package-path macosApp` (when touching Swift)
- [ ] Reviewed any domain ABI changes and migration impact

## Notes
Call out any architectural trade-offs, breaking changes, or follow-up work.
