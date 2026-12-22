#!/bin/sh
# Takes the pictures that need a running Android, with the debug build on an emulator: the alert of a changed schedule
# (change.png), the widgets on the home screen (widget.png) and the warning before an outage (warning.png). make.sh
# runs it from the repository's root with the directory that holds StoreGraphicsTest's outages.db and change.json; the
# pictures go there too.
#
# The emulator is one more instance of the AVD, started read-only and stopped at the end, so nothing done here outlasts
# it. Every adb command names that instance by its serial, so a phone connected to this computer is never addressed.
set -eu

raw=$1
avd=${STORE_AVD:-outages-api37}
port=5584
serial=emulator-$port
sdk=${ANDROID_HOME:?set it to the Android SDK}
app=io.github.andriykohut.outages
main=$app/party.orlyk.outages.MainActivity
label=$(sed -n 's|.*<string name="app_name">\(.*\)</string>.*|\1|p' app/src/main/res/values/strings.xml)
# A notification names its app only when it is shown in full, so this node means that one of the app's is.
in_full="text=\"$label\" resource-id=\"android:id/app_name_text\""

die() {
    echo "store/emulator.sh: $*" >&2
    exit 1
}

# Standard input is closed because adb would otherwise take what a loop around it reads.
adb() { "$sdk/platform-tools/adb" -s "$serial" "$@" </dev/null; }

# Sets the emulator's clock to the time $1 (hh:mm:ss) of the sample data's day.
clock() { adb shell "date -s '2026-12-16 $1'" >/dev/null; }

shot() { adb exec-out screencap -p >"$raw/$1.png"; }

# Prints what is on the emulator's screen, in every window, one node per line; nothing while the screen is moving.
nodes() {
    adb shell 'rm -f /sdcard/ui.xml; uiautomator dump --windows /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml 2>/dev/null' |
        tr '>' '\n'
}

# Gives up on finding a node with the attribute $1, and leaves a picture of the screen as it is.
lost() {
    shot failure
    die "nothing on the emulator's screen has $1; see $raw/failure.png"
}

# Prints the middle, as "x y", of the first node on the screen that has the attribute $1, such as text="Віджети".
# It waits about a minute for one.
middle() {
    tries=0
    until node=$(nodes | grep -m 1 -F "$1"); do
        tries=$((tries + 1))
        [ $tries -lt 20 ] || lost "$1"
        sleep 1
    done
    echo "$node" | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/' | {
        read -r left top right bottom
        echo $(((left + right) / 2)) $(((top + bottom) / 2))
    }
}

tap() {
    position=$(middle "$1")
    adb shell input tap "$position"
    sleep 2
}

# Puts a widget of the place $1 on the home screen, the way a person does it through the launcher's list of widgets.
# The clock is set to 14:05 just before the widget appears, so every widget is drawn for that minute, whenever it draws.
add_widget() {
    # A long press on an empty part of the home screen opens the launcher's menu. One that the launcher is not ready
    # for does nothing, so it is repeated.
    presses=0
    until nodes | grep -q -F 'text="Віджети"'; do
        presses=$((presses + 1))
        [ $presses -le 5 ] || lost 'text="Віджети"'
        adb shell input keyevent KEYCODE_HOME
        sleep 1
        adb shell input swipe 540 1800 540 1800 1200
        sleep 1
    done
    tap 'text="Віджети"'
    tap 'text="Огляд"'
    tap "text=\"$label\""
    # The widget opens under the app's row, below the edge of the screen, so the row is dragged up.
    position=$(middle "text=\"$label\"")
    adb shell input swipe "$position" 540 900 1000
    sleep 1
    tap 'resource-id="com.android.launcher3.widgetpicker:id/widget_details"'
    # The button that adds the widget; the list has no other one.
    tap 'class="android.widget.Button"'
    clock 14:05:00
    tap "text=\"$1\""
    # The widget's first line, the place with its group: the widget has drawn itself.
    middle "text=\"$1 · " >/dev/null
}

nc -z 127.0.0.1 $port 2>/dev/null && die "port $port is taken; is another emulator on it?"
"$sdk/emulator/emulator" -avd "$avd" -read-only -no-snapshot -no-window -no-audio -no-boot-anim -port $port \
    -timezone Europe/Kyiv >"$raw/emulator.log" 2>&1 &
emulator=$!
trap 'kill $emulator 2>/dev/null; wait $emulator 2>/dev/null || true' EXIT
trap 'exit 1' INT TERM

