# Riffwren · 0.1.18 phone checks

## V17 private storage, browsing and hold speed

- [ ] Update over 0.1.16 and check earlier locks. With disposable media, move a file from MediaStore and a writable folder. Cancel Android consent once, then complete the move. Check Gallery, Files and Riffwren history after refresh. Verify that ordinary Hide leaves the shared file intact.
- [ ] Check the uninstall warning at confirmation and inside Private. Background the app, unlock again and restore to a chosen folder. Verify byte equality and a collision with an existing name. Never clear app data or uninstall with real private files present.
- [ ] Scroll to the middle and end of video and audio folders. Return with both Back controls in grid and list. Select multiple items and inspect the full border around artwork and captions on solid and glass themes.
- [ ] Let the library scan without opening any folders. Check cached previews after opening other folders and restarting. Repeat with preloading disabled, incognito and full-screen playback.
- [ ] Drag left and right while holding. Small shifts should not change speed. A 100 dp swipe should change it by roughly 0.50× within the speed limits. Releasing restores the previous rate.
- [ ] Make short forward and backward swipes on high-bitrate 1080p and 4K material, including HDR and long gaps between keyframes. Check for white noise or a flash at release in Auto, hardware and compatibility playback. Confirm a cancelled gesture leaves playback alone.
- [ ] Check the audio wave in portrait and landscape. It should flatten while scrubbing or paused and stay still with Reduce motion. Try fast track changes, a missing cover, a cancelled downward drag and a return from the mini-player. Skipping a paused song should keep playback paused.

## V16 controls, previews and appearance

- [ ] Try Icons only on both light and dark frames. Confirm that the title, shortcut strip, clock and transport controls have no backgrounds. Seek, pause, lock and unlock. Switch back to Round.
- [ ] With subtitles crossing the timeline when controls are hidden, tap between cues and during a line. Check that the complete timeline appears. Default subtitles should clear it and move back when the controls hide. Dragged subtitles should keep their position.
- [ ] Start a queue on a portrait video between two landscape clips. Check Match video with a 90° recording, an older listing and an external file. Check manual rotate, Follow system and fixed orientation modes.
- [ ] Set 1.05×, cancel a change, then reopen. Try 1.35× on hold, slide to either limit, and check that releasing restores 1.05×. Verify older defaults and backups.
- [ ] In Now playing, move a video across the current one, drag to scroll and remove another item. Check that playback stays on the same file and the queue position updates. Verify that files still appear in the library.

- [ ] With video playing in each orientation, tap once after the controls fade out, during the fade and after a canceled speed hold. Repeat with Reduce motion on. Check that the full controls appear and that no line or partial spinner remains over the picture.
- [ ] With controls hidden, tap over the library gear, the bottom dock, and both gesture edges. Check that no library action fires. Verify system back gestures, lock and unlock, quick tools, double-tap skip and pause, swipes, subtitles, PiP, and minimizing back to the same scroll position.
- [ ] Scroll a large library on internal and removable storage during a refresh. Reopen a folder, change thumbnail frame mode, clear the cache and check for missing or mismatched images. Repeat in incognito and confirm no previews are persisted.
- [ ] In both folder shapes, try One theme color, Pure White, Pure Black and Multicolor. Check contrast on light and dark backgrounds, then switch between audio and video, rotate, and restart. Verify player color overrides, large text, RTL, and motion settings.

## V15 themes and folder styles

- [ ] Switch between solid, frosted and liquid themes and check dock contrast while scrolling. Select Classic under Folder style, change themes and restart. Verify both folder styles support the same tap and playback actions.

## V14 library design

- [ ] Open Appearance and themes, try all six Pure color mixes and restart. Verify the selected mix, contrast, custom accent and saved wallpaper after returning to a photo theme.
- [ ] Compare the stacked folders in Mint & Ink at normal and large text sizes. Check single and long names, totals above 100 and scrolling through recycled rows. Tap a folder to browse, long-press for options and use the triangle for immediate playback.
- [ ] Resume an episode from Continue watching. Check that the smaller cards show the time left, progress, thumbnail and play control. Confirm recently played audio still works.
- [ ] Switch between Videos and Audio in both reading directions, with and without reduced motion. Check the selected tab expands, the round button responds to playback, folder resume uses the correct file and hiding either optional control leaves no gap.

## V13 subtitle switching

- [ ] Update over V12. Open a movie with E-AC-3 audio and an embedded subtitle track in VLC or SW. Start with subtitles off, tap the track, and verify the menu closes, text appears and playback continues.
- [ ] Turn subtitles off and on twice. Check that text clears immediately when disabled, including while paused. Try enabling and immediately disabling a track, then reopen the video and verify the last choice with Remember tracks enabled.
- [ ] Repeat with a video that plays through the Android decoder. Check that dragging, resizing and external subtitles still work.

## V12 library, subtitles and audio

