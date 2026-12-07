"""Eventos do app: consumidores simultâneos não perdem nada. App simulado em memória (sem aparelho, sem voz).
Uso: python3 teste_eventos.py"""
import sys
import threading
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "core"))
import bolha

falhas = 0


def conferir(nome, ok, detalhe=""):
    global falhas
    falhas += not ok
    print(f"{'ok    ' if ok else 'FALHOU'}  {nome} {detalhe}")


class AppSimulado(bolha.Bolha):
    """/falar aceita a fala; /eventos entrega o que for posto em self.pendentes."""

    def __init__(self):
        super().__init__()
        self.ativa = True
        self.pendentes, self.trava, self.n = [], threading.Lock(), 0

    def emitir(self, *evs):
        with self.trava:
            self.pendentes.extend(evs)

    def _chamar(self, rota, _timeout=1.5, **params):
        if rota == "/falar" and "texto" in params:
            self.n += 1
            return {"ok": True, "id": f"f{self.n}"}
        if rota == "/eventos":
            time.sleep(0.01)
            with self.trava:
                evs, self.pendentes = self.pendentes, []
            return evs
        return {"ok": True}


# 1) falar_app() esperando o fim_fala enquanto chegam fala, ativacao, toque e arraste
app = AppSimulado()
threading.Thread(target=app._consultar, daemon=True).start()
resultado = []
fala = threading.Thread(target=lambda: resultado.append(app.falar_app("oi")), daemon=True)
fala.start()
time.sleep(0.1)
app.emitir({"tipo": "inicio_fala", "id": "f1"}, {"tipo": "fala", "texto": "que horas são"},
           {"tipo": "ativacao", "ts": 1}, {"tipo": "toque"}, {"tipo": "arraste"},
           {"tipo": "fim_fala", "id": "f99", "erro": 0})
time.sleep(0.3)
conferir("falar_app ignora o fim de outra fala", fala.is_alive())
app.emitir({"tipo": "fim_fala", "id": "f1", "erro": 0})
fala.join(5)
conferir("falar_app termina com o fim_fala dele", resultado == [True], str(resultado))
for tipo in ("fala", "ativacao", "toque", "arraste"):
    ev = app.aguardar((tipo,), timeout=1)
    conferir(f"'{tipo}' preservado", bool(ev) and ev["tipo"] == tipo)

# 2) dois consumidores simultâneos, 500 eventos de cada tipo, intercalados
d = bolha.Despachante(maximo=1000)
recebidos = {"fala": [], "fim_fala": []}


def consumir(tipo):
    while len(recebidos[tipo]) < 500:
        ev = d.pegar((tipo,), 2)
        if ev is None:
            return
        recebidos[tipo].append(ev["i"])


consumidores = [threading.Thread(target=consumir, args=(t,)) for t in recebidos]
for c in consumidores:
    c.start()
for i in range(500):
    for tipo in recebidos:
        d.put({"tipo": tipo, "i": i})
for c in consumidores:
    c.join(15)
for tipo, lista in recebidos.items():
    conferir(f"consumidor de '{tipo}': 500 de 500, na ordem", lista == list(range(500)), f"({len(lista)})")

# 3) comando velho não é executado depois
sys.modules["bolha"] = bolha
import main

bolha._b = AppSimulado()
bolha._b.eventos.put({"tipo": "fala", "texto": "comando antigo", "t_det": 100})
bolha._b.eventos.put({"tipo": "fala", "texto": "comando novo", "t_det": 200})
conferir("só vale a fala da ativação atual", main.ouvir_do_app(200) == "comando novo")
bolha.VALIDADE_S["ativacao"] = 0.1
bolha._b.eventos.put({"tipo": "ativacao", "ts": 1})
time.sleep(0.2)
conferir("ativação vencida é ignorada", bolha._b.aguardar(("ativacao",), timeout=0.2) is None)

print(f"\n{falhas} falhas")
sys.exit(1 if falhas else 0)
