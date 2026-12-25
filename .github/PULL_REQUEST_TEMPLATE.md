## Summary
Describe what changed and why.

## Changes
- 

## Verification
- [ ] `./gradlew checkBoundaries`
- [ ] `./gradlew :shared:allTests`
- [ ] `./gradlew :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug`
- [ ] `./macosApp/build.sh test` (when touching `:core:*`, `:shared`, or `macosApp`)

## Notes
Call out any architectural trade-offs, breaking changes, or follow-up work.
