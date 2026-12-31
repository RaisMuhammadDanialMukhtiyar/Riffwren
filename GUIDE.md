# Using Riffwren

## Library and controls

Back returns to the previous scroll position in Folders. Tracks, Folders and Artists also remember their positions as you switch between the audio tabs.

- Open the top grid for Collections, More, Grid/List, Refresh, Add folder, Favorites and Sort and filter. Long-press a file to select it. Select all is the leftmost checkmark in the selection toolbar. Move, copy, playlist, share, rename and delete are alongside it. Deletion requires confirmation.
- The dock and folders follow your theme and library accent. The selected tab expands to show Videos or Audio. The round button on the right controls playback. Inside a folder it resumes the last file from that folder or starts the first visible file. At library level it resumes the latest accessible video when idle. On the Audio tab it can pause and resume the current song.
- Choose Stacked or Classic under Appearance and themes → Folder style. Tap a folder to open it, or tap its triangle to start playing directly. The badge counts visible files. Switch to List view for the folder path and total duration.
- Under Appearance and themes → Folder color, select a solid color for all video and audio folders. One theme color follows changes to the library theme. Multicolor restores the original rotating palette. The choice applies to lists and grids and is saved in settings backups.
- The player uses the library theme by default. Player themes lets you override the controls with a separate color or Material You. Reduce motion in Language & accessibility turns off the spring and reveal effects.
- For white controls without button backgrounds, choose More → Player themes → Icons only. The accent still colors the outlined timeline.
- In Now playing, drag the handle to reorder videos or tap it for more actions. The × beside another video only removes it from the queue. The current video keeps playing.
- Match video uses the library's saved dimensions and rotation when available. For files without this information it checks the video track as the file opens, then uses the decoder's reported size.
- Tap the speed shortcut to adjust playback in 0.05× steps from 0.25× to 4×. Choose Done to save. Default speed and Hold speed use the same increments, with a 0.5× minimum for holding.
- The most recently played file is highlighted in each folder. The red NEW badge lasts two days by default and clears on playback. Settings → Library management lets you change the interval or turn off the markers.
- Open Appearance and themes from Settings or the grid menu under More. Under Pure color mixes, select Mint & Ink for a light mint background. In themes that support backgrounds, choose an image or tap Adjust image. Pinch to zoom, drag to reframe and use the opacity and blur sliders. Tap the checkmark to save. The original image is unchanged.
- Open Lyrics in the audio player for recognized lyric tags, supported text tracks or accessible files with the same base name (for example Song.lrc beside Song.mp3). Timed lines follow the playback position. Plain lyrics have no timing information.
- Drag a visible subtitle up or down to save its height. Pinch it to resize. Between lines, open Subtitles → Subtitle appearance → Move subtitles and tap or drag anywhere to choose the height. Unlock playback controls first.
- Under Subtitle appearance, turn off Use embedded text styles to override an authored font. Image captions can be moved and scaled, but their letters are part of the image. For font changes, select a text track or load an SRT file. Captions burned into video frames cannot be moved.
- In compatibility playback, a separate Media3 extractor follows the selected text track in supported seekable MKV and MP4 files. It keeps a short window of captions around playback, with native subtitles as the fallback for unsupported tracks, inaccessible documents or an ambiguous track count.
- Double-tap the middle to pause or resume, or the sides to skip. Hold to change speed, slide horizontally about 10 dp per 0.05× step, then lift to return to the previous speed. The next hold uses the saved selection. Swipe vertically on the left for brightness or on the right for volume. Boost has a resistance zone at 100%.
- Start with Auto decoding. More → Playback statistics shows the active Media3 decoder and recent hold counters. The next scheduled frame is a timing proxy. Physical testing is still required for dropped frames, sound, pitch and synchronization.
- Non-private music can continue when minimized or locked. See Settings → Audio playback. Video background playback has a separate switch. Use More → Quick tools and Edit controls to customize video controls in either orientation.
- Use the file menu for file details, copying, moving and deleting. Providers can require separate permission for editing. Use test copies first.

## Private files

> [!WARNING]
> **Uninstalling Riffwren or clearing app data permanently deletes files in Private.** Restore them first. A settings backup does not include these files.

1. Open **Organize & privacy → Move to Private**. Use your Android screen lock or supported biometrics and review the selection. Moving a folder includes the visible music and videos in its subfolders, too. New files added later stay public.
2. Keep Riffwren open while it copies each file into internal storage and verifies the copy. Allow Android to remove the original if prompted. A **Copy only** status means removal is unconfirmed. Check access to the source folder and use **Finish move** to retry.
3. Open **Collections → Private** to play a file. To make it visible to other apps, choose **Restore to folder**. Riffwren skips existing names and checks the restored file before removing the private copy.

**Hide** only removes an item from the Riffwren library. Files locked in an earlier version remain in their original locations until you move them from **Collections → Private → Earlier locks**. Other copies, cloud backups and previews stored by other apps are unaffected.

## Playback and thumbnails

Movies use decoded PCM audio. Surround tracks mix to stereo for speakers and Bluetooth, including when a headset connects during playback. This also means movie playback uses stereo on external surround receivers. Use Auto to allow LibVLC fallback if Android has no E-AC-3 decoder. If tunneling is enabled, changing speed disables it for the current playback session. The next movie can use tunneling at 1×. Music keeps its existing audio path.

Settings → Thumbnails and cache selects automatic previews, the first frame, 10% or halfway through the video. Clear thumbnail cache removes stored video previews and album covers. Photos, songs, videos and playback history are unaffected. Library thumbnails with a known file size and modification date can be reused across launches outside incognito mode. Cache reads and music artwork run independently of video decoding. When Android is slow, the LibVLC software decoder can also try a frame in memory. The first useful image wins.

**Preload thumbnails** prepares previews across folders while you browse. It pauses during full-screen playback and when Riffwren goes into the background. Incognito mode disables preloading. Cache size and available space limit how many previews can be kept.

Music opens at the start of each track. Shuffle, repeat mode and equalizer settings survive closing the app. Tap or drag the progress bar to seek. The played section ripples during playback and stays flat while paused, while dragging or with Reduce motion on. Swipe down to minimize. The mini-player lets you pause, resume or skip a track. Volume keys show Riffwren's music panel in the foreground.

Full-screen playback pauses new per-file metadata reads in the library. Subtitles found alongside a video or loaded during playback can follow the existing player clock without reopening the movie when the standalone parser supports the file.
