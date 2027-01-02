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
adb install -r fakes/fake-open.apk >/dev/null; adb shell cmd deviceidle whitelist -$P
adb shell settings put system system_locales ko-KR
adb shell "setprop persist.sys.locale ko-KR; stop; start"; sleep 30; adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done; sleep 15
adb shell cmd uimode night yes
adb shell am start -W -n $P/$P.debug.press.FavoriteTestActivity; sleep 8
shot() { adb exec-out screencap -p > shots/$1.png; python3 -c "import PIL" 2>/dev/null || pip install -q --break-system-packages pillow >/dev/null 2>&1; python3 -c "from PIL import Image; im=Image.open('shots/$1.png').convert('RGB'); im.resize((540, im.height*540//im.width)).save('shots/$1.jpg', quality=70)"; echo "SHOTBEGIN$1"; base64 -w 3000 shots/$1.jpg | sed 's/^/B64:/'; echo SHOTEND; }
shot 1
adb shell uiautomator dump /sdcard/u.xml >/dev/null; XY=$(adb shell cat /sdcard/u.xml | grep -o 'checkable="true"[^>]*bounds="[^"]*"' | head -1 | grep -o '[0-9]*' | tail -4 | tr '\n' ' '); set -- $XY; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 3; shot 2
T=$(adb shell cat /sdcard/u.xml | grep -o 'text="Fake open"[^>]*bounds="[^"]*"' | head -1 | grep -o '[0-9]*' | tail -4 | tr '\n' ' '); set -- $T; adb shell uiautomator dump /sdcard/u.xml >/dev/null; T=$(adb shell cat /sdcard/u.xml | grep -o 'text="Fake open"[^>]*bounds="[^"]*"' | head -1 | grep -o '[0-9]*' | tail -4 | tr '\n' ' '); set -- $T; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 2; shot 3
adb logcat -d -b crash | head -40 | sed 's/^/CMP crash /'
exit 0
