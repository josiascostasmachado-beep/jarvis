# Ativação por voz — estado parcial (2026-12-06)

## Etapa 0 — reconhecimento pt-BR (termux-speech-to-text)
- Teste automático com TTS: **não executado** (o usuário interrompeu; áudio sintético só foi usado depois, na etapa 1).
- Teste com o Josias: 2 tentativas (`desliga o wifi` e a 1ª frase), ambas **sem texto, timeout de 15 s**. Um teste manual de 25 s também voltou vazio (rc=124).
- Conclusão: transcrição pt-BR **não confirmada**. Regra do plano: NÃO trocar o `ouvir()`; segue o whisper.cpp.
- Aparte: o SpeechRecognizer do Google dentro do app (versão anterior) também não entregou "Jarvis"; esse código foi removido do app.

## Etapa 1 — motor: openWakeWord "hey_jarvis" (ONNX Runtime 1.32.0, arm64)
- Integra sem Gradle (classes.jar + libonnxruntime*.so empacotados no build.sh; modelos em assets). APK 39,7 MB.
- Carga dos 3 modelos: 250 ms. Buffer circular de 2 s só em memória (`ultimoTrecho()`), sem disco.
- VAD de energia com piso adaptativo (fator configurável, padrão salvo 5.0).
- CPU (1 núcleo = 100%): 19,6% sem VAD → 17,7% (piso adaptativo) → **10,6% com fator 5** (meta era 3%). Não atingida. RSS ~163 MB.
- Pontuações: TTS do sistema → ~0 (a voz sintética não aciona o modelo; calibração por TTS inválida).
  Voz do Josias: 1 detecção 0,98 em 5 min de teste livre; em teste dirigido (3x "hey Jarvis") máx. 0,26. **Taxa de acerto não medida ainda; sensibilidade baixa.**
- Pendente/duvidoso: a detecção de 0,98 não gerou linha "ATIVAÇÃO" no log (a investigar; possível falha no caminho aoDetectar). Vosk não foi avaliado.

## Nova tentativa com a voz do Josias (limiar 0,3)
- 6x "hey Jarvis" + 3x "Jarvis", de perto, voz normal: pontuação máx. **0,006** (VAD ativo em 305 de 1251 quadros: a voz foi captada).
- O modelo inglês "hey_jarvis" não reconhece a pronúncia em português do Josias. Picos anteriores (0,26 e 0,98) foram isolados.
- Log do app (logcat) voltou vazio nesse teste; conclusão vem só do contador /scores.
- Opções: (1) Vosk com gramática "jarvis" (recomendado como reserva); (2) modelo próprio treinado com a voz dele; (3) manter Whisper (ativacao.py) por ora.

## Implementado no app (não validado de ponta a ponta)
Rotas `/config`, `/scores`, `/escuta?ativa=0|1`; evento `ativacao`; vibração 40 ms; estado "pausado" (núcleo cinza); toque longo 600 ms; ignora a palavra enquanto 'falando'; pausa de 3 s entre detecções.

## Não feito
Python (`bolha.pausar_escuta/retomar_escuta`, tratamento do evento em main.py, ativacao.jsonl), etapa 4 (bloqueado), testes de bloqueio/auto-ativação/bateria/falsos positivos, apagar gravações (nenhuma foi feita).

## Próximos passos
1. Descobrir por que a detecção 0,98 não disparou o log; 2. calibrar com a voz do Josias (limiar ~0.3 e dizer "hey Jarvis" de perto); 3. reduzir CPU (VAD mais restritivo, 1 modelo por quadro); 4. concluir Python e etapa 4.


---
# Continuação (partes 1 a 4)

## Parte 1 — termux-speech-to-text vazio
- Hipótese de conflito de microfone: **refutada**. Com a escuta do app pausada e com o app parado (force-stop), `termux-speech-to-text` continuou vazio (rc=124, 3 testes), sem nenhum erro do SpeechRecognizer no logcat.
- Causa mais provável: o reconhecedor padrão do sistema é `GoogleTTSRecognitionService` (pacote com.google.android.tts), e o do app Google não aparece entre os serviços; o caminho via Termux:API não rendeu.
- **Solução que funcionou:** SpeechRecognizer dentro do app (pt-BR), com 3 motores testados com a voz do Josias, frase "Jarvis, que horas são": `ondevice` (local, ~4,6 s), `aiai` (~4,5 s), `padrao` (~5,5 s); todos devolveram "Que horas são" (a palavra "Jarvis" some do texto). Padrão fixado: `ondevice`.
- Fluxo final: o app detecta "Jarvis", libera o AudioRecord e abre o reconhecimento Google no mesmo processo (sem trocar de app/microfone), e o Python só espera o texto (evento `fala`). **Whisper não é mais usado nesse fluxo.**

