# Relatório: toque longo, pausa sem_python e latência (2026-12-06)

Legenda: **medido** = visto no aparelho; **inferido** = deduzido do código; **não testado** = depende do Josias.

## Tarefa 1 — Toque longo e pausa

| Item | Onde | Resultado |
|---|---|---|
| Toque longo em qualquer modo | `JarvisService.java` `toqueLongo` (antes exigia modo app) | **medido**: modo app e modo home alternam pausa/retomada (`/status` `pausada` true/false, `motivo` manual) |
| Toast "Escuta pausada" / "Escuta retomada" | mesmo Runnable, usa o `toast()` existente | **inferido** (mesmo caminho do `/toast`; não consegui ver o toast: o screencap sai corrompido e a janela do toast não aparece no dumpsys) |
| sem_python: não retoma, vibração dupla + toast "Jarvis desligado no Termux" | `vibrarDuplo()` + toast | **medido** o não-retomar (continua `sem_python`, e com pausa manual o `manual` continua); vibração e toast **inferidos/não testados** |
| Visual sem_python | `BolhaView.java` estado `semPython`: núcleo cinza escuro `#4A5560`, contorno tracejado, sem brilho, rótulo "pausado". Manual continua cinza `#7A8794` | **não testado** visualmente (só compilado/instalado) |
| Prioridade visual | manual > sem_python > estado | por código |

Observação: logo após cada instalação a bolha ficou escondida até um `/mostrar`; o toque longo só foi testado com a bolha visível.

## Tarefa 2 — Latência

### A) Medição
`logs/latencia_detalhe.jsonl`, uma linha por atendimento (`main.py::_registrar_detalhe`), em ms epoch:
- **App** (nos eventos `ativacao`/`fala`): `t_det`, `t_inicio_rec`, `t_pronto`, `t_inicio_fala`, `t_fim_fala`, `t_resultado`.
- **Python**: `evento_recebido`, `texto_recebido`, `pensando_enfileirado/enviado`, `fim_classificacao`, `fim_execucao`, `tts_inicio`, `tts_fim`.
- **Estados da bolha**: rota nova `/estados?desde=` devolve cada estado aplicado (`t` aplicado, `rec` pedido recebido, `origem`: `python`, `app:deteccao`, `app:timeout_8s`, `app:trava_120s`, `app:pausa`, `app:sem_python`…). `envios_estado` mostra enfileirado → HTTP → enviado de cada `/estado` no Python.
- `modo_lat` (`novo`/`antigo`) vai em cada linha. `JARVIS_LAT=antigo` recria o comportamento anterior (consulta curta, fila única, rish2 para bloqueio e hora) para o "antes". O app é o mesmo nos dois (a espera longa é opcional por parâmetro).
- `app/testes/tabela_latencia.py` gera a tabela por etapa (mediana) por modo e a linha do tempo dos estados, destacando "espera" entre "ouvindo" e "pensando".

### B) Atrasos removidos
1. **Espera longa**: `/eventos?espera=1` responde ao primeiro evento ou após 10 s (`JarvisService.java`). Heartbeat: enquanto há chamada pendente o Python conta como vivo; `/python?vivo=0` acorda e derruba na hora; se o Python morre, o app percebe o socket fechado. **medido**: 12 s sem eventos continuam vivos; `kill -9` do Python → `sem_python` em 1,9 s. A rota `/eventos` sem parâmetro continua igual. Python: thread própria de consulta (`bolha.py::_consultar`).
2. **Bloqueio**: `android_bridge.esta_bloqueado()` lê `bloqueado` do `/status` do app; rish2/dumpsys só se o app não responder. **medido**.
3. **hora_atual**: `datetime.now()` (batido com o `date` do rish: 21:46 nos dois). **medido**.
4. **/estado com prioridade**: `PriorityQueue` (estado = 0). **medido**: `/estado` enviado em 10–30 ms mesmo com 10 toasts na fila.

### Tempos medidos (sintético: "que horas são" injetado, sem voz — só as etapas do Python)
| Etapa | antigo | novo |
|---|---|---|
| "pensando" enviado → fim da classificação (inclui checagem de bloqueio) | 3493 ms | 6 ms |
| classificação → fim da execução (hora_atual) | 4603 ms | 8 ms |
| TTS (chamada → fim) | 7360 ms | 8752 ms |

Uma execução cada; o sintético não cobre as etapas do app. A tabela completa com 5 "Jarvis" reais **não foi feita** (**não testado**, precisa do Josias).

### "espera" entre "ouvindo" e "pensando"
**Não reproduzido** (precisa da voz) e não encontrei no código quem o cause de forma inequívoca. Candidatos: `/estado espera` atrasado do atendimento anterior chegando depois do novo "ouvindo" (a fila FIFO antiga com o heartbeat podia atrasar), `app:timeout_8s`, ou o `volta()` de 2 s do `executado`. Com a instrumentação, o `tabela_latencia.py` imprime `>> 'espera' entre ouvindo e pensando: aplicado por '<origem>'`, o que decide a causa na primeira ocorrência.

### C) TTS (só medição; falar() e voz intactos)
`app/testes/medir_tts.py` (início do áudio visto pelo player do `com.google.android.tts` no `dumpsys audio`; resolução ~0,3 s, limite superior). **medido**, aparelho com carga baixa:
- Texto de 6 palavras, 5 repetições: 4,0 / 4,2 / 4,4 / 4,8 / 8,8 s até o áudio (mediana 4,4 s). Texto "Oi.": 4,6 e 6,3 s.
- Chamada vazia de qualquer `termux-*` (volume, vibrate): ~2,2 s. Ou seja, metade do atraso é o custo de chamar o Termux:API; o resto (~2 s) é o mecanismo de voz iniciar.
- **Passa de 1 s.** Opção, sem implementar: falar pelo próprio app com `android.speech.tts.TextToSpeech` já inicializado no serviço (voz padrão do sistema), via rota `/falar?texto=` e evento de fim de fala. Elimina os ~2,2 s do Termux:API; o início do motor deve cair para algo próximo de algumas centenas de ms (**inferido**, não medido). Riscos: ajuste do stream (MUSIC) e esperar o fim da fala (`UtteranceProgressListener`).

### D) Teste com o Josias — pendente
1. Fechar o Claude Code. Subir: `JARVIS_LAT=antigo python3 ~/jarvis/core/main.py --voz --bolha`; dizer 5× "Jarvis" + "que horas são"; Ctrl+C.
2. Repetir sem a variável (modo novo).
3. `python3 ~/jarvis/app/testes/tabela_latencia.py`.
As linhas sintéticas de teste foram movidas para `logs/latencia_detalhe_sintetico.jsonl`.

## Observações
- Instalar no Xiaomi falha às vezes com `INSTALL_FAILED_USER_RESTRICTED`; funcionou na 2ª/3ª tentativa. A versão instalada tem todas as mudanças.
- Rotas novas: `/estados`, `/eventos?espera=1` (opcional). Nenhuma rota existente mudou. Limiar, cadastro, router, token, falar()/voz: intactos. Desbloqueio continua só pelo terminal.
- Backups: `.bak` das versões anteriores de bolha/main/android_bridge estavam no scratchpad (já descartado).
- Estado deixado: app em `sem_python` (microfone solto), sem pausa manual.
