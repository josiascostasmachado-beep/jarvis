"""Uso: python3 cpu.py <estado> <segundos>  -> CPU média (100% = 1 núcleo) e RAM do app, via /proc."""
import re, subprocess, sys, time, urllib.request
R = "/root/jarvis/rish2"; tok = open("/root/jarvis/app/.token").read().strip()
def sh(c):
    for _ in range(5):
        o = subprocess.run([R, "-c", c], capture_output=True, text=True).stdout
        if o.strip(): return o
        time.sleep(0.5)
    return ""
def estado(n):
    urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8765/estado?nome=" + n, headers={"X-Jarvis-Token": tok}), timeout=3).read()
est, seg = sys.argv[1], int(sys.argv[2])
pid = sh("/system/bin/pidof com.josias.jarvis").split()[0]
estado(est); time.sleep(4)
def amostra():
    t = time.monotonic(); o = sh(f"/system/bin/cat /proc/{pid}/stat"); t = (t + time.monotonic()) / 2
    f = o.rsplit(")", 1)[1].split(); return int(f[11]) + int(f[12]), t
a = amostra(); time.sleep(seg); b = amostra()
print(f"{est}: CPU média {((b[0]-a[0])/100)/(b[1]-a[1])*100:.1f}% de 1 núcleo em {b[1]-a[1]:.0f}s")
m = None
for _ in range(4):
    m = re.search(r"TOTAL PSS: *(\d+)", sh("/system/bin/dumpsys meminfo com.josias.jarvis"))
    if m: break
print("  PSS", m.group(1) if m else "?", "kB;", sh(f"/system/bin/grep VmRSS /proc/{pid}/status").strip())
estado("espera")
