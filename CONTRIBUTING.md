# Contributing to Riffwren

For a bug report, include the Riffwren version, Android version, device model, playback engine, steps, expected result and actual result. For playback issues include the container and audio and video codecs if known. Use synthetic samples or media you have permission to share. Remove file paths, account names, personal thumbnails and device identifiers from diagnostics.

Keep pull requests focused. Add regression coverage under `app/src/test` when possible. Run the [build and tests](README.md#build-and-test) and list any [device checks](verification/DEVICE-TESTS.md) you performed. State what remains untested.

Before committing, inspect `git diff --cached` and `git status --short`. Keep signing keys, service credentials, private media, local SDK paths and generated builds outside the repository. Add attribution and licensing information for new dependencies and assets.

For security-sensitive issues, use GitHub's private vulnerability reporting option when available. Keep sensitive details out of public issues.
