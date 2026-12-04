# Contributing to TellyPorter

Thanks for helping. The most useful things right now:

- **TV reports.** Did it work on your TV? Open an issue with the TV model, Android version,
  iPhone model and iOS version, even if everything worked.
- **Bug reports** with a photo of **Settings → Diagnostics** on the TV.
- **Pull requests** for fixes and small features. For anything large, open an issue first so we can agree on the approach.

## Development

See [Build from source](README.md#build-from-source). Before sending a pull request:

- Run `./gradlew :app:assembleDebug` and make sure it builds.
- Test on a real TV if you can, and say in the pull request what you tested.
- Keep the UI usable with a TV remote (D-pad, OK, Back) only.
- Don't add analytics, ads, accounts or network calls outside the local network.

Changes to `third_party/` (UxPlay, libplist) should go upstream first; update the submodule pin afterwards.

## Licence

By contributing you agree that your contribution is licensed under the GPL-3.0-or-later, like the rest of the project.
