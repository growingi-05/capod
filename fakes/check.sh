P=eu.darken.capod
mkdir -p shots
say() { echo "CMP ## $*"; }
logs() { adb logcat -d -s FAKE:I | grep FAKE | sed 's/^.*FAKE *: /CMP    /'; adb logcat -d | grep -E "MusicSession:|Background started FGS|ForegroundServiceStartNotAllowed" | cut -c1-260 | sed 's/^/CMP      /' | tail -14; adb logcat -c; }
press() { adb shell am broadcast -a $P.PRESS_TEST -p $P --es fav $1 >/dev/null; sleep ${2:-4}; }
kill_app() { adb shell "kill -9 \$(pidof $1)" 2>/dev/null; sleep 2; }
adb root >/dev/null 2>&1; sleep 3; adb wait-for-device
for f in fakes/fake-*.apk; do adb install -g $f | sed 's/^/CMP /'; done
adb install app/build/outputs/apk/foss/debug/app-foss-debug.apk | sed 's/^/CMP /'
adb shell cmd notification allow_listener $P/$P.common.music.MusicSessionListenerService
for a in open deny; do adb shell am start -W -n com.fake.$a/fake.Act >/dev/null; done; kill_app com.fake.open; kill_app com.fake.deny
adb shell am start -W -n $P/$P.main.ui.MainActivity >/dev/null; sleep 5
adb shell input keyevent KEYCODE_HOME
adb shell am start -n com.fake.game/fake.FakeActivity >/dev/null 2>&1; sleep 15
adb logcat -c
for mode in none whitelist; do
  [ $mode = whitelist ] && adb shell cmd deviceidle whitelist +$P
  for a in open deny; do
    say "$mode: closed app com.fake.$a, game in front"
    kill_app com.fake.$a; press com.fake.$a 16; logs
    say "$mode: press again pauses, then resumes"; press com.fake.$a; press com.fake.$a; logs
    kill_app com.fake.$a; adb logcat -c
  done
done
say "double start"; press com.fake.open 0; press com.fake.open 5; logs
say "not installed"; press com.nope 3; logs
adb shell settings put system system_locales ko-KR
adb shell "setprop persist.sys.locale ko-KR; stop; start"; sleep 30; adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done; sleep 15
adb shell cmd uimode night yes
adb shell am start -W -n $P/$P.debug.press.FavoriteTestActivity; sleep 8
adb exec-out screencap -p > shots/1.png
adb shell input tap 900 320; sleep 2; adb exec-out screencap -p > shots/2.png
adb logcat -d -b crash | head -40 | sed 's/^/CMP crash /'
exit 0