## Parte 2 — palavra de ativação personalizada
- Modelo "hey_jarvis" removido (apk 39,7 → 38,5 MB). Detector por exemplos: melspectrograma + embedding do openWakeWord, DTW com distância de cosseno sobre embeddings padronizados (média/desvio da fala vista), 100% offline, só embeddings em arquivo interno (nunca áudio).
- Rotas: /cadastro/iniciar, /cadastro/fim, /cadastro/status, /cadastro/negativo, /cadastro/calibrar.
- 1ª versão (cosseno puro): negativo 0,0195 < positivos 0,024: não separava. Corrigido com padronização por dimensão.
- Cadastro atual: 11 amostras, 0 rejeitadas. Leave-one-out: distâncias 0,174 a 0,249, **11/11 acertos** com limiar **0,349**. Negativo (10 min, ambiente quieto, só 2 trechos de fala): menores distâncias 0,484 e 0,538. **O negativo foi fraco**: a taxa de falsos por hora ainda não está medida de verdade.
- Uso real: o Josias chamou "Jarvis" duas vezes seguidas no fluxo completo, ambas detectadas (pontuações 0,73 e 0,68). Teste dirigido de 20 chamadas: **não concluído** (as janelas de medição falharam).
- Vosk: não avaliado (o detector próprio funcionou).

## Parte 3 — CPU da escuta
- Em silêncio só roda o filtro de energia (chunks de 20 ms). Medido (1 núcleo=100%): **2,8%** em silêncio (antes 10,6%), PSS 73 MB. Pipeline: 343 ms em 60 s em silêncio.
- Pipeline só roda de 1 a 4 s por trecho de fala e descansa 2 s depois de 4 s contínuos.
- Não medidos: CPU com TV ligada, CPU do processo da bolha isolada, bateria em 1 h. (O filtro foi afrouxado depois para fator 3,5 / mínimo 150 a pedido dos testes de voz distante; a CPU nessa configuração não foi remedida.)

## Parte 4 — Python, bloqueado, privacidade
- Feitos: `bolha.pausar_escuta()/retomar_escuta()`, evento `ativacao`, `modo_ativacao()` no main.py (`--voz --bolha`; `--sem-ativacao` volta ao Enter), `logs/ativacao.jsonl` (horário, score, bloqueado, comando, resposta, tempo).
- Regras de segurança implementadas: bloqueado só passa hora, Wi-Fi e mídia (volume e lanterna ainda não existem no router); o resto responde por voz que está bloqueado; qualquer pedido de desbloqueio é recusado ("só pelo código no terminal"); na dúvida sobre o bloqueio, trata como bloqueado. A leitura do bloqueio acontece depois de ouvir o comando.
- Voz "para de ouvir" pausa a escuta (implementado); retomar por toque longo ou `bolha.retomar_escuta()`.
- **Testado com o Josias:** "Jarvis, que horas são" funcionou de ponta a ponta (resposta "Agora são 16:30", 17,2 s no total, incluindo fala). "Jarvis, desligue o wi-fi" foi reconhecido, mas **travou na classificação**: a regex não casa "desligue o wi-fi" e o 0.6B deu timeout.
- **Não testados:** bloqueado ("que horas são" responde / "abre a Netflix" recusa), toque longo, "para de ouvir", auto-ativação (o app ignora a palavra enquanto o estado é 'falando'), falsos em 1 h, bateria.

## Problemas encontrados
1. Servidor 0.6B (porta 8001) ficou preso numa requisição (slot `is_processing`) e fazia toda classificação dar timeout; reiniciado. Mesmo depois, o 0.6B leva ~18 s para 5 tokens com o aparelho carregado (processos do Claude Code usando ~400% de CPU). Isso é independente do detector.
2. A regex do router não cobre "desligue" e "wi-fi" (com hífen). O router não foi alterado.
3. O Termux:API não entrega vibração/toast ao usuário (o Josias não percebeu as vibrações enviadas pelo shell).
4. A bolha some com o celular bloqueado (esperado) e não estava visível em um teste.

## Próximos passos
- Refazer o negativo com TV/conversa de verdade e medir falsos por hora; teste dirigido de 20 chamadas; CPU com TV e bateria em 1 h.
- Incluir "desligue" / "wi-fi" no router (precisa de autorização, regras dizem para não mexer).
- Ajustar o aquecimento do 0.6B ou reduzir a carga de CPU; testar o fluxo bloqueado.