- [ ] Update over V11. Verify dock spacing, Liquid Glass in motion, both solid and frosted themes, and accessibility text sizing. Open every shortcut from the grid menu.
- [ ] Play videos in two same-named folders on separate storage paths. Return to each folder and resume. At library level switch to Audio and resume the latest video. Try a hidden file, Private and incognito.
- [ ] Select multiple items near the end of a long folder, then select and deselect all. Verify the list stays in place. Check badge expiry and disappearance on first playback. Use disposable copies for file operations.
- [ ] Choose a wallpaper, pinch, drag, change opacity and blur. Cancel, reopen, save, rotate and restart.
- [ ] Play Text.mkv and Text.mp4 in Auto and SW. Verify two lines near the beginning, a clear gap, and another cue at 19 seconds. Check height, colour, pinch size, drag, track switching and seek. Test bitmap subtitles on a device.
- [ ] Open a song with a same-name LRC. Check that the highlight follows playback and seeks, then switch to a track without lyrics and check that the button disappears.

## V11 movie audio

- [ ] Update over V10. Confirm library, saved audio track, resume position and speed. Start with Auto.
- [ ] Play a known failing E-AC-3 movie on the speaker. Check dialogue at 1×, 1.5×, 2× and the fastest usable rate for a minute each. Repeat with stereo AAC. Test both the speed menu and holding, dragging, releasing and cancelling.
- [ ] Repeat with Bluetooth earbuds connected before opening. Then connect mid-movie at 1× and while holding 2×. Confirm that sound moves to the buds and the selected audio track and video position stay intact. Test classic Bluetooth and LE Audio where available.
- [ ] Disconnect during playback. Check the normal unplug pause, resume on the speaker and reconnect. Check for pitch changes, missing centre dialogue, stutter, sync drift and persistent silence. Verify mute and audio track Off still work.
- [ ] Repeat in SW and with an Auto file that uses LibVLC. Check both a saved fast speed and a 1× start with tunneling enabled. Check seeking, changing audio tracks, screen lock and returning from PiP.

## V10 update

- [ ] Install over V9, confirm retained folders, history, theme and in-progress video position. Force-stop and reopen to confirm new preferences.
- [ ] Compare the previously blank MKV and MP4 files via both a granted folder and MediaStore. Confirm visible images survive an offline restart and a cache clear triggers regeneration.
- [ ] Check a dark opening, portrait video, HDR, long GOP, missing duration and removable storage. Verify frame choice at start, 10% and halfway.
- [ ] Scroll quickly through uncached files, then open a demanding video. Monitor stutter, memory, power and temperature. Test PiP on Home, screen lock, temporary background changes and supported tunneled playback.
- [ ] Open Audio during a cold video scan. Confirm embedded covers load in Tracks, Artists, the player and the queue. Restart offline and check cached covers. Confirm that changing files invalidates individual covers.
- [ ] Tap and drag along the music seek bar in portrait and landscape. Check that the bar stays clear of every playback button.
- [ ] While a large folder is indexing, start a high-bitrate video, then minimize it. Check that missing durations and artist names resume loading. Compare time to first frame with V9 on the same device and file.
- [ ] Load SRT while paused and while playing. Verify position, play state, timing after seeking and switching back to the embedded track. Drag and pinch a visible caption. Use Move subtitles between lines, rotate, and check the saved height.
- [ ] Try styled ASS and bitmap tracks in Auto and compatibility playback. Check personal font and colour overrides on text, and movement and scale on bitmap tracks. Exclude burned-in text from these tests.
- [ ] Verify subtitle language, track choice, embedded styles, screenshots in each format and folder exclusions through both content sources.

The following longer regression checks cover existing features. Leave boxes open until verified on a physical device. Use local test copies. Keep a note of the model, Android version, APK version, decoder preference, file container and codec, storage provider, audio route, expected outcome and actual outcome. Private paths, photos and credentials are unnecessary.

## Music update

- [ ] Open Audio → Artists after updating an existing library. Check artists with songs across folders, album-artist fallback, Unknown artist, visibility of private items, and artist-only queues.
- [ ] Select a song in the middle of a list. Turn shuffle on, play a different artist, then relaunch and select another song. The selected song starts first each time. Turn shuffle off and check that the original order returns.
- [ ] Skip, swipe, select a queue item, and use headset buttons. Verify every newly selected song starts at zero. Pause and play should retain position. Confirm video resume still works.
- [ ] Compare square, portrait, landscape and missing covers. Swipe quickly in both directions. Check for stale images, full artwork, rounded corners, fixed controls, smooth color changes, and reduced motion.
- [ ] Play music in portrait and landscape. Check that the track stays flat below the buttons through loud passages and silence. Pause, seek from both ends and tap each transport control independently.
- [ ] Try Play next, Repeat one, Loop queue and A–B. Verify that A–B clears on track change and that video end settings are unchanged.
- [ ] Test the equalizer at low volume over speakers, wired headphones and Bluetooth. Try a preset and manual adjustments, switch songs and reopen. Compare Auto and compatibility playback. Verify music EQ does not change video sound.
- [ ] Press and hold both volume keys separately in the player, EQ and queue. Check one native volume step per key press, no automatic boost, and a dismissing custom slider. Check normal Android volume behavior in videos and outside the app.

