# Progresso e pendências do Jarvis/Safira

Ordem de impacto: robustez, segurança, modelo do celular assumir quando a Luna cair, recursos novos.
Marcação: `[x]` PR aberto (aguarda aprovação do Jorge), `[ ]` aberto, `[~]` já coberto por PR anterior.
Origem dos achados: auditoria do código em 2026-12-22 (arquivo:linha na época).

## 1. Robustez

### Início do serviço e crashes
- [ ] R1 `JarvisService.onCreate`: chamar `startForeground` antes do trabalho pesado (risco de `ForegroundServiceDidNotStartInTimeException`) e proteger o fallback SPECIAL_USE (hoje pode lançar de dentro do catch); só gravar `ligado=true` se o foreground subiu.
- [ ] R2 Thread "carregar-modelos" e `tentarEscuta` sem checar se o serviço ainda existe (microfone aberto em serviço morto); `palavra` sem `volatile`; `onDestroy` sem `sr.destroy()` nem soltar foco de áudio.
- [x] R3 `JarvisNotificacoes`: `RejectedExecutionException` após `shutdown`, sem `requestRebind` quando o listener cai (HyperOS), `commit()` na thread principal.
- [ ] R4 `ChatActivity`: o laço `olhar` volta depois do `onPause` (bateria); limpar o Handler no `onDestroy`.
- [x] R1 `JarvisService.onCreate`: chamar `startForeground` antes do trabalho pesado (risco de `ForegroundServiceDidNotStartInTimeException`) e proteger o fallback SPECIAL_USE (hoje pode lançar de dentro do catch); só gravar `ligado=true` se o foreground subiu.
- [x] R2 Thread "carregar-modelos" e `tentarEscuta` sem checar se o serviço ainda existe (microfone aberto em serviço morto); `palavra` sem `volatile`; `onDestroy` sem `sr.destroy()` nem soltar foco de áudio.
- [ ] R3 `JarvisNotificacoes`: `RejectedExecutionException` após `shutdown`, sem `requestRebind` quando o listener cai (HyperOS), `commit()` na thread principal.
- [ ] R4 `ChatActivity`: o laço `olhar` volta depois do `onPause` (bateria); limpar o Handler no `onDestroy`.
- [x] R5 `JarvisAcessibilidade`: `conferirTela` na thread principal sem limite de nós; limpar Handler em `onUnbind`/`onDestroy`.
- [x] R4 `ChatActivity`: o laço `olhar` volta depois do `onPause` (bateria); limpar o Handler no `onDestroy`.
- [ ] R5 `JarvisAcessibilidade`: `conferirTela` na thread principal sem limite de nós; limpar Handler em `onUnbind`/`onDestroy`.

