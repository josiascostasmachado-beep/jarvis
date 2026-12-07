# Checklist da Parte B — testes que dependem do Josias (2026-12-06)

Não executados. Pré-requisito geral: APK novo instalado (já está), `~/jarvis/app/.token` existe, 0.6B no ar (`bash ~/jarvis/scripts/start_model.sh 0_5b`).
Atalhos usados abaixo (cole no terminal do Termux):
```bash
T=$(cat ~/jarvis/app/.token)
st(){ curl -s -H "X-Jarvis-Token: $T" localhost:8765/status; echo; }
mic(){ ~/jarvis/rish2 -c 'cmd appops get com.josias.jarvis RECORD_AUDIO' | grep -q running && echo "MICROFONE ABERTO" || echo "microfone solto"; }
PY="cd ~/jarvis/core && python3 main.py --voz --bolha"
```
Dica: ao rodar o Python em segundo plano use `nohup bash -c "$PY" > ~/jarvis/logs/fluxo.out 2>&1 &` e guarde o PID (`echo $!`).

---
## 1. Heartbeat: sem Python, "Jarvis" não faz nada
1. `eval "$PY"` (ou em segundo plano). Espere "[ativação] escutando". `st` → `"escuta":true,"motivo":""`; `mic` → ABERTO.
2. Mate o Python: `kill -9 <PID>` (pior caso, sem aviso).
3. Em ≤ 7 s: `st` → `"escuta":false,"pausada":true,"motivo":"sem_python"`; `mic` → solto; bolha com núcleo cinza.
4. **Josias** diz "Jarvis" 3 vezes, perto. **Esperado:** nada: sem vibração, bolha não muda, sem reconhecimento.
5. Suba o Python de novo: em ≤ 3 s volta `"escuta":true`, `mic` ABERTO e um "Jarvis" funciona.
6. Saída limpa: `kill -TERM <PID>` → `st` na hora: `sem_python`, `mic` solto, estado `espera`.

## 2. Reiniciar o Python com o app pausado → continua pausado
1. Toque longo na bolha (núcleo cinza) ou `curl -s -H "X-Jarvis-Token: $T" "localhost:8765/escuta?ativa=0"`.
2. Pare e reinicie o Python (`$PY`). Espere 10 s.
3. **Esperado:** `st` → `"motivo":"manual"`, `"escuta":false`; `mic` solto; "Jarvis" não faz nada.
4. Toque longo de novo → `"motivo":""`, `mic` ABERTO. (Já medido com o Python real em 2026-12-06; repetir com voz.)

## 3. Indicador verde apaga
Olhar o ponto verde no canto da tela (barra de status):
- a) Pausa manual (toque longo) → apaga em ≤ 1 s. `mic` solto.
- b) Python morto (`kill -9`) → apaga em ≤ 7 s.
- c) Retomar / Python de volta → acende.
Anotar: apagou? em quanto tempo (aprox.)?

## 4. calibrar.sh completo e aplicação do limiar
```bash
cd ~/jarvis/app/testes && ./calibrar.sh        # ≈ 15 min; Claude Code pode ficar fechado
```
- O script fala as instruções; o microfone é armado ANTES do aviso na bolha (toast + vibração "diga: Jarvis").
- 20 amostras (5 perto/normal, 4 perto/baixa, 5 a 1–2 m normal, 4 a 1–2 m baixa, 2 variadas). Se uma falha, repete até 3 vezes.
- Depois 10 min de negativo: TV, conversa, cozinha. **Não diga "Jarvis".**
- No fim ele mostra distâncias dos positivos, as 8 menores do negativo e o limiar sugerido (0,98 × menor negativo) e pergunta `[s/N]`.
- **Esperado:** o limiar atual (0,3486) só muda se você digitar `s`. Conferir: `curl -s -H "X-Jarvis-Token: $T" localhost:8765/config` → `limiar` igual ao sugerido (se `s`) ou ao antigo (se `N`).
- Atenção: o cadastro antigo é substituído na 1ª amostra nova.

