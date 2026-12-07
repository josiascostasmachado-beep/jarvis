cd ~/jarvis; O=app/testes/p1_$1
( timeout 20 termux-speech-to-text > $O.stt 2>&1; echo "rc=$?" >> $O.stt ) &
sleep 8
./rish2 -c "/system/bin/dumpsys audio" | grep -iE "rec|capture|source" | grep -iE "pid|uid|package|session|record" 
wait
./rish2 -c "/system/bin/logcat -d" | grep -iE "speech|recogni|termux|voice|audiorecord|mic" | grep -v -iE "Aconfig|SmartPower|Perf|Miui" | cut -c1-200 | tail -n 40 > $O.log
echo FIM >> $O.stt
