# Usage: stress.sh TEST ROUNDS. Repeats one test and says why the app or the phone died, if they do.
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -G 8M
(adb logcat -b all -v time > logcat.txt &)
(while true; do echo "$(date +%T) $(ps -eo rss,comm --sort=-rss | grep qemu | head -1) $(timeout 5 adb shell cat /proc/meminfo | grep -E 'MemAvailable|SwapFree' | tr -s ' ' | tr '\n' ' ') $(timeout 5 adb shell ps -A -o RSS,NAME | grep -E 'com.manello.piano$')"; sleep 3; done > memory.txt 2>&1 &)
died=0
for i in $(seq 1 $2); do
  echo "== round $i $(date +%T)"
  timeout 170 adb shell am instrument -w -e class com.manello.piano.PlaySongTest#$1 com.manello.piano.test/androidx.test.runner.AndroidJUnitRunner | grep -E "OK|FAIL|Error|rash|Process|Exception" | head -8
  timeout 10 adb shell true || { echo "THE PHONE DIED"; died=1; sudo gdb -batch -ex "set pagination off" -ex "thread apply all bt 14" -p $(pgrep -f qemu-system | head -1) > gdb.txt 2>&1; break; }
done
echo "== memory"; tail -45 memory.txt
echo "== manello"; grep -aE " ?[IWE]/Manello" logcat.txt | tail -50
echo "== crashes"; grep -aE "AndroidRuntime|F/libc|F/DEBUG|lowmemorykiller|am_proc_died|am_kill|am_crash|am_anr|OutOfMemory|OpenGLRenderer|EGL_emul|Choreographer" logcat.txt | grep -v "Calling main entry\|VM exiting\|START com" | cut -c1-260 | grep -a -n "" | tail -120
echo "== stuck"; top -b -H -n1 -p $(pgrep -f qemu-system | head -1) | head -22; grep -aE "^Thread|^#" gdb.txt | cut -c1-170 | grep -av "libc.so\|start_thread" | head -260
echo "== end"; sudo dmesg | grep -iE "qemu|segfault|oom|trap" | tail
sudo find /tmp/android-runner -type f | head -20
pip install -q --break-system-packages minidump 2>&1 | tail -1
for d in $(sudo find /tmp/android-runner -name "*.dmp"); do sudo chmod a+r $d; python3 .github/dump.py $d; done
exit $died