### Escuta da palavra "Safira" e corte da escuta
- [x] E1 `PalavraAtivacao.laco`: erro de leitura deixa AudioRecord aberto e `escutando()` falso; sem try/catch (thread morre calada); soltar `rec`/`eco` em `finally`.
- [x] E2 Sem vigia da escuta: se o microfone cai ou `iniciar()` falha, a palavra fica morta até algum evento. Religar pelo ciclo de 1 s com espera crescente (2 s até 30 s).
- [x] E3 `jarvis_modelos.bin` corrompido/truncado dá OutOfMemoryError e desliga a escuta em toda partida: validar tamanhos e gravar em arquivo temporário + rename.
- [x] E4 `startRecording()` sem conferir `RECORDING` (microfone ocupado vira "escuta ligada").
- [ ] E5 `parar()`/`iniciar()` `synchronized` bloqueiam a thread principal enquanto `calibrar()` roda (risco de ANR); `fio.join` zera a thread mesmo sem ela terminar (duas threads leem o mesmo estado).
- [x] E6 Buffer do AudioRecord de ~320 ms estoura durante o gate (ONNX+DTW) e perde o áudio logo depois do nome; aumentar.
- [x] E7 "Safira, que horas são" de uma vez: o começo do som comprido é conferido (PR 94) e, achando o nome, ela grava até você calar e transcreve nome + pedido juntos (Jorge autorizou em 2026-12-23). Com o celular bloqueado segue o caminho do desbloqueio.
- [x] E8 Intervalo surdo de calibração a cada religada da escuta (0,2 s a 1,2 s); com piso salvo, não calibrar.
- [ ] E9 Corte da escuta cedo: silêncio de 0,9 s fecha o pedido sem reabrir; piso do `FimDaFala` sobe durante fala contínua; `SOM_SEM_PALAVRA_MS` 3 s corta pedido legítimo em rede lenta.
- [x] E10 `Gravador`: `catch` não cobre RuntimeException; piso inicial mede a própria fala; sem conferir estado de gravação.
- [ ] E11 `FimDaFala`/`Transcricao`: palavras de ligação ("um", "uma", "se") atrasam o fim; `juntar` descarta repetição legítima; "sua filha" no fim vira ", Safira".
- [ ] E12 Custo do `melhorDistancia` (recalcula `featSeq` a cada quadro): GC e bateria.
- [x] E13 `negSeqs`/`negMins` sem lock (ConcurrentModificationException na calibração); `SessionOptions` e sessões ONNX sem `try/finally`.

### Bateria
- [ ] B1 `acessibilidade.xml` assina `typeWindowContentChanged` de todos os apps; restringir (só com as ordens do Claude ligadas) e subir o timeout.
- [x] B2 Ciclo de 1 s roda com a tela apagada; pausar no `SCREEN_OFF`.
- [x] B3 `mostrarJanela` repete `addView` com exceção a cada 1 s sem permissão de sobreposição.
- [x] B1 `acessibilidade.xml` assina `typeWindowContentChanged` de todos os apps; restringir (só com as ordens do Claude ligadas) e subir o timeout.
- [ ] B2 Ciclo de 1 s roda com a tela apagada; pausar no `SCREEN_OFF`.
- [ ] B3 `mostrarJanela` repete `addView` com exceção a cada 1 s sem permissão de sobreposição.

### Permissões
- [ ] P1 `ConfiguracaoActivity`: sem `onRequestPermissionsResult` (depois de conceder, o serviço não liga); microfone e sobreposição pedidos ao mesmo tempo.
- [x] P2 Aviso "toque para ligar" depois do boot engolido sem `POST_NOTIFICATIONS`; avisar na tela.
- [x] P1 `ConfiguracaoActivity`: sem `onRequestPermissionsResult` (depois de conceder, o serviço não liga); microfone e sobreposição pedidos ao mesmo tempo.
- [ ] P2 Aviso "toque para ligar" depois do boot engolido sem `POST_NOTIFICATIONS`; avisar na tela.
- [x] P3 Alarme depende só da notificação (canal silenciado, sem permissão, sem tela cheia = não toca); tocar som por `Ringtone` USAGE_ALARM de reserva.
- [ ] P4 `InicioReceiver` com `exported="true"` desnecessário.
- [ ] P3 Alarme depende só da notificação (canal silenciado, sem permissão, sem tela cheia = não toca); tocar som por `Ringtone` USAGE_ALARM de reserva.
- [x] P4 `InicioReceiver` com `exported="true"` desnecessário.
- [ ] P5 `ConfiguracaoActivity` exportada aceita extras `ligar` e `atualizar` de qualquer app.
- [x] P6 `VigiaJob`/`ReconexaoJob`: aviso falso quando a restauração ainda roda; sem retentativa.

