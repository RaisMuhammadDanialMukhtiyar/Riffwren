# Reporting a security issue

Use **Security → Report a vulnerability** on this repository to contact the maintainer privately. If the option is unavailable, open an issue asking for a private contact channel and leave out the vulnerability details.

Include the affected Riffwren version, Android version, relevant settings and steps to reproduce with disposable files. Explain what you expected and what happened. Remove personal filenames, device identifiers, tokens and private media from reports and attachments.

## Storage and access

Private relies on Android app isolation and device authentication. Riffwren does not add a separate layer of file encryption. **Copy only** means removal of the shared original is unconfirmed. Other copies may exist in backups or in other apps.

Restore private media before clearing data or uninstalling. See the [guide](GUIDE.md#private-files) for details.

## Contributing safely

Use synthetic test data. Inspect staged files and commit author information before pushing. Keep signing keys and passwords outside the repository. If a credential is disclosed, revoke or rotate it promptly and report the exposure privately.
