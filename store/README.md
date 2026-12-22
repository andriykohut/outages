# Google Play graphics

`make.sh` builds the images of the app's Google Play page from the current code:

- `icon-512.png`: the launcher icon, drawn from the app's own icon.
- `feature-graphic.png`: the page `feature-graphic.html`.
- `screenshots/01.png` and so on: one for each line of `captions.txt`, in that order, each a caption above a picture of the app, laid out by `screenshot.html`.

After a change to a screen, a colour or a text, run it again:

```sh
store/make.sh
```

The images go to `store/build/`, which git ignores, and the pictures they are made of to `store/build/raw/`. A run takes about three minutes. Two runs of the same code give the same images: the clock, the language and the sample data are fixed.

`StoreGraphicsTest`, in the app's tests, draws the screens that need no device and the icon, and writes the sample data; an ordinary test run skips it. `emulator.sh` takes the other pictures (the alert of a changed schedule, the widgets and the warning before an outage) from the debug build on an emulator, which it starts read-only and stops when it is done. It addresses only that emulator, never a phone connected to the computer. When it cannot find on the emulator's screen what it needs next, it stops and leaves a picture of that screen in `store/build/raw/failure.png`; `make.sh` then tries it once more.

## What must be installed

- What the build needs: JDK 21 and the Android SDK, with `ANDROID_HOME` set.
- The SDK's emulator and an AVD named `outages-api37`: a Pixel 7 (1080 × 2400 px) with the Google APIs system image of API 37.2. `STORE_AVD` names another AVD. `emulator.sh` finds its way on this system's screens by their Ukrainian labels and sets the wallpaper in a way that this system accepts, so another system image can need changes there.
- Google Chrome in `/Applications`, which draws the pages.
- ImageMagick (`magick`) and `sqlite3`.
