# Contributing to Paworama

For a bug report, include the app version, steps to reproduce, what you expected and what happened. **Settings → Help and diagnostics → Preview diagnostics** provides a short optional summary. Review it before posting. Keep pairing codes, network addresses and personal media private.

For a change, start from the [build instructions](README.md#build-and-test). Keep the patch focused and add a regression test for behavior changes. Use small generated fixtures or media you can redistribute. Keep local SDK paths, signing credentials and build outputs outside the patch.

Run these checks from `android/` and list the results in your pull request.

```sh
./gradlew :core:model:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Run relevant instrumentation tests on a test device or isolated installation. Avoid replacing a signed installation with a debug APK. For UI changes, include a screenshot with sample media and check large text, screen reader labels and reduced motion. For backup changes, test older archives, duplicate media and invalid input.
