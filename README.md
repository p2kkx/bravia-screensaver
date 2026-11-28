# Bravia Nextcloud Screensaver

An Android TV / Google TV screensaver (`DreamService`) for Sony Bravia TVs. It shows the images
of one or more **public Nextcloud share links** (optionally password-protected, view-only is enough)
full-screen, one after another with a crossfade. No Nextcloud account credentials are stored on
the TV, only the link and its share password.

The app loads the originals over the share's WebDAV (`public.php/dav`, Nextcloud 29+, falling
back to `public.php/webdav` on older servers). It scales them to screen size and turns them
upright per EXIF on the TV.

## Configuration (no typing on the remote)

```bash
cp config/screensaver.yaml.example config/screensaver.yaml
# list your share links (Nextcloud: Share > Share link, "View only") under `shares:`
```

The file is gitignored and **baked into the APK** at build time. Optionally, a file pushed via
adb overrides it at runtime, with no rebuild needed (open the app once first so the folder exists):

```bash
adb push config/screensaver.yaml /sdcard/Android/data/io.github.p2kkx.braviascreensaver/files/
```

## Build & install

```bash
export JAVA_HOME=~/android-toolchain/jdk17 ANDROID_HOME=~/android-toolchain/android-sdk
~/android-toolchain/gradle/bin/gradle :app:assembleDebug
```

On the TV, go to Settings > Device preferences > About and press "Build" 7× to enable developer
mode. Then go to Developer options and turn on "USB debugging" / "Network debugging".

```bash
adb connect <tv-ip>:5555        # confirm the prompt on the TV
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Activate as the screensaver

On Google TV (newer Bravias) the settings no longer offer third-party screensavers, so set it via adb:

```bash
adb shell settings put secure screensaver_components io.github.p2kkx.braviascreensaver/.ScreensaverDream
adb shell settings put system screen_off_timeout 900000      # optional: when the screen turns off
adb shell settings put secure screensaver_timeout 300000     # optional: start after 5 min (not honored on every firmware)
```

Test it right away: `adb shell am start -n com.android.systemui/.Somnambulator`, or open the
"Nextcloud Screensaver" app from the launcher (same slideshow).

To undo: `adb shell settings put secure screensaver_components com.google.android.apps.tv.dreamx/.service.Backdrop`

## Options (`screensaver.yaml`)

| Key | Default | |
|---|---|---|
| `intervalSeconds` | 20 | Seconds per image |
| `shuffle` | folder | `folder` = pick a random share, show all its images shuffled, then the next random share; `true` = all images of all shares mixed; `false` = config order, sorted by name |
| `recursive` | false | Include subfolders |
| `scaleMode` | zoomScrollFill | `fit` = whole image, `fill` = fill the screen (crops), `scrollFill` = fill the screen and pan slowly over the cropped part once per interval, `zoomScrollFill` = whole image first, then zoom into one edge and pan like `scrollFill` |
| `zoomTimeRatio` | 0.25 | `zoomScrollFill`: share of the interval the whole image is shown before the zoom (~2.5 s) and the pan |
| `playVideos` | false | Also show videos; always played to the end (streamed, not downloaded first) |
| `minVideoSeconds` / `maxVideoSeconds` | 0 / 60 | Only videos with a length in this range are shown, others are skipped |
| `videoSound` | false | Play video sound (muted otherwise) |
| `shares` | | List of `url`, optional `password` (quoted), optional `folder: X` or `folders: [X, Y]` – see `shuffle` for how they are combined |

## Licence and credits

Licensed under the [MIT licence](LICENSE).

- **Nextcloud:** the screensaver reads public share links through the Nextcloud WebDAV interface (`public.php/dav`). Nextcloud is a trademark of Nextcloud GmbH; this project is not affiliated with it.
- **Libraries** (Apache-2.0 unless noted): AndroidX Media3 / ExoPlayer, AndroidX ExifInterface, OkHttp, kotlinx.coroutines, SnakeYAML Engine; JUnit (EPL-1.0, tests only).
- Sony and Bravia are trademarks of Sony Group Corporation.