## First five minutes

- [ ] Install the supplied APK on a phone running Android 14 or newer. Start in airplane mode. Expect Riffwren to open in Videos without a request for all-files access.
- [ ] Cancel the folder picker, open a single file, and return. Add a video folder containing eight named episodes, then select episode 4. Use the list/play icon beside More in the upper right. Check the current item, scrolling to episodes 1 and 8, switching, and natural order such as E2 before E10. Move a different entry across the current one. Remove an entry, check the original is still present and return to the video.
- [ ] Tap to reveal controls. Hold an empty area or the speed button. Expect 2× by default. Slide left and right. Release and check that the previous speed returns. Test when initially paused. Test brightness on the left and volume on the right, starting at low device volume. Keep boost off for the baseline.
- [ ] Open More → Edit controls. Drag one button to the centre. Hide another, undo, save and rotate. Move a different control in landscape. Verify both layouts after rotation and relaunch. Check lock, unlock, cancel and reset. Check system Back, mini-player, expansion and system PiP where allowed.
- [ ] Select Audio in the bottom dock. Grant a different music folder. Check standalone playback. Open a video, select Audio → From audio folders and choose a soundtrack. Confirm just one audio track is playing. Compare seeking, pausing and playback speed. Switch back to the embedded track.
- [ ] Open Captions → Load subtitle file. Try SRT and WebVTT with both file names and numeric provider IDs. Change size and colour. Adjust audio and subtitle synchronization in opposite directions. Apply, seek and reset. Check whether timing changes in the intended direction against a clap or similar event.

## 0.1.1 device checks

- [ ] Update over 0.1.0 without uninstalling. Verify the previous folder grants, history, control layouts and favourites.
- [ ] Play Embedded-cover.mp3, Tone.wav and Variable-rate.mp4 at 100% player volume. Check visible time advancement, audible output, moving video and first-frame recovery after seeking. Compare album art and previews in folder, queue and audio screens.
- [ ] Switch between white and AMOLED manually and through Android dark mode. Check readable controls over white and black frames, wallpaper, queue, player, dock and both orientations.
- [ ] Check chapter names and jumps with all three chapter files. Try the malformed SRT and verify that removing external tracks restores playback.
- [ ] Test Android 14 selected videos, denial, revocation, switching sources and background indexing. Check that no private content appears in the normal library, recent apps, shortcuts, media notification or backups.
- [ ] Turn on background playback and test the notification, headset buttons, lock screen, audio-only mode, sleep timer and interruptions. Test PiP and the floating player.
- [ ] Use disposable files for trimming, sharing, audio extraction, saving a frame, trash, restore and rename. Check each exported file and retain the original. Check M3U import and backup restore with and without the original folders.

## Before calling the build stable

- [ ] Test API 34, 35, 36 and a current Android release. Cover an older phone, cutout and gesture-navigation phone, a tablet, landscape, large fonts, TalkBack, split windows and reduced motion. Check for overlap and trapped buttons. Test bright and dark footage.
- [ ] Test grid, list, density, separate music and video settings, day and AMOLED themes, image opacity, history, favourites and continue watching. Close the app, add a file externally and reopen. Confirm one appearance after repeated refreshes. Open a folder with more than 1,000 files to check scrolling and scanner cancellation.
- [ ] Grant one mixed folder to each role, then remove only one role. Try overlapping trees, SD card removal, denied and revoked permissions, hidden files, .nomedia and malformed media. Check that disabling a grant leaves the source intact and the other role functional.
- [ ] Compare Auto, HW, HW+ and SW using MP4/H.264, MKV/HEVC Main10, WebM/VP9, AV1, multichannel sound, FLAC and an unsupported codec. Watch for audio-only fallback, readable errors and recovery by switching to Auto. Test PCM gain conservatively without headphones. Check Bluetooth and audio disconnects.
- [ ] Compare the same heavy local sample and seek points with MX Player. Keep display settings and battery conditions similar. Record time to first frame, seek latency, stalls, sync after at least 15 minutes, temperature and battery change. Capture actual display HDR state separately from source metadata. No parity target is met until measured.
- [ ] Test screen lock, interruptions, audio focus, recents, process recreation, PiP exit and reopening files. Test recovery from corrupt inputs and failed grants. Verify airplane-mode operation and inspect permissions. Confirm the app never modifies media while reorganizing its queue.
- [ ] Pass Android integration tests and a Gradle build. Review dependencies and licences and verify the release manifest, signature, page alignment, hash and archive contents. Verify a higher-version APK signed by the same key upgrades in place without losing settings. Keep signing material private and backed up separately.
- [ ] Before enabling new modules, add specific tests for network privacy, backup integrity, vault isolation and device recovery. Record failures with reproducible steps.