## 2. Segurança
- [~] S1 Chave da API cifrada no Keystore: PR 69 (`claude/chave-api-cifrada`), cobre a chave ativa e os perfis.
- [x] S2 `Provedor`: `setInstanceFollowRedirects(false)` (chave em cabeçalho/URL num redirecionamento); remover a chave das mensagens de erro (SSLException/UnknownHost chegam ao chat).
- [ ] S3 `Armazem.importarZip` sem limite de tamanho (zip bomb derruba o app).
- [ ] S2 `Provedor`: `setInstanceFollowRedirects(false)` (chave em cabeçalho/URL num redirecionamento); remover a chave das mensagens de erro (SSLException/UnknownHost chegam ao chat).
- [x] S3 `Armazem.importarZip` sem limite de tamanho (zip bomb derruba o app).
- [ ] S4 Rota `/api` devolve a chave em claro (depende do S1; remover o campo se o Python legado não usar).
- [x] S5 `Tarefas.java:216` grava o texto do passo no log; `Cerebro` e `registrarErro` gravam exceções completas.
- [x] S6 `DepuracaoSemFio.java:282` monta shell por concatenação; validar com regex.
- [ ] S7 `JarvisService` aceita trocar o token a qualquer `start` com extra.

## 3. Modelo do celular assume quando a Luna cai
- [~] M1 PR 70 (`claude/luna-caiu-modelo-celular`): pausa de 2 a 10 min, conexão em 10 s.
- [ ] M2 Depois dos PRs 69 e 70: conferir o fluxo ponta a ponta (resumos, agente de tela, chat por texto) e mostrar na tela "API fora, usando o modelo do celular".

## 4. Recursos novos
- [x] N1 Etapa 6 do plano de independência: `core/`, `scripts/`, `rish`, `rish2`, `install.sh`, `backup.sh` e os testes em Python que dependiam deles apagados (Jorge autorizou em 2026-12-23).

## 5. Cobertura de testes (faltam)
Alta: `Atualizacao.conferir`, `DepuracaoSemFio` (montagem dos comandos), rota HTTP/`tokenOk`/`intentUrl` do `JarvisService`, `ApiMidia`, `Clima` (JSON), `Armazem.importarZip` malicioso.
Média: `JarvisNotificacoes`, `ControleAcessibilidade`, `Aprendizado`, `Mapas`, `Despertador`, receivers.

## 6. Segunda revisão (cérebro, adb, telas) e o que ainda está aberto

Feito (PR aberto): perda de dados em falha de leitura (PR 90), modelo local preso em "Baixando", aviso de versão nova mudo, instalação dupla e id de notificação repetido (PR 91), restauração da depuração na thread principal e segundo alarme na tela (PR 92).

Aberto, por impacto:
- [x] Q1 `Cerebro.conversar`: a thread abandonada (45 s ou fala cortada) ainda grava `telaPedida` e pode disparar a ação do pedido anterior no novo; falta cancelar o stream (`LlmLocal` sem cancelamento) e dar um token por conversa.
- [ ] Q2 `AgenteTela` TOCAR_XY: o `alvo` que o modelo escreve decide se pede confirmação; num app de dinheiro (Pix) uma imagem maliciosa pode levar a um toque sem cartão. Exigir confirmação por toque sempre que o app for de dinheiro/segurança.
- [ ] Q3 `Desbloqueio`: com a abertura direta por voz (0,7) a falha de voz não conta erro e não há limite por hora; `aprenderVoz` mistura 15% da fala atual no perfil depois de cada acerto (quem sabe o código pode puxar o perfil). Jorge decidiu em 2026-12-23: manter a abertura direta pela voz a 0,7.
- [ ] Q4 `ModeloLocal`: o pid do llama-server só é salvo no SDK 33+ (servidor órfão ocupa a porta 8081); servidor vivo mas travado nunca é reiniciado; HTTP 416 no download não retoma.
- [ ] Q5 `Armazem.gravar` sem `fsync` e com tmp fixo; retorno ignorado em `Tarefas.salvar`, `Lembretes.salvar`, `Avisos.salvarConfig`, `Historico.guardarResumo`.
- [ ] Q6 `Memoria.trocas` lê o `historico.jsonl` inteiro a cada pergunta e o arquivo nunca é aparado (lentidão e OOM em meses de uso).
- [ ] Q7 `DepuracaoSemFio.conectar` segura a trava durante rede (até 20 s); o retry de `shell` repete comando com efeito colateral (Enter duas vezes); `ConexaoAdb` sem prazo total nem teto de memória; qualquer SSLException vira "revogado".
- [ ] Q8 `Tarefas.checarAgora`: a rotina roda sem tempo limite com a trava `ocupado` presa (voz e texto esperam).
- [ ] Q9 `MidiaWhatsApp.entender` segura a trava global durante a chamada de rede; `Midia.ler` usa a primeira sessão de mídia, não a que toca.
- [ ] Q10 `Caixa.registrar` marca a notificação como vista antes de gravar (se a gravação falha, some do resumo).
- [ ] Q11 `VozDono` não fecha a sessão ONNX anterior ao recarregar; `BolhaView` não recicla os bitmaps de brilho; `ShizukuReserva` sem `destroy` do processo remoto.
- [ ] Q12 Código da vez do desbloqueio em texto puro nas preferências (guardar hash) e notificação heads-up com o código visível.
- [ ] Q13 `Pattern.compile` dentro dos métodos de `Router`/`Cerebro` (CPU por fala): passar para constantes.
- [ ] Q14 `Atualizacao.conferir` sem teste (precisa de PackageManager); `PareamentoSemFio` aceita porta acima de 65535.
- [ ] Q15 `ConexaoAdb`: TLS confia em qualquer certificado em 127.0.0.1 (fixar o certificado do adbd no pareamento).

