# REVISÃO do Jarvis (Android, Java puro)

Estado: **parcial**. PRs abertos, nenhum mesclado. Base: main em c20ab09.

## 1. Mapa
- `app/src/com/josias/jarvis/`: JarvisService (serviço em primeiro plano, bolha, HTTP local, 1,7 mil linhas), BolhaView, MainActivity (tela do ícone), JarvisAcessibilidade (ler tela, tocar, digitar), JarvisNotificacoes, PalavraAtivacao (openWakeWord via ONNX), CofrePin/DesbloqueioActivity (PIN no Keystore), Atualizacao (instala APK), PareamentoSemFio, ReconexaoJob, InicioReceiver.
- `adb/`: cliente ADB em Java (Spake2, Ed25519, TLS, mDNS) + Shizuku só como reserva.
- `cerebro/`: Cerebro (orquestra) → Router → Provedor/LlmLocal/Conversa; Safira = Personalidade, Lembrancas (AES-GCM), Influencia, Memoria; Avisos, Tarefas, Clima, WhatsApp, Midia, AgenteTela, Atualizador, Desbloqueio/VozDono/CodigoVoz.
- `core/*.py`, `scripts/`, `relatorios/`: legado Termux/Python (não entra no APK).
- Manifesto: targetSdk 35 (build.sh), minSdk 26; serviços JarvisService (exported, protegido por DUMP; FGS specialUse|microphone), Acessibilidade e Notificações (protegidos por permissão de sistema), receivers/jobs internos não exportados, PendingIntents com FLAG_IMMUTABLE (os dois FLAG_MUTABLE são exigidos pelo RemoteInput/instalador e usam Intent explícito).

## 2. Estado inicial
`teste_caixa.sh` (Caixa, Tela, WhatsApp, Avisos, Provedor, Personalidade, Lembrancas, Influencia, Desbloqueio, Atualizador, Agente): **545 ok, 0 falhas**, 20 s. `teste_adb.sh` (adbd real + BoringSSL): **passou**. `build.sh` completo não rodou na nuvem (sem `android.jar`/aapt2/d8); a compilação é checada contra android-all 14.

## 3. Corrigido (PRs, do mais crítico)
| PR | Gravidade | Achado | Prova |
|---|---|---|---|
| #27 | alto | JarvisService.onDestroy: `ui.post(fecharCartao)` apagado por `removeCallbacksAndMessages` → cartão preso e crash ao confirmar | só no celular |
| #27 | alto | startForeground: `ForegroundServiceStartNotAllowedException` (Android 12+) sem captura | só no celular |
| #27 | alto | JarvisAcessibilidade.coletar/lerTela devolvia texto de campo de senha | só no celular |
| #27 | médio | PalavraAtivacao: AudioRecord vazado se startRecording lança; manifesto sem ACCESS_NETWORK_STATE (religar no Wi-Fi nunca rodava) | compila; celular |
| #28 | alto | Lembrancas.carregar: arquivo ilegível era sobrescrito na próxima gravação (perda do caderno) | TesteLembrancas |
| #28 | médio | `[afeto:N]` gigante → NumberFormatException matava a resposta | TestePersonalidade |
| #28 | médio | Provedor: URL inválida vazava a chave na mensagem | revisão de código |
| #29 | médio | DepuracaoSemFio.wifi(false) devolvia true sem desligar (NPE engolido) | revisão de código |
| #29 | médio | start_model.sh sem pasta de logs | revisão de código |

## 3b. Decisões do Jorge (16/12) e PRs
| PR | Ponto | O que foi feito |
|---|---|---|
| #33 | backup.sh (B) | chave `.jks`, `.senha` e `.token` vão num `jarvis-segredos.tar.enc` cifrado (AES-256) com senha escolhida na hora; nada em texto puro, nada impresso. Testado com raiz falsa. |
| #34 | Release (A) | cria a nova numa Release provisória, confere com `cmp`, só então apaga a antiga e renomeia. Não testado de verdade (só roda na main): olhar a primeira execução. |
| #36 | fuso (B) | sem mudança; documentado em `Personalidade.hoje()`: a Safira segue o fuso do celular. |
| #35 | API parcial (B) | texto que já chegou é mantido, com " (resposta incompleta)", sem trocar de modelo. Teste novo em TesteProvedor. |

