# Vozes pt-BR do TTS do Android (06/12/2026)

## Engine
`termux-tts-engines`: apenas `com.google.android.tts` (padrão).

## Códigos pt-BR no catálogo do app instalado
Fonte: `assets/voices-list-dsig.pb` do APK. Não indica quais estão baixadas; gênero não verificado.
afs, gia, kix, pfs, ptd, pte, ptg, pth, ptx, sta (prefixo `pt-br-x-`). `mul` e `new` também aparecem, mas não parecem ser vozes (inferência).

## `-v` não escolhe voz
- TextToSpeechAPI.java (master): `-v` vira a variante de `new Locale(...)`; `setVoice()` nunca é chamado.
- logcat, `-l pt -n BR`:

| -v | Voz despachada pelo Google TTS |
|---|---|
| nenhum | pt-br-x-afs-seanet-embedded |
| pt-br-x-afs-local | sem linha de despacho capturada (voz no encerramento: afs) |
| pt-br-x-ptd-local | pt-br-x-afs-seanet-embedded |
| voz-inventada-xyz | pt-br-x-afs-seanet-embedded |

## Áudios
Não gerados: o Termux:API só reproduz (`speak`), não grava em arquivo (`synthesizeToFile` não é usado).

## Estado
Nenhum código alterado. `falar()` continua no Piper (voz dii).

## Atualização: voz escolhida pelo usuário ("Voz III")
- `core/voz.py`: `falar()` voltou ao `termux-tts-speak -s MUSIC`, sem -l/-n/-v. Código do Piper removido; arquivos mantidos.
- Teste no modo de voz (transcrição simulada "que horas são", execução e fala reais): "Agora são 00:05."
- logcat: `For default lang pt-br ... (pt-br-x-pte-server)`, `TTS dispatch: pt-br-x-pte-seanet-embedded`. Antes era afs.
- Que "Voz III" seja `pte` é inferência; falta o usuário confirmar de ouvido.
