set -x
A=$(ls -d $ANDROID_HOME/build-tools/*/ | tail -1)
keytool -genkeypair -keystore k.jks -storepass android -keypass android -alias a -keyalg RSA -dname CN=a -validity 100
mkdir -p shots
for v in beta release; do
  ${A}zipalign -f 4 app/build/outputs/apk/$v/app-$v-unsigned.apk a.apk; ${A}apksigner sign --ks k.jks --ks-pass pass:android a.apk
  adb uninstall com.himanade.piano; adb install -r a.apk; adb logcat -c
  adb shell am start -W -n com.himanade.piano/com.manello.piano.MainActivity; sleep 12
  adb exec-out screencap -p > shots/$v-home.png
  for i in 1 2 3 4; do
    adb shell uiautomator dump /sdcard/u.xml; adb pull /sdcard/u.xml u.xml
    XY=$(python3 -c "
import re
for m in re.finditer(r'text=\"(Clair de lune|Für Elise|Moonlight Sonata[^\"]*)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',open('u.xml').read()):
    a=list(map(int,m.groups()[1:])); print((a[0]+a[2])//2,(a[1]+a[3])//2); break")
    [ -n "$XY" ] && break; adb shell input swipe 200 500 200 250; sleep 2
  done
  adb shell input tap $XY; sleep 8
  adb shell uiautomator dump /sdcard/u.xml; adb pull /sdcard/u.xml u.xml
  XY=$(python3 -c "
import re
m=re.search(r'content-desc=\"Play\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',open('u.xml').read())
if m: a=list(map(int,m.groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2)")
  adb shell input tap $XY; sleep 6
  adb exec-out screencap -p > shots/$v-play.png
  echo "ALIVE $v $(adb shell pidof com.himanade.piano)"; adb logcat -d | grep -E "FATAL|AndroidRuntime|Manello" | tail -30
done