Por isso, na seção 4 abaixo, os itens de backup.sh, Release não atômica, fuso e "erro após texto parcial" já estão resolvidos ou decididos.

## 4. Achados confirmados por leitura e NÃO corrigidos
Origem: coleta Haiku (somente leitura) + conferência; itens marcados (v) eu conferi no código, o resto vem só da coleta.
- **alto** `app/backup.sh:11,35-38`: copia keystore, senha e token do GitHub para /sdcard/Download e imprime a senha. É o propósito do script (sobreviver à reinstalação); decisão sua: guardar só em área privada ou cifrar.
- **alto?** `DepuracaoSemFio.java:106` / `Pareamento.java:26`: `SSLSockets.exportKeyingMaterial` pode ser API 34, guarda é SDK ≥ 30. Confirmar no android.jar; em Android 11–13 o pareamento falharia com NoClassDefFoundError.
- **médio** `apk.yml`: Release não atômica (delete + create → 404 por instantes); publica na main mesmo com chave de teste; downloads de ORT/modelos sem sha256; `contents: write` e segredos expostos a código de PR do próprio repo. Não mexi: o updater depende da tag fixa `apk-mais-recente`.
- **médio** `Atualizador.java:216`: Release sem digest passa sem sha256 (a assinatura ainda protege).
- **médio** `build.sh:36`: perfil do usuário empacotado no APK; `build.sh:32` versionCode cai para a hora atual sem git.
- **médio** `PalavraAtivacao.parar()` bloqueia a thread principal até 500 ms; DTW aloca por quadro; `JarvisNotificacoes.extrair` e `MainActivity.importarZip` na thread principal; chave da API em texto puro nas prefs; Log.i com fala reconhecida (inclui "código <senha>") em JarvisService:586; nós de acessibilidade sem recycle (só API < 33).
- **médio** `ChaveAdb.java:95`: TLS aceita qualquer certificado do adbd (teórico, exige app local).
- **médio** Safira/cérebro: `Provedor.java:225` erro após texto parcial vira sucesso; `Tarefas.java:188` "Não " no texto do Clima pausa a tarefa; `Influencia.java:118` resistência por substring ("in" casa em "linkin park"); fuso do celular em vez de America/Sao_Paulo (`Personalidade:336`, `Avisos:162`, `Tarefas:66`); limite de 3200 só vale para o arquivo, não para o prompt inteiro. Mexem no comportamento da Safira ou precisam da sua decisão, então ficaram fora (regra do projeto).
- baixos: ~45 itens (catches sem log, check-then-set sem AtomicBoolean, scripts sem `set -euo pipefail`, polling de 1 s, etc.), na coleta completa.

## 5. Desempenho (Fase 3)
**Não medido.** Não há aparelho nem SDK aqui. Pontos candidatos já vistos: DTW da palavra de ativação por quadro, `Memoria.ultimasTrocas` lê o histórico inteiro a cada turno, `Pattern.compile` por chamada (Cerebro/Router/Tarefas), polling de 1 s na MainActivity e no serviço. Medir no celular antes de mexer (passos abaixo).

## 6. Só dá para testar no celular
1. Desligar o Jarvis com cartão de confirmação aberto: o cartão some e nada trava (#27).
2. Android 12+: iniciar o serviço pelo shell com o app em segundo plano; não pode fechar o app.
3. Tela com campo de senha: pedir "o que tem na tela"; a senha não aparece.
4. Trocar de rede Wi-Fi: o religamento da depuração sem fio acontece (ACCESS_NETWORK_STATE).
5. Medidas: `adb shell am start -W com.josias.jarvis/.MainActivity` (abertura), `dumpsys meminfo com.josias.jarvis` (memória), `dumpsys batterystats` e `top -H` (CPU/bateria), tempo até a 1ª resposta do provedor nos logs, tamanho de `build/jarvis.apk`.

## 7. Ficou de fora
Fase 3 medida; testes novos para os cálculos da Safira além dos já existentes (afeto, cegueira, teto, influência já têm testes; não adicionei casos de virada de dia/fuso porque o fuso é uma decisão sua); correção dos médios/baixos acima; `build.sh` completo e APK não gerados na nuvem.