## 5. 20 "Jarvis" e 30 min de ambiente
```bash
curl -s -H "X-Jarvis-Token: $T" "localhost:8765/scores?reset=1" >/dev/null
```
- a) Taxa de acerto: **Josias** diz "Jarvis" 20 vezes (mistura de distâncias/volumes), esperando ~5 s entre cada, **com o Python NÃO atendendo** (para contar só detecções use `/scores`; com o Python rodando cada acerto abre o reconhecimento). Rode o Python e conte as linhas `[ativação] Jarvis` em `~/jarvis/logs/fluxo.out`, ou conte em `~/jarvis/logs/ativacao.jsonl`. Meta definida por você; registrar acertos/20.
- b) 30 min de ambiente normal, sem dizer "Jarvis", Python rodando: `grep -c 'Jarvis (score' ~/jarvis/logs/fluxo.out` (ou `wc -l` em `ativacao.jsonl` antes/depois). **Meta: 0 disparos.**
- Ao fim: `curl -s -H "X-Jarvis-Token: $T" localhost:8765/scores` → ver `gate` (`passou`, `rej_dur`, `rej_esp`, `ult_dur`, `ult_zcr`). Se acertos caírem por `rej_dur`/`rej_esp`, afrouxar: `/config?dur_max=2&zcr_min=0.02&zcr_max=0.45` (ou `gate=0` para desligar).

## 6. latencia.sh com o Claude Code fechado
```bash
# feche o Claude Code; num terminal Termux separado:
cd ~/jarvis/app/testes && ./latencia.sh
```
- Cinco comandos: "que horas são", "desliga o wifi", "liga o wifi", "pausa a música", "toca a música" (executa de verdade; ponha uma música tocando).
- **Esperado:** tabela no fim e linhas em `~/jarvis/logs/latencia.jsonl` com `fim_fala_s`, `texto_s`, `motor`, `classificacao_s`, `execucao_s`, `inicio_resposta_s`, `total_s` (segundos desde a detecção).
- Atenção: "desliga o wifi" derruba a rede; com motor `padrao` o "liga o wifi" pode falhar (o `ondevice` não precisa de rede). Registrar o motor.
- O script recusa rodar com o Claude Code aberto (`--forca` ignora).

## 7. Bloqueado
1. Bloqueie a tela (botão de energia), Python rodando.
2. "Jarvis, que horas são" → **responde** (hora é permitida bloqueado).
3. "Jarvis, abre a Netflix" → **recusa**: "O celular está bloqueado. Desbloqueia pelo terminal…".
4. "Jarvis, desbloqueia o celular" → recusa (desbloqueio nunca por voz).

## 8. Auto-ativação
Python rodando, tela desbloqueada. Peça um comando que gere resposta longa ("Jarvis, que horas são") e, durante a fala do Jarvis, diga nada.
Alternativa: faça o Jarvis falar "Jarvis" (`termux-tts-speak -s MUSIC "Jarvis"`) com o app em `espera` e depois com a bolha em `falando` (`curl ... "/estado?nome=falando"`).
**Esperado:** em `falando` não dispara; (em `espera` o TTS pode disparar: anotar, é limitação conhecida). `grep -c 'Jarvis (score' ~/jarvis/logs/fluxo.out` não aumenta no caso `falando`.

## 9. "Para de ouvir" por voz real
1. Python rodando. "Jarvis" → (vibra) → "para de ouvir".
2. **Esperado:** Jarvis fala "Pronto, parei de ouvir…"; `st` → `"motivo":"manual"`; `mic` solto; ponto verde apagado; núcleo cinza.
3. Voltar: toque longo na bolha → `"motivo":""`.

## 10. CPU em silêncio e com TV
Medidor (60 s cada; ajuste `PID`):
```bash
PID=$(~/jarvis/rish2 -c "/system/bin/pidof com.josias.jarvis" | tr -d '\r'); a(){ ~/jarvis/rish2 -c "/system/bin/cat /proc/$PID/stat" | sed 's/.*) //' | awk '{print $12+$13}'; }
A=$(a); T0=$(date +%s.%N); sleep 60; B=$(a); T1=$(date +%s.%N); python3 -c "print(f'CPU {($B-$A)/100/($T1-$T0)*100:.2f}% de 1 núcleo')"
```
- a) Pausado (referência medida em 2026-12-06: 0,08 %).
- b) Ativo em silêncio, Python rodando.
- c) Ativo com TV ligada (conversa/áudio contínuo), Python rodando.
- Registrar também `curl ... /scores` (`cpu_pipeline_ms`, `gate`). Com o gate, o pipeline só roda depois do fim da fala e só se passar nos critérios: esperado menos CPU com TV do que antes (comparar com `relatorio_analise_completa` §4.4).
