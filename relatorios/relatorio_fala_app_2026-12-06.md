# Relatório: git privado + fala pelo app (2026-12-06/07)

Legenda: **medido** = visto no aparelho; **inferido** = deduzido; **pendente** = depende do Josias.

## Passo 0 — o que encontrei
| Item | Estado ao retomar |
|---|---|
| `~/jarvis/.git` | já existia (branch `master`, 1 commit "Estado atual do Jarvis", 102 arquivos). Renomeei para `main`. |
| `.gitignore` | já existia e estava correto (segredos, modelos, build, sdk, logs, tmp_voz, resign, kali/proot…). Mantido. |
| `README.md`, remoto | não existiam: feitos agora. |
| Tarefa 2 pela metade (não commitada) | `JarvisService.java` (TextToSpeech + rota `/falar` + eventos), `AndroidManifest.xml` (`<queries>` TTS_SERVICE), `core/bolha.py` (`falar_app`), `core/voz.py` (tenta o app antes do termux). Estava completo e coerente: só faltava compilar, instalar, medir e commitar. Nada refeito. |
| Compila? | sim, `build.sh` ok; `install.sh` "ok" (1ª tentativa). |

## Tarefa 1 — Git
- Repositório: https://github.com/josiascostasmachado-beep/jarvis — **PRIVATE** (confirmado por `gh repo view --json visibility`).
- Entraram 104 arquivos: `core/`, `app/` (src, manifest, build.sh, install.sh, testes), `scripts/`, `memory/` (perfil, personalidade, mapas), `relatorios/` (inclui backups .py/.java antigos), `ui/`, `rish`, `rish2`, `README.md`, `.gitignore`, análise inicial.
- Ficaram **fora**: `app/.token`, `app/.senha`, `*.jks`, `models/`, `whisper.cpp/`, `app/sdk`, `app/lib`, `app/modelos`, `app/assets`, `app/build`, `resign/` (APKs), `logs/`, `tmp_voz/`, `amostras_voz/`, `.venv/`, `openjarvis*/`, `tools/`, `termux-api-work/`, `rish_shizuku.dex`, `__pycache__`, `*.log`, histórico de conversa.
- **Varredura de segredos (antes do 1º push):** busquei o conteúdo real de `app/.token` e `app/.senha` em todos os arquivos que entram (relatórios incluídos) **e em todo o histórico git**: 0 ocorrências. Busca por padrões (`gho_`, `sk-`, `AIza`, chaves PEM, `storepass`/`keypass`): só `build.sh` referencia `--ks-pass file:.senha` (caminho do arquivo, não a senha). Nenhuma substituição por `[REMOVIDO]` foi necessária. Nenhum commit com segredo.
- Observação: `memory/perfil_usuario.md` (dados pessoais do Josias) está no repo; ok por ser privado.
- README: estrutura, reconstrução (pacotes, modelos com URL/arquivo, whisper.cpp, SDK, build/install, rish2/Shizuku, reassinatura da família Termux sem senhas, backup das chaves). A parte de reassinatura é um roteiro geral (apktool/zipalign/apksigner); **não foi reexecutada** nesta sessão.
- **Backup das chaves: pendente do Josias** (a senha do gpg precisa ser digitada por ele; não a vejo nem a salvo). Comando no fim.

## Tarefa 2 — Fala pelo app
- `TextToSpeech` iniciado uma vez em `onCreate`, motor e voz **padrão** (sem `setVoice`). Log do app: motor `com.google.android.tts`, voz `pt-BR-language`, locale `pt_BR`; `settings` do sistema: `tts_default_synth=com.google.android.tts`, `tts_default_locale=...:pt_BR`. O `termux-tts-speak` (sem `-n/-l/-v`) usa o mesmo motor e a voz padrão do mesmo locale, então **é a mesma voz por construção**; que seja a "Voz III" só o ouvido do Josias confirma (**pendente**).
- Stream: `termux-tts-speak -s MUSIC` (o Python passava MUSIC) → no app, `STREAM_MUSIC` + `USAGE_MEDIA`/`CONTENT_TYPE_SPEECH`. Velocidade/tom 1.0 como o Termux (o sistema tem velocidade 118%, que o app herdaria).
- `/falar?texto=` (token) → eventos `inicio_fala` e `fim_fala` (UtteranceProgressListener) pela espera longa do `/eventos`. `/falar?parar=1` interrompe.
- Python: `voz.falar()` → `bolha.falar_app()` espera `fim_fala` (limite 15 s + texto/6 s; se o áudio não começar em 6 s, para e cai no `termux-tts-speak`). `JARVIS_FALA=termux` força o caminho antigo. A bolha já fica em "falando" durante a fala e a palavra de ativação é ignorada nesse estado (`palavra.ignorar`).
- Limitação conhecida: durante `falar_app`, eventos do app de outro tipo recebidos naquele intervalo são descartados (a ativação está ignorada nesse estado, então não deveria haver).

### Tempos (chamada até o início do áudio; mesmo método do `medir_tts.py`, dumpsys do player do Google TTS, resolução ~0,3 s — **medido**)
| Texto | Antes (termux-tts-speak) | Depois (app) |
|---|---|---|
| 6 palavras ("Agora são nove e cinquenta e sete."), 5 repetições | 4,0 / 4,2 / 4,4 / 4,8 / 8,8 s (mediana **4,4 s**) | 1,70 / 0,83 / 1,00 / 1,39 / 1,21 s (mediana **1,21 s**, média 1,23 s) |
| "Oi.", 5 repetições | 4,6 e 6,3 s (2 medidas) | o áudio dura <0,9 s e a amostragem não o pegou; a chamada inteira, até o fim da fala, levou 0,72–0,84 s, logo o início ficou **≤ 0,84 s** |

Ganho ≈ 3,2 s no texto de 6 palavras. Ainda passa de 1 s no texto de 6 palavras (mediana 1,21 s, em parte resolução da amostragem; o `onStart` do app chegou em ~0,03 s após a chamada, mas isso é início de síntese, não de áudio). Caminho antigo continua como reserva.

Arquivos: `app/testes/medir_fala_app.py`, `logs/tts_medicao_app.jsonl` (log local).

## Tarefa 3 — Teste real (pendente do Josias)
Script pronto: `bash ~/jarvis/app/testes/teste_real.sh` (rodar com o Claude Code **fechado**). Ele sobe o Python no modo novo, guarda o log em `logs/teste_real_<hora>.log`, e ao Ctrl+C mostra a tabela (`tabela_latencia.py`) e salva em `logs/teste_real_<hora>_tabela.txt`. Itens a confirmar visualmente: toast "Escuta pausada/retomada", vibração dupla + toast "Jarvis desligado no Termux" + bolha cinza escura tracejada com o Python parado, e a voz da resposta (Voz III).

- Tabela por etapa: **pendente** (será preenchida na análise do log)
- Causa do "espera" entre "ouvindo" e "pensando": **pendente** (o `tabela_latencia.py` imprime a origem na 1ª ocorrência)

## Regras mantidas
Limiar, cadastro, router e visual não foram tocados. Desbloqueio continua só pelo terminal, nunca por voz.