Escuta da palavra ainda aberta: E5 (lock do `calibrar`), E7 (nome e pedido na mesma frase), E9 (silêncio de 0,9 s fecha o pedido), E11 (palavras de ligação), E12 (custo do `melhorDistancia`). Segurança: S4 feito (rotas `/api` e `/python` removidas com a Etapa 6) e S7 (token trocável por qualquer `start`; o Python reenvia a cada partida).

## Precisa do Jorge (só testável no Redmi Note 14 4G ou depende de decisão)
- R1: ligar o Jarvis logo depois de reiniciar, com o celular sob carga; ver no logcat se aparece `ForegroundServiceDidNotStartInTimeException`.
- P2/P3: negar notificações, reiniciar e ver se o aviso "toque para ligar" aparece; silenciar o canal "alarmes" e ver se o alarme ainda toca.
- B1: medir bateria de um dia de uso com a mudança da acessibilidade.
- E-tudo: dizer "Safira" sozinha e "Safira, que horas são", com tela apagada, com TV ligada; ver se ouve e se não corta o pedido no meio.
- P5: decidido em 2026-12-23: o shell segue abrindo a Configuração por `am start` com `ligar`/`atualizar`.
- Aprovar e testar os PRs 69 (voltar a APK antigo deixa a chave ilegível) e 70.
- Etapa 6 do plano: feita em 2026-12-23 (S4 junto; S7 ainda aberto).
- Q3: decidido em 2026-12-23: mantém a abertura direta só pela voz a 0,7.
- E7: "Safira, que horas são" na mesma frase hoje é rejeitado como "longo demais"; dizer só "Safira" e esperar vibrar funciona. Quer que o nome valha dentro de frase? (aumenta falso disparo com TV)
- E9: se a escuta ainda corta o pedido numa pausa de 1 s, subir o silêncio de fim (hoje 0,9 s).
- Alarme (PR 92): disparar um alarme com outro na tela.

## 7. Conversa fluida (velocidade)
- [x] V1 Regex da fala compiladas uma vez (`Router.pedeAcao/pedido/negado`, `Cerebro`): rodavam a cada frase.
- [x] V2 Aquecer a conexão TLS com a API quando o nome é detectado (`Provedor.aquecer`, só GET na raiz, sem chave, 1x a cada 20 s): a 1ª frase não espera o aperto de mão.
- [ ] V3 (Jorge) Medir no celular: o diagnóstico "resposta: N frases, chegou em X s" mostra o tempo até a 1ª frase; comparar antes/depois do V2.
- Já eram rápidos: streaming por frase, 1ª frase cortada na pausa, histórico lido pelo fim, TTS em fila.
- Decisão do Jorge: silêncio de fim da fala 1,3 s (2,3 s se incompleta) é o maior tempo fixo; baixar deixa mais ágil mas corta quem pensa.

