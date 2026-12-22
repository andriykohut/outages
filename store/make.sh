#!/bin/sh
# Builds the Google Play graphics of the app from its current code, into store/build. README.md says what it needs.
set -eu
cd "$(dirname "$0")/.."

out=store/build
raw=$out/raw
chrome="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

# Saves the page $1, laid out for a window of $3 x $4 px, as the PNG $2 of $5 px of width and no transparency.
render() {
    "$chrome" --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 \
        --allow-file-access-from-files --virtual-time-budget=3000 --window-size="$3,$4" --screenshot="$2" \
        "file://$PWD/$1" 2>/dev/null
    magick "$2" -resize "$5" -background white -alpha remove -alpha off -strip -define png:color-type=2 "$2"
}

rm -rf "$out"
mkdir -p "$raw" "$out/screenshots"

# StoreGraphicsTest draws the screens that need no device and the icon, and writes the sample data; the debug build
# is for the emulator. Gradle does not see that the test's variable changed, so the test task is told to run again.
STORE_GRAPHICS_DIR="$PWD/$raw" ./gradlew --no-daemon -q :app:assembleDebug \
    :app:testDebugUnitTest --tests '*.StoreGraphicsTest' --rerun
# Now and then the emulator's home screen comes up black and emulator.sh stops at it, so it gets one more try.
store/emulator.sh "$raw" || store/emulator.sh "$raw"

cp "$raw/icon.png" "$out/icon-512.png"
render store/feature-graphic.html "$out/feature-graphic.png" 1024 500 1024

number=0
grep -v -e '^#' -e '^$' store/captions.txt | while read -r picture theme caption; do
    number=$((number + 1))
    name=$(printf %02d $number)
    caption=$(printf %s "$caption" | sed -e 's/[\\&~]/\\&/g' -e 's/|/<br>/g')
    sed -e "s~{{theme}}~$theme~" -e "s~{{picture}}~raw/$picture.png~" -e "s~{{caption}}~$caption~" \
        store/screenshot.html >"$out/$name.html"
    render "$out/$name.html" "$out/screenshots/$name.png" 1386 2464 1080
    rm "$out/$name.html"
done
