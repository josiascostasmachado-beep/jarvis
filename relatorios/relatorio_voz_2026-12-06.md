# Relatório: voz básica (06/12/2026)

## Feito
- Termux:API (app 0.53.0) e pacote termux-api instalados; microfone liberado pelo usuário.
- `core/voz.py`: `ouvir()` (limite 20s) e `falar()` (sem forçar idioma, volume de mídia).
- `core/main.py`: modo `--voz`; modo de texto mantido. Registro em `logs/voz.jsonl`.
- Duas entradas erradas apagadas do histórico (11 -> 9).

## Tentativas reais (logs/voz.jsonl, horário do registro)
| Hora | Transcrição | Ouvir | Executar |
|---|---|---|---|
| 23:20:04 | nada (tempo esgotado) | 20,02s | - |
| 23:20:57 | nada (tempo esgotado) | 20,01s | - |
| 23:21:50 | nada (tempo esgotado) | 20,01s | - |
| 23:22:09 | nada | 8,05s | - |
| 23:22:23 | "February Habra" | 5,00s | 10,97s (conversa) |
| 23:22:56 | "yeah I've been to" | 5,73s | 22,22s (conversa) |
| 23:32:51 | "try to put it up a little WhatsApp" | 6,50s | 18,76s (conversa, resposta em inglês) |

## Resultado
- Reconhecimento: nenhuma transcrição em português. O teste dos 5 comandos não foi concluído.
- Fala: responde em português, avaliada pelo usuário como robótica; a mudança nos parâmetros não fez diferença audível.

## Próximos passos
1. Ajustar o idioma de voz no app Google (não confirmado se já foi feito antes de 23:32).
2. Se continuar em inglês: testar Whisper local com português fixo.
3. Escolher outra voz pt-BR nas configurações de texto para voz.

## Atualização: idioma e Piper
- Causa do inglês: o app Termux:API fixa `EXTRA_LANGUAGE = "en-US"` (SpeechToTextAPI.java, linha 148 do master). `termux-speech-to-text -l` não existe.
- `ouvir()` preparado para Whisper local (`-l pt`), NÃO testado: `apt-get install ffmpeg whisper.cpp` foi bloqueado pelo modo automático. Modelos baixados em `models/voz/whisper/`.
- `falar()` usa Piper (binário 2023.11.14-2 aarch64 em `tools/piper_dl/`) e `termux-media-player`.
- Vozes: dii (feminina, padrão, licença CC BY-NC-ND 4.0), faber e cadu (masculinas). Configs de faber e cadu ajustados (removidos fonemas de 2 caracteres; originais em `.original`).
- Geração: cerca de 4 a 5s para 11s de áudio.
- Amostras em `amostras_voz/` e em Download no celular.
- Teste dos 5 comandos: pendente.

## Atualização: Whisper em uso (teste real do usuário)
- Whisper (português fixo) funciona, mas com o modelo base errou muito ("puxarvis", "reição"). Voz do Android (Voz III / pte) confirmada pelo usuário.
- "Conseguiu abrir o WhatsApp pra mim?" não executou: o roteador só reconhecia "abre"/"abri", não "abrir".
- Mudanças: modelo padrão small-q5_1; `-t 8 -ac 400`; dica de vocabulário (--prompt); filtro de alucinações; roteador e `NOME_APP` aceitam abre/abri/abra/abrir; nome "Jarvis" (e variações como "puxarvis") removido do começo da frase.
- Tempo medido num áudio sintético de 11s: small 24s -> 10s com `-ac`; base 10s -> 5s. Precisão no microfone não medida.
- `JARVIS_GUARDAR_AUDIO=1` guarda o último áudio em `tmp_voz/ultima_*.wav` para diagnóstico.