## 8. Rosto anime da Safira (2026-12-28)
- [x] Rosto 2D original em vetores (`Rosto.java`) no lugar do orbe, com o mesmo tamanho e os mesmos sinais de estado em volta (anéis ouvindo/falando, arco âmbar pensando, verde executando, dormindo pausado). Pisca, respira, olha em volta, inclina a cabeça; a boca segue as letras da palavra que o TTS fala (`onRangeStart`), com sílabas inventadas se o motor não avisar; expressão pelo afeto e pela marca da última resposta (corações nos olhos apaixonada, sobrancelha franzida brava).
- [x] Cartão "Rosto da Safira" (desligado por padrão): chave, prévia animada com os estados, "Perguntar para ela", ajuste à mão (cabelo, pontas, penteado, franja, olhos, pele, roupa, acessórios). Só com a Safira; o Jarvis original fica com o orbe.
- [x] Ela mesma escolhe: "Safira, como você se imagina?" / "muda seu cabelo para ruivo" (`RostoSafira.atenderPedido`) pergunta a ela com a personalidade e a resposta vira o rosto (`Aparencia.daResposta`). Com o rosto ligado, o sistema da conversa diz como ela se desenhou.
- [x] Ilustração de anime de verdade (`RostoArte.java`, quadros em `app/rosto/`): arte original da Safira gerada no Canva (cabelo azul-noite, olhos azuis, presilha de estrela, fone, jaqueta), com quadros da mesma base (olhos fechados, olhos felizes, boca "o", boca "a") recortados com borda suave. Em camadas como VTuber 2D: pisca, boca pela fala, sorriso de olhos fechados quando fica feliz, rubor com afeto alto, e malha deformável (`drawBitmapMesh`) para inclinar a cabeça, virar o rosto para onde olha, balançar o cabelo e respirar. O desenho por código fica só de reserva se a arte faltar; a aparência é fixa por enquanto (o editor e "Perguntar para ela" saem do cartão).
- [x] Mais fluido (pedido do Jorge, 28/12): 60 fps no ritmo da tela, olhos e boca em dissolvência curta (sem degrau), piscada com entrada e saída suaves, cabeça e olhar com mola amortecida (sem salto ao trocar de estado), cabelo com atraso e balanço. A boca abre pelo volume da voz (`VolumeDaFala`: Visualizer só na sessão de áudio do TTS) e as letras dão o formato; sem o Visualizer, volta a boca pelas letras.
- [x] Mais viva (28/12): gestos do jeito dela, sem roteiro (`Gestos.java`). Ela escolhe na resposta com [gesto:nome] (rir, sorrir, piscadinha, tímida, surpresa, inclinar, assentir, negar, pensar, suspirar, revirar, cabelo), e no resto do tempo faz impulsos sorteados pelo humor e pelo estado, com intervalos sorteados e a cabeça derivando por ruído suave (sem ciclo fixo). Acenar mexe a cabeça para baixo, a piscadinha fecha um olho só, e jogar o cabelo sacode a mola do cabelo.
- [x] Cabelo rosa (variante `app/rosto_rosa/`, recolorida da mesma ilustração porque os créditos de imagem do Canva acabaram): botões Azul e Rosa no cartão, "muda seu cabelo para rosa" por voz, e ela mesma pode trocar com [cabelo:rosa].
- [ ] (Jorge) Ligar o cartão e ver se gosta; medir bateria com o rosto ligado. Falta expressão brava e triste (os créditos de imagem do Canva acabaram).
