P=eu.darken.capod
say() { echo "CMP ## $*"; }
logs() { adb logcat -d -s FAKE:I | grep FAKE | sed 's/^.*FAKE *: /CMP    /'; adb logcat -c; }
press() { adb shell am broadcast -a $P.PRESS_TEST -p $P --es what $1 >/dev/null; sleep 4; }
game() { adb shell am start -n com.fake.game/fake.FakeActivity >/dev/null 2>&1; sleep 3; }
adb root >/dev/null 2>&1; sleep 3; adb wait-for-device
for f in fakes/fake-*.apk; do adb install -g $f | sed 's/^/CMP /'; done
adb install app/build/outputs/apk/foss/debug/app-foss-debug.apk | sed 's/^/CMP /'
adb shell am start -W -n $P/$P.main.ui.MainActivity >/dev/null; sleep 6
adb logcat -c
say "music starts, then the game with its own session"
adb shell am start -n com.fake.music/fake.FakeActivity >/dev/null 2>&1; sleep 3
adb shell input keyevent KEYCODE_HOME; game; logs
say "OLD WAY: media key while music plays, game sound after it"
press key; game; logs
say "OLD WAY: media key to resume"
press key; logs
adb shell dumpsys media_session | grep -iE "Media button session|Sessions Stack|package=com.fake|state=PlaybackState" | sed 's/^/CMP    /' | cut -c1-140
say "NEW WAY without access"; press direct; logs
adb shell cmd notification allow_listener $P/$P.common.music.MusicSessionListenerService
say "make music paused, game sounding"; game; logs
say "NEW WAY 1"; press direct; logs; game; logs
say "NEW WAY 2"; press direct; logs; game; logs
say "NEW WAY 3"; press direct; logs
say "NEW WAY next"; press next; logs
adb shell dumpsys notification | grep -i -A3 "live notification listeners" | sed 's/^/CMP    /'
say "camera"
adb shell settings put secure enabled_accessibility_services $P/$P.reaction.core.camera.CameraRemoteService
adb shell settings put secure accessibility_enabled 1; sleep 4
press shoot; logs
adb shell am start -n com.fake.camera/fake.FakeActivity >/dev/null 2>&1; sleep 4
press shoot; logs
adb shell input keyevent KEYCODE_HOME; sleep 3; press shoot; logs
say "live listen"
adb shell pm grant $P android.permission.RECORD_AUDIO
adb shell am start -n $P/$P.main.ui.MainActivity >/dev/null; sleep 3
adb shell am start-foreground-service -n $P/$P.common.livelisten.LiveListenService 2>&1 | sed 's/^/CMP    /'; sleep 4
adb logcat -d | grep -i "LiveListen" | tail -8 | cut -c1-220 | sed 's/^/CMP    /'
adb shell pidof $P | sed 's/^/CMP pid /'
adb logcat -d -b crash | head -40 | sed 's/^/CMP crash /'
exit 0
