import sys, json, io, base64, gzip, contextlib, tempfile, pathlib, shutil
core, cenario = sys.argv[1], sys.argv[2]
sys.path.insert(0, core)
import android_bridge as ab, mapas, main
tmp = pathlib.Path(tempfile.mkdtemp())/"m.json"
shutil.copy("/data/data/com.termux/files/home/jarvis/relatorios/backup_pre_aprendizado/mapas_apps.json", tmp)
mapas.ARQUIVO = tmp
ab.time.sleep = lambda s: None
el = lambda t,x,y,o="text": {"texto":t,"x":x,"y":y,"origem":o}
INICIO = [el("Início",100,150)]
FILEIRA = INICIO+[el("Continuar assistindo como X",300,500), el("Reproduzir Y",186,700,"content-desc")]
DETALHE = [el("Para cima",50,150)]
PLAYER="mCurrentFocus=com.netflix.mediaclient/PlayerActivity"; HOME="mCurrentFocus=com.netflix.mediaclient/o.mMB"
taps = {"ok":[True], "visivel":[False,True], "buscar":[False,True], "detalhe":[False,True], "cancela":[False], "semmapa":[True], "doisfalhos":[False,False,True]}[cenario]
telas = {"ok":[], "visivel":[FILEIRA], "buscar":[INICIO,INICIO,FILEIRA], "detalhe":[DETALHE,FILEIRA], "cancela":[DETALHE]*9, "semmapa":[FILEIRA], "doisfalhos":[FILEIRA,FILEIRA,FILEIRA]}[cenario]
log=[]
def ex(c):
    log.append(c)
    if "input tap" in c and "PlayerActivity" in c: return PLAYER if taps.pop(0) else HOME
    return HOME
def ler(): log.append("LER"); return telas.pop(0)
def rl(d,v,e=0): log.append(f"ROLAR_LER {d} {v} {e}"); return telas.pop(0)
ab.executar=ex; ab.ler_tela=ler; ab._rolar_varias_e_ler=rl
ab.recusa_por_bloqueio=lambda:None
ab.abrir_e_ler=lambda *a,**k:("aberto",[el("Minha Netflix",900,2300)])
if cenario=="semmapa": tmp.write_text('{"netflix":{"perfil":{"x":225,"y":2003}}}')
out=io.StringIO()
with contextlib.redirect_stdout(out): main.continuar_netflix()
m=json.loads(tmp.read_text())
r=m.get("netflix:continuar")
if r: p=r["passos"]; fim=(p[1]["vezes"],p[-1]["x"],p[-1]["y"],m["netflix"]["perfil"])
else: n=m["netflix"]; fim=(n.get("rolagens"),n.get("item",{}).get("x"),n.get("item",{}).get("y"),n["perfil"])
msg=[l for l in out.getvalue().splitlines() if l.startswith(("Toque","Não consegui","Fileira"))]
print(json.dumps({"cmds":log,"fim":fim,"msg":msg[-1:]},ensure_ascii=False))
if "-v" in sys.argv: print(out.getvalue(), file=sys.stderr)