# Android has started when adb runs as root on it; "adb root" can fail while the connection settles, so it is repeated.
until [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = 0 ]; do
    kill -0 $emulator 2>/dev/null || die "the emulator did not start; see $raw/emulator.log"
    if [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then
        adb root >/dev/null 2>&1 || true
    fi
    sleep 1
done
# Only an emulator's console answers this, and with the name of its AVD.
[ "$(adb emu avd name | head -n 1 | tr -d '\r')" = "$avd" ] || die "$serial is not the emulator of $avd"

# Ukrainian, 360 dp of width as in StoreGraphicsTest, the light theme, and a status bar as empty as in that test's
# pictures. Nothing is animated, so a picture never catches a screen halfway. A banner is shown for a minute, long
# enough to be photographed, and a second alert within minutes of the first is not held back. The header above the
# notifications always looks the same: it has no mobile signal, whose strength the emulator varies, and the battery is
# not charging.
adb shell '
    cmd locale set-device-locale uk-UA
    settings put system time_12_24 24
    settings put global auto_time 0
    settings put system screen_off_timeout 1800000
    wm density 480
    cmd uimode night no
    settings put global window_animation_scale 0
    settings put global transition_animation_scale 0
    settings put global animator_duration_scale 0
    cmd statusbar send-disable-flag system-icons clock notification-icons quick-settings
    settings put secure icon_blacklist mobile
    settings put secure accessibility_interactive_ui_timeout_ms 60000
    settings put system notification_cooldown_enabled 0
    dumpsys battery unplug
    locksettings set-disabled true
' >/dev/null

# The home screen with nothing but the launcher's own date and search bar: no app that somebody installed on the AVD,
# none of the apps that the launcher puts there by default or suggests, and a plain wallpaper. The system has no
# command that sets a wallpaper, but it takes a file moved to this name for a restored one and shows it.
for package in $(adb shell pm list packages -3 | tr -d '\r' | cut -d : -f 2); do
    adb uninstall "$package" >/dev/null
done
for package in com.google.android.as com.google.android.gm com.google.android.apps.photos com.google.android.youtube \
    com.google.android.dialer com.google.android.apps.messaging com.android.chrome; do
    adb shell pm disable-user --user 0 $package >/dev/null
done
magick -size 1080x2400 -depth 16 -define gradient:angle=160 gradient:'#526074-#343E4F' -ordered-dither o8x8,256 \
    -depth 8 -strip "$raw/wallpaper.png"
adb push "$raw/wallpaper.png" /data/local/tmp/wallpaper.png >/dev/null
adb shell '
    set -e
    cd /data/system/users/0
    cp /data/local/tmp/wallpaper.png new
    chown system:system new
    chmod 600 new
    mv new wallpaper_orig
    pm clear com.google.android.apps.nexuslauncher
' >/dev/null

# The app with the sample data and no network, so that it cannot replace the data with the real schedule. run-as makes
# the database the app's own file.
adb install app/build/outputs/apk/debug/app-debug.apk >/dev/null
adb push "$raw/outages.db" /data/local/tmp/outages.db >/dev/null
adb shell "
    set -e
    pm grant $app android.permission.POST_NOTIFICATIONS
    appops set $app SCHEDULE_EXACT_ALARM allow
    uid=\$(stat -c %u /data/data/$app)
    iptables -w -I OUTPUT -m owner --uid-owner \$uid -j REJECT
    ip6tables -w -I OUTPUT -m owner --uid-owner \$uid -j REJECT
    run-as $app sh -c 'mkdir databases && cat >databases/outages.db' </data/local/tmp/outages.db
" >/dev/null

# The app's first start, which returns when the app has drawn its screen: from now on Android delivers broadcasts
# to it.
clock 13:39:50
adb shell am start -W -n $main >/dev/null
adb shell input keyevent KEYCODE_HOME

# The alert of a changed schedule, among the notifications. The emulator's own notifications are put away for an hour.
clock 13:40:00
adb shell "am broadcast -n $app/party.orlyk.outages.push.DebugPushReceiver -a party.orlyk.outages.DEBUG_PUSH \
    --es payload '$(cat "$raw/change.json")'" >/dev/null
adb shell cmd notification list | tr -d '\r' | grep -v -F "|$app|" | while read -r key; do
    adb shell "cmd notification snooze --for 3600000 '$key'" >/dev/null
done
adb shell cmd statusbar expand-notifications
middle "$in_full" >/dev/null
sleep 1
shot change
adb shell cmd statusbar collapse

# One widget for each place. Home puts away the handles that the launcher leaves around a new widget.
sqlite3 "$raw/outages.db" 'SELECT name FROM places ORDER BY id' | while read -r place; do
    add_widget "$place"
done
adb shell input keyevent KEYCODE_HOME
sleep 2
shot widget

# The warning half an hour before the outage of 16:30, as a banner over the app, which is started afresh and plans the
# warning as it starts. The banner comes with its title cut short, so it is opened in full. The last check is that
# the app's own screen is behind it, not the picture that Android shows while an app starts.
clock 15:59:40
adb shell am start -S -W -n $main >/dev/null
tap 'resource-id="android:id/expand_button"'
middle "$in_full" >/dev/null
middle "class=\"android.widget.TextView\" package=\"$app\"" >/dev/null
shot warning
