<p align="center"><img src="docs/crimson-r.svg" width="104" height="104" alt="Riffwren app icon"></p>

# Riffwren for Android

**Developed by Danial.M** · Version **0.1.18** (build 20) · Android 14 or newer

I built Riffwren because when I tap a video on my phone, the first thing I want to see is my video. I wanted to open a single file without sitting through an ad, creating an account or handing over my entire gallery. And when I put my headphones on, I wanted to be just as happy opening the same app for music.

**Zero ads. No tracking. No internet permission.** Everything plays offline, right on your device.

## Install 0.1.18

Choose the release APK for your device's CPU. Most recent Android phones use arm64-v8a. The package ID is `dev.zoop.player`. The four builds share one release signing certificate.

| Device architecture | APK |
| --- | --- |
| 64-bit ARM | `Riffwren-0.1.18-arm64-v8a-release.apk` |
| 32-bit ARM | `Riffwren-0.1.18-armeabi-v7a-release.apk` |
| 32-bit Intel | `Riffwren-0.1.18-x86-release.apk` |
| 64-bit Intel | `Riffwren-0.1.18-x86_64-release.apk` |

**If you have a copy signed with the old test key, restore your Private files to a safe folder and back up your app data first.** Check that the restored files open outside Riffwren. Uninstall the old test-key copy before installing this release. Uninstalling removes app data, including any media still in Private. The separate `dev.zoop.player.dev` app can coexist with the release.

Verify downloads with `SHA256SUMS`. The SHA-256 fingerprint of the release signing certificate is `7af8b21cd33a61558a6690597de9ba1a6e3efe48957b7f17f21e6ef465e74e8c`.

The signed arm64-v8a build was tested on a phone. All four builds passed package, signature and native-library checks. The player supports unencrypted DVDs. **DVD CSS decryption is not included.**

## You choose what Riffwren can see

If you want to play one file, open just that file. If you keep your movies and music in specific folders, choose those folders separately. A wider device scan is optional. You can remove folder access in Riffwren and manage media permissions in Android at any time.

Use **Incognito** when you want to leave a track or video out of your history. For files you want to keep out of your shared library, [Private](GUIDE.md#private-files) lets you move them into app storage and unlock them with your device credentials or biometrics.

## The details I kept coming back to

I used to scroll to the bottom of a long list of folders, open one, hit Back and end up right at the top. It sounds like a small thing until you do it ten times. In Riffwren, Back takes you to the same spot. **Tracks, Folders and Artists each remember their own position.**

I wanted to recognize a video before I even read its name, so Riffwren starts loading thumbnails before you open a folder. The last video you played has a subtle outline and a **LAST** label. I even went back and adjusted the selection animation so the border follows the rounded corners without cutting into the artwork or title.

## Watching videos

I wanted to spend less time worrying about file formats. Riffwren plays a wide range of videos, including MP4, MKV, AVI, MOV and WebM. It uses Media3 and can fall back to LibVLC when Android’s decoder needs help. Exact playback support depends on the codec and your device.

One of my favorite controls is **hold and slide**. Hold to speed up, then slide left or right in 0.05× steps. I tuned the gesture so a small shift of your thumb won’t send the speed flying. Lift your finger to return to your previous speed. The next time you hold, Riffwren remembers the speed you chose.

You can play a whole folder in order, pick up where you left off or switch to picture-in-picture. If a subtitle covers something important, drag it out of the way. Pinch to resize it or adjust its timing if the dialogue is out of sync.

## Listening to music

I put a lot of work into the audio player. I wanted to be able to find a song by artist, get the sound right for my headphones and keep listening with the screen locked.

I gave music its own player, with a **10-band equalizer**, presets, playlists and synced lyrics when available. The colors behind the controls come from the album cover and blend into the next track as the artwork changes.

My favorite little detail is the progress bar. Only the part you’ve heard ripples. Pause the song or drag to a precise spot and the wave settles into a straight line. Swipe down and the mini-player lets you change tracks while browsing. If you skip while paused, the next song waits for you to press Play.

## Make it yours

I wanted the controls I use most to be right under my thumb. You can move or hide player buttons and save different layouts for portrait and landscape. Switch between lists and grids, change folder colors, choose a theme or set your own background. Prefer a quieter interface? Turn on **Reduce motion**.

## Build and test

From this repository's **Releases → Riffwren 0.1.18 (v0.1.18) → Assets**, download **`Riffwren-0.1.18-source.zip`**. GitHub's automatic “Source code (zip)” and “Source code (tar.gz)” downloads omit the dependencies and native source bundle.

Save the ZIP beside your checkout. From the repository root, run these commands with Python 3.11 or newer.

```sh
python verification/setup_inputs.py ../Riffwren-0.1.18-source.zip
python verification/setup_inputs.py --check
```

The offline setup verifies the ZIP and restores 31 compiled libraries and 51 third-party source archives. Git ignores the restored files. See the [build guide](BUILD.md) for toolchain and signing instructions. Keep the complete ZIP for redistribution or to rebuild VLC and JNI from the enclosed native sources.

The [dependency guide](third-party/README.md) explains the AndroidX libraries and other inputs. The [device checklist](verification/DEVICE-TESTS.md) covers playback, storage, background audio, subtitles and gestures. Restore files from Private before uninstalling or clearing app data.

## Licences

Copyright © 2026 Danial.M and Riffwren contributors

The original app code retains the [MIT licence](LICENSE). The combined player with the GPL-enabled engine is distributed under [GNU GPL version 3](COPYING), without warranty. The [open-source notices](app/src/main/assets/NOTICES.txt) and [licence texts](app/src/main/assets/licenses/) describe the included components. Preserve their individual terms and credits. Changes dated 29 December 2026 include the new name and artwork, dependency updates, the Android native build fix, plain DVD support and refreshed notices.

On 30 December 2026 the build added the AndroidX dependencies for the LibVLC display helper and updated source coverage and notices. The release includes a redistribution checklist in `DISTRIBUTION.md`.

[User guide](GUIDE.md) · [Phone test checklist](verification/DEVICE-TESTS.md)
