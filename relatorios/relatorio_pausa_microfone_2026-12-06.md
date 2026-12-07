# Pausa da escuta solta o microfone — 2026-12-06

**Resultado:** o código já fazia o que a tarefa pede, então **não alterei nenhum arquivo**. `PalavraAtivacao.parar()` faz `stop()` + `release()` e encerra a thread. `iniciar()` cria um `AudioRecord` novo e recalibra o piso por 1,2 s. `pausarEscuta()` grava `pausada` nas prefs. Os três caminhos de pausa passam por ela. Meu trabalho foi medir.

Legenda: **medido** = observado no aparelho; **inferido** = deduzido; **não testado**.

| # | Teste | Resultado | Status |
|---|---|---|---|
| 1a | Pausa por `/escuta?ativa=0` | `appops RECORD_AUDIO` deixou de mostrar `(running)`. `dumpsys audio` registrou `rec stop … pack:com.josias.jarvis` (17:04:22). `/status`: `escuta:false, pausada:true`. | medido |
| 1b | Pausa por toque longo (900 ms no centro da bolha) | Retomou e depois pausou. Na pausa o `(running)` sumiu e `/status` voltou a `escuta:false`. | medido |
| 1c | Pausa por voz ("para de ouvir") | Chamei o `executor_ativacao` real do `main.py`. Ele fez a chamada `/escuta?ativa=0` e o microfone liberou. Depois simulei `falando`→`espera`, que dispara o retorno automático de 3 s. 6 s depois continuava pausado e sem microfone. | medido (o texto foi injetado, o reconhecimento por voz não foi exercitado) |
| 1d | Indicador verde apagou | Não consegui ver a tela: o `screencap` via rish saiu corrompido. | **não testado**. Inferido: com `(running)` desligado e `rec stop` registrado, o indicador deve apagar. **Josias precisa confirmar.** |
| 2a | Retomar (rota e toque longo) | `(running)` voltou e o log mostrou `rec update` novo (riid diferente). `/scores` contou 451 chunks em ~9 s. | medido |
| 2b | "Jarvis" detectado após retomar | O detector usa o modelo da voz do Josias e eu não tenho como reproduzi-la. | **não testado**. Só ficou provado que o pipeline lê áudio de novo. |
| 3 | Pausar → reiniciar serviço (`force-stop` + `start-foreground-service`) | PID 22288 → 15779. O novo processo subiu com `pausada:true, escuta:false`. O `appops` mostrava o último uso de 51 s antes, ou seja, nenhum microfone aberto. | medido |
| 4 | CPU pausado, 60 s (`/proc/PID/stat`) | 5 ticks em 61,9 s = **0,08 % de 1 núcleo**. RSS 194 MB, 38 threads. | medido (o próprio polling via rish entra na conta) |
| — | Núcleo cinza na bolha pausada | Não alterei o visual. `aplicarVisual()` usa `escutaPausada ? "pausado"`. | inferido |

**Observações**
- O log `rec …` do `dumpsys audio` é um buffer circular e às vezes veio vazio. Por isso usei como prova principal a flag `(running)` do `appops`, junto com os eventos `rec stop` e `rec update` quando apareceram.
- **Ponto fora do escopo:** `modo_ativacao()` em `core/main.py:253` chama `retomar_escuta` ao iniciar. Se o Python for reiniciado com o app pausado, ele reabre o microfone sozinho. Isso contraria "pausado continua pausado". Não mexi, porque a tarefa limitava a mudança ao app. Se quiser, é uma linha.
- Primeira tentativa de teste da voz falhou por erro meu (token vazio no script), não do app. Repeti corretamente.
- Estado deixado: escuta **retomada** (o aparelho estava pausado quando comecei).
