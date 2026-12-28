adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
(adb logcat -v time > logcat.txt &)
(while true; do date +%T; free -m | grep Mem; ps -eo rss,comm --sort=-rss | head -3 | tail -2; sleep 2; done > memory.txt 2>&1 &)
for i in 1 2 3 4 5 6 7 8; do
  echo "== round $i $(date +%T)"
  timeout 150 adb shell am instrument -w -e class com.manello.piano.PlaySongTest#$1 com.manello.piano.test/androidx.test.runner.AndroidJUnitRunner | grep -E "OK|FAIL|Error|crash|Process"
  timeout 10 adb shell true || { echo "THE PHONE DIED"; break; }
done
tail -24 memory.txt
grep -E "I/Manello" logcat.txt | tail -12
tail -40 logcat.txt
sudo dmesg | tail -8
ls -la /tmp/android-runner/ 2>/dev/null
exit 0
