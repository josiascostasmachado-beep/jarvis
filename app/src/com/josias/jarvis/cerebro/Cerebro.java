package com.josias.jarvis.cerebro;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** O "cérebro" do Jarvis dentro do app: recebe o texto do comando, decide, executa e responde.
 *  Porta de core/main.py (processar, atender_por_voz, conversa seguida) sem Python nem Termux. */
public final class Cerebro {
    static final String TAG = "Cerebro";

    public static final String AVISO_PENSANDO = "Deixa eu pensar...";
    public static final String AVISO_DEMOROU = "Demorei demais, tenta de novo daqui a pouco.";
    static final int LIMITE_AVISO_S = 3;
    static final int LIMITE_TOTAL_S = 45;
    static final String RECUSA_DESBLOQUEIO = "O desbloqueio por voz não está configurado. Desbloqueia o celular você mesmo e me pede de novo.";
    static final String JA_ABERTO = "O celular já está aberto.";
    static final String ABRI = "Pronto, abri.";
    static final String BLOQUEADO = "O celular está bloqueado. Desbloqueia e me pede de novo.";
    /** A conversa marcou [tela:...] mas ele não pediu nada: ela não mexe no celular. */
    static final String SEM_PEDIDO = "Quer que eu faça isso agora no celular? É só dizer \"pode\".";

    private static final Pattern RESULTADO_OK = Pattern.compile("confirmad|^Pronto|^Agora são");
    private static final Pattern DESLIGAR_PALAVRA = Pattern.compile("\\bdeslig(?:a|ue|ar)\\b");
    private static final Pattern PROXIMA_PALAVRA = Pattern.compile("\\bproxim");
    private static final Pattern ANTERIOR_PALAVRA = Pattern.compile("\\banterior\\b|\\bvolta\\b");
    private static final Pattern NOME_APP = Pattern.compile("\\babr(?:e|i|a|ir)\\b\\s+(?:(?:o|a)\\s+)?(.+)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CORTESIA = Pattern.compile("(?:[\\s,.!?]+(?:por favor|por gentileza|pra mim|para mim|pfv|aí))+$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** Nomes de chamada no texto normalizado (sem acento, minúsculo): "Safira" e o "Jarvis" antigo, com as grafias
     *  que o reconhecedor costuma escrever ("Zafira", "Saphira"). */
    public static final String NOMES = "(?:jarvis|jarves|safira|safiras|zafira|safyra|saphira|sapphira|sefira)";
    /** Nome de chamada no começo da fala ("Safira, abre...", "Ei Sáfira", "Zafira", e o "Jarvis"/"Jarves" antigo). */
    public static final Pattern CHAMADA = Pattern.compile(
            "^\\W*(?:\\w+\\s+)?(?:\\w*arv[ie]s|[sz][aáàâã]f[iíy]r+[aá]s?|sapp?hira|sefira)(?![\\wáàâãéêíóôõúç])[\\s,.!?:;-]*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PARAR_DE_OUVIR = Pattern.compile("\\bpara de (me )?ouvir\\b|\\bpausa a escuta\\b|\\bdesliga a escuta\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DESBLOQUEAR = Pattern.compile("desbloque|destranc|libera (o )?(celular|aparelho|tela)|abre o celular", Pattern.CASE_INSENSITIVE);
    public static final Pattern ENCERRAR_CONVERSA = Pattern.compile(
            "^\\s*(obrigad[oa]|valeu|(é |e )?s[oó] isso|tchau|at[eé] (mais|logo)|pode (parar|ir)|chega|era isso)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final java.util.Set<String> PERMITIDAS_BLOQUEADO = new java.util.HashSet<>(java.util.Arrays.asList(
            "acao:hora_atual", "acao:toggle_wifi", "acao:controle_midia", "acao:clima", "acao:avisos", "acao:ajuste"));

    public static final int SEGUIR_MAX = 40;  // a conversa segue enquanto ele responder (eram 5 falas e ela parava de ouvir no meio)
    public static final int SEGUIR_ESPERA_S = 15;

    public final ReentrantLock ocupado = new ReentrantLock();  // um atendimento por vez
    /** Roda os atendimentos (nunca na thread principal). */
    public final ExecutorService fila = Executors.newSingleThreadExecutor(r -> new Thread(r, "jarvis-cerebro"));
    private ScheduledExecutorService agendador;

    private final Ambiente amb;
    private final Ponte ponte;
    private final AgenteTela agente;
    private final Controle controle;
    private volatile boolean porVoz;
    private volatile boolean falouConversa;

    public Cerebro(Ambiente amb, Controle controle) { this(amb, controle, null, Conversa::completarAgente); }

    /** {@code olhos}: captura de tela para telas sem texto; {@code modelo}: quem escolhe a ação do agente de tela. */
    public Cerebro(Ambiente amb, Controle controle, AgenteTela.Olhos olhos, AgenteTela.Modelo modelo) {
        this.amb = amb;
        this.controle = controle;
        this.ponte = new Ponte(controle, amb);
        this.agente = new AgenteTela(controle, amb, ponte, modelo, olhos);
        this.padroes = new Padroes.Executor(controle, ponte);
    }

    private final Padroes.Executor padroes;
    private volatile Ajustes.Sistema sistemaAjustes;

    /** Os testes trocam o celular de verdade por um falso nos ajustes rápidos. */
    public void usarSistemaAjustes(Ajustes.Sistema s) { sistemaAjustes = s; }

    /** Quem roda os padrões (os testes ajustam o ritmo das esperas). */
    public Padroes.Executor padroes() { return padroes; }

    /** Pedido de sempre com padrão ({@link Padroes}, pedido do Jorge 25/12): roda a sequência fixa, sem IA. Se um passo não
     *  der, anota onde parou e por quê (a autoanálise lê) e o agente de tela continua dali. null se o pedido não tem padrão. */
    private String rodarPadrao(String pedido) {
        Padroes.Padrao p = Padroes.achar(pedido);
        if (p == null) return null;
        Boolean b = amb.bloqueado();
        if (!porEscrito() && (b == null || b) && !Boolean.TRUE.equals(porVoz ? amb.desbloquearPorVoz() : null))
            return "Desbloqueia o celular que eu faço.";
        amb.passo("do jeito de sempre: " + p.nome);
        Padroes.Resultado r;
        AgenteTela.pararPedido = false;
        AgenteTela.rodando = true;  // "Safira, para" também para o padrão
        try { r = padroes.rodar(p, pedido); }
        finally { AgenteTela.rodando = false; amb.agenteTerminou(); }
        if (r.ok) return r.resposta;
        if (AgenteTela.pararPedido) { AgenteTela.pararPedido = false; return "Parei."; }
        String desc = r.parouEm >= 1 && r.parouEm <= p.passos.size() ? p.passos.get(r.parouEm - 1).descrever() : "conferir no fim";
        Padroes.registrarFalha(p.id, pedido, r.parouEm, desc, r.motivo, padroes.telaAgora(), System.currentTimeMillis());
        String feito = agente.executar(Padroes.continuar(p, r, pedido));
        // o agente chegou: o endereço da tela (a playlist pelo link dela) vira o atalho da próxima vez, sem passar pela página
        if (feito != null && !Autoanalise.falhou(feito) && padroes.aprenderAtalho(p)) feito = feito.replaceAll("\\s+$", "") + " (Guardei o link direto; da próxima vez abro direto.)";
        return "O jeito de sempre parou no passo " + r.parouEm + " (" + desc + "): " + r.motivo + ". "
                + (feito == null || feito.isEmpty() ? "Não consegui terminar." : feito);
    }

    /** O agente de tela (os testes ajustam o ritmo das esperas). */
    public AgenteTela agente() { return agente; }

    /** "Jarvis, para": a fala é só um pedido para parar (e não outro comando)? */
    private static final Pattern PARAR_AGENTE = Pattern.compile(
            "^(?:" + NOMES + "\\s+)?(?:(?:nao|ei|opa|ja|chega)\\s+)?(?:" + NOMES + "\\s+)?(?:para|pare|parar|chega|cancela|cancele|cancelar|stop|interrompe|interrompa|aborta|pode parar|deixa|deixa pra la|esquece)"
            + "(?:\\s+(?:tudo|isso|agora|ai|ja|por favor|com isso|de mexer|de fazer isso|" + NOMES + "))*$");

    public static boolean ehParar(String fala) { return PARAR_AGENTE.matcher(Texto.normalizar(fala == null ? "" : fala)).find(); }

    /** Interrompe o agente de tela na hora; pode ser chamado de qualquer thread. */
    public void pararAgente() { AgenteTela.parar(); }

    // ------------------------------------------------------------------ agendador de recorrências
    public synchronized void iniciarAgendador() {
        if (agendador != null) return;
        agendador = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "jarvis-agendador"));
        agendador.scheduleWithFixedDelay(() -> {
            try { Tarefas.checarAgora(t -> processarComo("rotina", t), ocupado); }
            catch (Throwable t) { Log.w(TAG, "agendador: " + t); }
        }, 20, Tarefas.CHECAR_A_CADA_S, TimeUnit.SECONDS);
    }

    public synchronized void parar() {
        if (agendador != null) { agendador.shutdownNow(); agendador = null; }
    }

    // ------------------------------------------------------------------ comandos
    static String limparNome(String nome) {
        nome = nome.replaceAll("^[ ,.!?]+|[ ,.!?]+$", "");
        return CORTESIA.matcher(nome).replaceAll("").replaceAll("^[ ,.!?]+|[ ,.!?]+$", "");
    }

    /** Último recurso de "abre X": o agente de tela procura o ícone na tela inicial ou na busca da gaveta de apps. */
    private String procurarAppNaTela(String nome) {
        String pedido = "Abrir o app \"" + nome + "\" que está instalado neste celular. Vá para a tela inicial, procure o ícone dele "
                + "(role entre as telas, abra a gaveta de apps ou use a busca de apps do lançador) e toque nele. "
                + "Só abra o app, não toque em mais nada dentro dele. Se não existir nenhum app com esse nome ou parecido, "
                + "conclua com sucesso false dizendo que não achou.";
        String r = agente.executar(pedido);
        return r == null || r.isEmpty() ? Ponte.NAO_ACHEI + nome + "." : "Procurei na tela: " + r;
    }

    private String ok(String mensagem) {
        if (mensagem != null && !mensagem.matches("(?s)^(Erro|Não|O celular|App não).*")
                && RESULTADO_OK.matcher(mensagem).find()) amb.executado(mensagem);
        return mensagem;
    }

    private String lembreteFeito(String r) {
        if (Lembretes.feito(r)) amb.executado(r);
        return r;
    }

    /** Classifica, executa e devolve a resposta para ser falada. */
    public String processar(String texto) { return processarComo(null, texto); }

    /** Quem pediu o que está rodando: "acao" (Josias), "rotina" (recorrência das tarefas) ou "autoanalise" (a revisão da
     *  madrugada, {@link Autoanalise}). Só muda com {@link #ocupado}. */
    private String origem = "acao";

    /** Como {@link #processar}, marcando no histórico de onde veio o pedido ({@code null}: mantém o atual). */
    String processarComo(String deOnde, String texto) {
        ocupado.lock();
        String antes = origem;
        try {
            if (deOnde != null) origem = deOnde;
            return processarSemTrava(texto);
        } finally { origem = antes; ocupado.unlock(); }
    }

    /** Guarda no histórico o comando executado no celular (o agente de tela, abrir app, lembrete...), para a Safira
     *  lembrar na conversa o que ela fez e o que achou. */
    private String lembrar(String texto, String rota, String resposta) {
        if (resposta == null || resposta.trim().isEmpty() || Autoanalise.ORIGEM.equals(origem)) return resposta;  // o ensaio não entra no histórico
        Memoria.salvarTroca(texto, resposta, origem + ":" + rota.replaceFirst("^acao:", ""), System.currentTimeMillis(), canal);
        Historico.compactarDepois();
        return resposta;
    }

    /** Com um pedido no cartão: "cancela" por voz cancela; "sim" ou "confirma" por voz não confirma. */
    static final Pattern CANCELAR_PEDIDO = Pattern.compile("^(?:" + NOMES + " )?(?:cancela|cancelar|cancele|deixa|deixa pra la|esquece|nao|nao toca|para)\\b");
    static final Pattern SIM_POR_VOZ = Pattern.compile("^(?:" + NOMES + " )?(?:sim|confirma|confirmo|confirmar|pode|pode tocar|pode mandar|manda|vai|ok|isso)\\b");
    static final String SO_NO_CARTAO = "Por voz eu não confirmo: toca em Confirmar no cartão do Jarvis.";
    static final String SO_NO_CARTAO_TEXTO = "Por aqui eu não confirmo: toca em Confirmar no cartão do Jarvis.";
    /** "código abacaxi azul": confirma um envio de mensagem. Só "código" no começo, para não pegar "senha do wifi". */
    static final Pattern FALA_CODIGO = Pattern.compile("^(?:" + NOMES + " )?(?:o )?codigo(?: e| eh)?\\b\\s*(.*)$");

    /** O texto é a fala de um código? Nesse caso nada dele vai para a memória nem para a API. */
    public static boolean ehCodigo(String texto) { return FALA_CODIGO.matcher(Texto.normalizar(texto)).find(); }

    private String confirmarPorCodigo(String texto) {
        Matcher m = FALA_CODIGO.matcher(Texto.normalizar(texto));
        String falado = m.find() ? m.group(1) : "";
        Confirmacao.Pedido p = Confirmacao.pendente(System.currentTimeMillis());
        if (p == null) return "Não tem nada esperando confirmação.";
        if (!p.porCodigo) return "Esse só com o toque em Confirmar no cartão: pagar, comprar ou apagar não vai por código de voz.";
        switch (CodigoVoz.conferir(falado)) {
            case CERTO: return ok(Confirmacao.confirmar(p.id, System.currentTimeMillis()));
            case SEM_CODIGO: return "Você ainda não cadastrou um código de voz. Cadastre na tela do app, ou toca em Confirmar no cartão.";
            case TRAVADO: return "O código de voz travou depois de " + CodigoVoz.MAX_ERROS + " erros. Toca em Confirmar no cartão, e troque o código na tela do app.";
            default: {
                int n = CodigoVoz.restantes();
                return "Código errado. " + (n == 1 ? "Resta 1 tentativa." : "Restam " + n + " tentativas.");
            }
        }
    }

    /** Só o botão "Confirmar" do cartão chama isto, com o número do pedido que o cartão mostrou. */
    public String confirmarPeloCartao(long id) {
        ocupado.lock();
        try { return lembrar("(toquei em Confirmar no cartão)", "confirmacao", ok(Confirmacao.confirmar(id, System.currentTimeMillis()))); }
        finally { ocupado.unlock(); }
    }

    /** Autoanálise da madrugada ({@link Autoanalise}): roda de novo um pedido que falhou, sem nada sensível
     *  ({@link Confirmacao.Modo#ENSAIO}), sem falar e sem entrar no histórico nem na conversa. Ação direta (abrir app...) vai
     *  pelas ações; o resto, pelo agente de tela. Chamar na thread de {@link #fila}. */
    public String ensaiar(String pedido) {
        ocupado.lock();
        String antesOrigem = origem, antesCanal = canal;
        boolean antesEnsaio = Confirmacao.marcarEnsaio(true), antesDono = Confirmacao.marcarDono(false);
        try {
            origem = Autoanalise.ORIGEM;
            canal = CANAL_TEXTO;  // como escrito: sem falar e sem pedir o desbloqueio por voz (o celular já foi aberto)
            Router.Rota rota = Router.classificar(pedido);
            if ("acao:abrir_app".equals(rota.nome)) return executarAcao(rota, pedido);
            String r = agente.executar(pedido + Autoanalise.AVISO_ENSAIO);
            try { controle.home(); } catch (RuntimeException e) { /* sem acessibilidade: fica onde está */ }
            return r == null || r.isEmpty() ? "Não consegui fazer no celular." : r;
        } catch (RuntimeException e) {
            return "Deu um erro: " + e.getMessage();
        } finally {
            Confirmacao.marcarEnsaio(antesEnsaio);
            Confirmacao.marcarDono(antesDono);
            origem = antesOrigem; canal = antesCanal;
            ocupado.unlock();
        }
    }

    /** O pedido é dele ou do Claude (voz, chat do app, rotina que ele criou, ordem por notificação)? A autoanálise não.
     *  Pagar, mandar, irreversível e login vão sempre até o último clique, que fica no cartão (pedido do Jorge 26/12). */
    boolean pedidoDoDono() { return !Autoanalise.ORIGEM.equals(origem); }

    /** Marca para as confirmações ({@link Confirmacao#modo}) de quem é o pedido, e desfaz a marca no fim. */
    private String processarSemTrava(String texto) {
        boolean antes = Confirmacao.marcarDono(pedidoDoDono());
        boolean antesClaude = Confirmacao.marcarClaude(CANAL_CLAUDE.equals(canal));
        try { return processarMarcado(texto); }
        finally { Confirmacao.marcarDono(antes); Confirmacao.marcarClaude(antesClaude); }
    }

    private String processarMarcado(String texto) {
        if (ehCodigo(texto)) return lembrar("(falei o código de voz)", "confirmacao", confirmarPorCodigo(texto));  // o código nunca vai para o histórico
        if (Confirmacao.pendente(System.currentTimeMillis()) != null) {
            String t = Texto.normalizar(texto);
            if (CANCELAR_PEDIDO.matcher(t).find()) { Confirmacao.cancelar(); return "Cancelado, não toquei em nada."; }
            if (SIM_POR_VOZ.matcher(t).find()) return porEscrito() ? SO_NO_CARTAO_TEXTO : SO_NO_CARTAO;
        }
        // "cria um caminho...", "muda o passo 2 da playlist de rock para...": mexe na memória antes de rodar qualquer caminho
        String daMemoria = MemoriaExecucao.comando(texto);
        if (daMemoria != null) return lembrar(texto, "caminho", daMemoria);
        // botões da aba de configurações rápidas (Bluetooth, lanterna, volume, brilho...): direto pela API ou pelo shell, antes
        // de qualquer caminho na tela (nos testes de 27/12 ela não conseguia abrir a aba nem mexer nas barras)
        Router.Rota ajuste = Ajustes.rota(texto);
        if (ajuste != null) return lembrar(texto, ajuste.nome, executarAcao(ajuste, texto));
        String doPadrao = rodarPadrao(texto);  // pedido de sempre: sequência fixa, sem IA
        if (doPadrao != null) return lembrar(texto, "padrao", doPadrao);
        String doCaminho = comandoDeCaminho(texto);
        if (doCaminho != null) return lembrar(texto, "caminho", doCaminho);
        // resposta a uma pergunta dos lembretes ("que horas?", "apago? sim/não", "qual eu apago?")
        String doLembrete = Lembretes.atenderPendente(texto, System.currentTimeMillis());
        if (doLembrete != null) return lembrar(texto, "lembrete", lembreteFeito(doLembrete));
        // "como você se imagina?", "muda seu cabelo pra ruivo": ela mesma escolhe o rosto anime que aparece no lugar do orbe
        // "faz uma pose sentada", "cria uma foto sua de pijama": imagem nova pelo gerador do celular (a Safira escreve a marca [pose:...])
        GeradorImagem.ouviu(texto);
        String doGerador = GeradorImagem.semGerador(texto);
        if (doGerador != null) return lembrar(texto, "pose", doGerador);
        String daRoupa = GeradorImagem.pedidoDeCriar(texto) ? null : Roupas.atenderPedido(texto);  // "põe o pijama", "troca de roupa": o corpo inteiro (cartão Rosto da Safira)
        if (daRoupa != null) return lembrar(texto, "roupa", daRoupa);
        String doRosto = RostoSafira.atenderPedido(texto);
        if (doRosto != null) return lembrar(texto, "rosto", doRosto);
        Router.Rota rota = Router.classificar(texto);
        if (rota.nome.startsWith("acao:")) return lembrar(texto, rota.nome, executarAcao(rota, texto));
        long agora = System.currentTimeMillis();
        // o sim dele logo depois da oferta dela: vale a ação oferecida, mesmo se a conversa não marcar de novo
        boolean aceitou = Oferta.confirmaAgora(texto);
        String oferecida = aceitou ? Oferta.acaoAceitaAgora(texto) : null;
        // pedido dele: ela faz na hora, sem pedir autorização (pedido do Jorge 23/12); conversa continua só conversa pelo prompt
        String resposta = conversar(texto, rota.complexa, aceitou ? Oferta.AVISO_ACEITOU : Oferta.AVISO_COM_ACAO);
        if (resposta == null) return AVISO_DEMOROU;
        String tela = telaPedida;
        telaPedida = null;
        if (tela == null && oferecida != null) {
            tela = oferecida;
            // ela perguntou de novo em vez de fazer: não fica a pergunta repetida no histórico
            if (Oferta.falaDeAcao(resposta) && resposta.contains("?")) resposta = "Tá, fazendo.";
        }
        Oferta.limpar();
        // a marca [tela:...] roda direto: ela não pede autorização para o que ele pediu (pedido do Jorge 23/12: "ela não pedir
        // mais autorização pra nada que eu pedir"). O que separa conversa de pedido é o roteador (só verbo dirigido a ela) e o
        // prompt; as confirmações do agente para pagar, enviar, apagar e senha continuam no cartão.
        if (tela != null) resposta = (resposta + " " + mexerNoCelular(tela)).trim();
        Memoria.salvarTroca(texto, resposta, "acao".equals(origem) ? Conversa.ultimo : origem + ":conversa", System.currentTimeMillis(), canal);
        Lembrancas.aprenderDepois(texto, resposta, Conversa.ultimo);  // ela guarda o que ele contou de novo
        Historico.compactarDepois();
        return resposta;
    }

    /** A marca [tela:...] da conversa vale (ela mexe no celular)? Só com pedido dele nesta mensagem, ou numa rotina que ele criou. */
    static boolean marcaValida(String origem, String texto) {
        return "rotina".equals(origem) || Router.pedeAcao(texto) || Permissao.autorizadoAgora(texto) || Oferta.confirmaAgora(texto);
    }

    /** A conversa terminou com [tela:pedido]: o agente de tela faz (nunca com o celular bloqueado). Na voz, fala o
     *  resultado na hora, porque a resposta da conversa já foi falada por trechos. */
    private String mexerNoCelular(String pedido) {
        Boolean b = amb.bloqueado();
        String r;
        if (!porEscrito() && (b == null || b) && !Boolean.TRUE.equals(porVoz ? amb.desbloquearPorVoz() : null))
            r = "Desbloqueia o celular que eu faço.";
        else {
            String feito = rodarPadrao(pedido);  // a conversa marcou um pedido de sempre: vai pelo padrão
            if (feito == null) feito = agente.executar(pedido);
            r = feito == null || feito.isEmpty() ? "Não consegui fazer no celular." : feito;
        }
        if (porVoz) { amb.estado("falando"); amb.falar(r); }
        return r;
    }

    /** Executa um comando ("acao:..."). */
    private String executarAcao(Router.Rota rota, String texto) {
        Map<String, String> par = rota.parametros;
        switch (rota.nome) {
            case "acao:abrir_app": {
                Matcher m = NOME_APP.matcher(texto);
                String nome = par.containsKey("nome_app") ? par.get("nome_app") : (m.find() ? m.group(1) : "");
                if (nome == null || nome.isEmpty()) return "Não entendi qual app abrir.";
                nome = limparNome(nome);
                Object[] r = ponte.abrir(nome, true);
                String mensagem = (String) r[0];
                // não está na lista de apps (nome diferente do ícone, app escondido): procura na tela, pela gaveta de apps
                if (mensagem.startsWith(Ponte.NAO_ACHEI)) return procurarAppNaTela(nome);
                ok(mensagem);
                return mensagem;
            }
            case "acao:continuar_netflix": return continuarNetflix();
            case "acao:agente": return agente.executar(par.get("pedido"));
            case "acao:tarefa": return Tarefas.responder(texto, this::processar);
            case "acao:hora_atual": return ok(ponte.horaAtual());
            case "acao:tela": return comandoDeTela(par);
            case "acao:whatsapp":
                return "responder".equals(par.get("op")) ? WhatsApp.responder(par.get("alvo"), par.get("texto"), ponte, amb)
                        : WhatsApp.lerConversa(par.get("alvo"), ponte);
            case "acao:clima": return Clima.responder(texto, par);
            case "acao:atualizar": return Atualizador.responder(amb);
            case "acao:avisos": return ok(Avisos.responder(par, System.currentTimeMillis()));
            case "acao:lembrete": return lembreteFeito(Lembretes.responder(texto, System.currentTimeMillis()));
            case "acao:toggle_wifi": {
                boolean ligar = par.containsKey("estado") ? par.get("estado").equals("ligar") : !DESLIGAR_PALAVRA.matcher(Texto.normalizar(texto)).find();
                return ok(ponte.toggleWifi(ligar));
            }
            case "acao:ajuste": {
                Ajustes.Sistema s = sistemaAjustes != null ? sistemaAjustes : new AjustesAndroid(amb.contexto(), controle);
                return ok(Ajustes.executar(Ajustes.itens(par), s, ponte::toggleWifi));
            }
            case "acao:controle_midia": {
                String acao;
                if (par.containsKey("acao")) acao = par.get("acao").equals("proxima") ? "proximo" : par.get("acao");
                else {
                    String t = Texto.normalizar(texto);
                    acao = PROXIMA_PALAVRA.matcher(t).find() ? "proximo"
                            : ANTERIOR_PALAVRA.matcher(t).find() ? "anterior" : "play_pause";
                }
                return ok(ponte.controleMidia(acao));
            }
            default:
                return "[ação reconhecida: " + rota.nome.substring(5) + ", execução ainda não implementada]";
        }
    }

    private String comandoDeTela(Map<String, String> par) {
        String op = String.valueOf(par.get("op"));
        // um pedido do agente não deu certo há pouco e ele está ensinando o caminho: o passo entra na mesma tentativa
        long agora = System.currentTimeMillis();
        Caminhos.Tentativa t = "ler".equals(op) ? null : Caminhos.aberta(agora);
        int tela = t == null ? 0 : marcaDaTela();
        String r;
        Caminhos.Passo passo = null;
        switch (op) {
            case "tocar": {
                r = ponte.tocarPorVoz(par.get("alvo"));
                passo = new Caminhos.Passo(); passo.acao = Acao.TOCAR; passo.texto = String.valueOf(par.get("alvo")).trim();
                break;
            }
            case "rolar": r = ponte.rolarPorVoz(par.get("direcao")); passo = Caminhos.simples(Acao.ROLAR, par.get("direcao")); break;
            case "voltar": r = ponte.voltarPorVoz(); passo = Caminhos.simples(Acao.VOLTAR, null); break;
            case "inicio": r = ponte.inicioPorVoz(); passo = Caminhos.simples(Acao.INICIO, null); break;
            case "digitar": {
                String txt = par.get("texto");
                if (par.containsKey("anterior")) {  // "digita isso": o texto que ela escreveu antes na conversa
                    txt = Oferta.textoParaDigitar(Oferta.respostasRecentes());
                    if (txt == null) return "Não achei o texto que era pra digitar. Me diz o que digitar.";
                }
                r = ponte.digitarPorVoz(txt); passo = Caminhos.digitacao(t, txt, null, false); break;
            }
            case "ler": return ponte.lerTelaPorVoz(12);
            default: return "Não entendi o comando de tela.";
        }
        if (t != null && r != null && r.startsWith("Pronto")) {
            // o nome do item como está na tela ("Pronto, toquei em Favoritos."), não como foi falado
            if (r.startsWith("Pronto, toquei em ")) passo.texto = r.substring("Pronto, toquei em ".length()).replaceAll("\\.$", "").trim();
            Caminhos.anotarCorrecao(tela, passo, agora);
        }
        return ok(r);
    }

    /** Hash do resumo da tela agora (o mesmo que o agente usa para tirar as voltas erradas do caminho). */
    private int marcaDaTela() {
        try { return ResumoTela.de(controle.foco(), controle.lerNos()).texto.hashCode(); } catch (RuntimeException e) { return 0; }
    }

    // ------------------------------------------------------------------ caminhos aprendidos
    /** "deu certo", "aprende isso", "guarda esse caminho": depois de ele ensinar o caminho passo a passo. */
    static final Pattern APRENDE_CAMINHO = Pattern.compile(
            "^(?:" + NOMES + "\\s+)?(?:(?:isso|pronto|boa|ok|show|agora sim|viu|ai)\\s+)*(?:deu certo|funcionou|conseguiu|conseguimos|e assim(?: que faz)?|"
            + "(?:aprende|aprenda|guarda|guarde|grava|grave|memoriza|memorize|lembra|lembre)\\s+(?:isso|assim|esse caminho|o caminho|desse caminho|do caminho|esse jeito|como faz))"
            + "(?:\\s+(?:ai|ein|hein|safira|jarvis|amor))*$");
    /** "esquece os caminhos que você aprendeu". */
    static final Pattern ESQUECE_CAMINHOS = Pattern.compile(
            "^(?:" + NOMES + "\\s+)?(?:esquece|esqueca|apaga|apague|limpa|limpe|zera|zere)\\s+(?:todos\\s+)?(?:os\\s+|esses\\s+|seus\\s+)?caminhos"
            + "(?:\\s+(?:que (?:voce|vc) aprendeu|aprendidos|guardados|que aprendeu))?$");

    /** Responde aos comandos dos caminhos; null se a fala não é um deles. */
    String comandoDeCaminho(String texto) {
        String t = Texto.normalizar(texto);
        if (ESQUECE_CAMINHOS.matcher(t).find()) {
            int n = Caminhos.quantos();
            Caminhos.esquecerTudo();
            return n == 0 ? "Eu não tinha nenhum caminho guardado." : "Pronto, esqueci os " + n + " caminhos que eu tinha aprendido.";
        }
        if (APRENDE_CAMINHO.matcher(t).find()) {
            Caminhos.Tentativa tent = Caminhos.aberta(System.currentTimeMillis());
            if (tent == null || tent.tamanho() == 0) return null;  // nada sendo ensinado: é conversa
            int n = Caminhos.acertou(tent, null, System.currentTimeMillis());
            return n > 0 ? "Guardei o caminho de \"" + Texto.cortar(tent.pedido, 60) + "\", " + n + (n == 1 ? " passo" : " passos") + ". Da próxima vez eu vou direto."
                    : "Esse caminho eu já tinha guardado.";
        }
        return null;
    }

    private String continuarNetflix() {
        String aviso = ponte.recusaPorBloqueio();
        if (aviso != null) return aviso;
        Object[] r = ponte.abrirELer("netflix", false);
        String mensagem = (String) r[0];
        @SuppressWarnings("unchecked") List<Controle.Elemento> elementos = (List<Controle.Elemento>) r[1];
        if (elementos == null) return mensagem;
        JSONObject mapa = Mapas.carregar("netflix");
        if (mapa == null) mapa = new JSONObject();
        JSONObject perfil = mapa.optJSONObject("perfil");
        boolean novoPerfil = false;
        boolean escolher = false, minha = false;
        for (Controle.Elemento e : elementos) {
            if (e.texto.startsWith("Escolha o seu perfil")) escolher = true;
            if (e.texto.equals("Minha Netflix")) minha = true;
        }
        if (escolher) {
            String dono = Identidade.dono();  // o perfil tem o nome do dono (o Jarvis original só sabe se ele escreveu no cartão)
            if (dono.isEmpty()) return "Abri a Netflix, mas não sei qual é o seu perfil. Escreva o seu nome no cartão Personalidade; não toquei em nada dentro dela.";
            Controle.Elemento atual = null;
            for (Controle.Elemento e : elementos) if (e.texto.toLowerCase().contains(dono.toLowerCase())) { atual = e; break; }
            if (atual == null) return "Abri a Netflix, mas não achei o perfil " + dono + "; não toquei em nada dentro dela.";
            try {
                if (perfil == null || perfil.optInt("x") != atual.x || perfil.optInt("y") != atual.y) {
                    perfil = new JSONObject().put("x", atual.x).put("y", atual.y); novoPerfil = true;
                }
                String res = ponte.tocarPerfilEEsperar(perfil.getInt("x"), perfil.getInt("y"), dono, elementos);
                if (!res.startsWith("Toque confirmado")) return "Não consegui entrar no perfil da Netflix.";
                if (novoPerfil) { mapa.put("perfil", perfil); Mapas.salvar("netflix", mapa); }
            } catch (JSONException e) { return "Erro: " + e.getMessage(); }
        } else if (!minha) {
            return "Abri a Netflix, mas não reconheci a tela; não toquei em nada dentro dela.";
        }
        String resultado = ponte.continuarAssistindoPeloMapa();
        if (resultado.startsWith("Toque confirmado")) return ok("Pronto, continuando a sua série.");
        if (resultado.startsWith("Toque em")) return "Não consegui abrir o episódio.";
        return resultado;
    }

    // ------------------------------------------------------------------ conversa (streaming, fala por trechos)
    private static final Object FIM = new Object();

    /** Gera em streaming; na voz, fala cada trecho assim que ele fecha. Sem nada em 3 s fala "Deixa eu pensar...";
     *  em 45 s desiste e devolve null. */
    /** O pedido da marca [tela:...] da última conversa: ela disse que ia mexer no celular. */
    private volatile String telaPedida;
    /** Número da conversa em andamento: a thread de uma conversa abandonada (45 s ou fala cortada) não pode gravar o pedido de tela dela na conversa nova. */
    private final java.util.concurrent.atomic.AtomicInteger geracaoConversa = new java.util.concurrent.atomic.AtomicInteger();

    private String conversar(String texto, boolean complexa) { return conversar(texto, complexa, null); }

    /** {@code aviso}: diz a ela se esta mensagem pode virar ação no celular (vai junto da mensagem, não fica no histórico). */
    private String conversar(String texto, boolean complexa, String aviso) {
        telaPedida = null;
        final int minhaGeracao = geracaoConversa.incrementAndGet();
        BlockingQueue<Object> fila = new LinkedBlockingQueue<>();
        Thread gerador = new Thread(() -> {
            try {
                Conversa.Fatiador f = new Conversa.Fatiador(fila::add);
                // ordem do Claude: ela sabe de quem é e que "aqui" é a conversa com o Claude, para onde a resposta vai
                String pergunta = CANAL_CLAUDE.equals(canal) ? OrdensClaude.comContexto(texto) : texto;
                String pedida = Conversa.stream(pergunta, complexa, aviso, f::add);
                if (geracaoConversa.get() == minhaGeracao) telaPedida = pedida;
                f.fim();
            } catch (Throwable t) {
                Log.w(TAG, "conversa: " + t);
                fila.add("Erro ao conversar.");
            } finally { fila.add(FIM); }
        }, "jarvis-conversa");
        gerador.setDaemon(true);
        gerador.start();
        long t0 = System.currentTimeMillis();
        List<String> partes = new ArrayList<>();
        long[] quando = new long[2];  // primeira e última frase (ms desde o pedido)
        try {
            Object trecho = fila.poll(LIMITE_AVISO_S, TimeUnit.SECONDS);
            if (trecho == null) {
                if (porVoz) { amb.estado("pensando"); amb.falar(AVISO_PENSANDO); amb.aguardarFala(8000); amb.estado("pensando"); }
                long resta = Math.max(0, LIMITE_TOTAL_S * 1000L - (System.currentTimeMillis() - t0));
                trecho = fila.poll(resta, TimeUnit.MILLISECONDS);
            }
            while (trecho != null && trecho != FIM) {
                String s = (String) trecho;
                long agora = System.currentTimeMillis() - t0;
                if (partes.isEmpty()) quando[0] = agora;
                quando[1] = agora;
                partes.add(s);
                if (porVoz) { falouConversa = true; amb.estado("falando"); amb.falar(s); }
                if (porVoz && amb.cortada()) { amb.diag("resposta cortada por você: parei de esperar o resto"); Conversa.cancelar(gerador); return String.join(" ", partes); }
                trecho = fila.poll(LIMITE_TOTAL_S, TimeUnit.SECONDS);
            }
            if (porVoz && !partes.isEmpty()) {
                String f = Conversa.ultimo != null && Conversa.ultimo.startsWith("api:") ? Provedor.ultimoFormato : "";
                amb.diag(ritmoDaResposta(partes.size(), quando[0], quando[1], System.currentTimeMillis() - t0) + (f.isEmpty() ? "" : " · " + f));
            }
            if (trecho == null) {  // 45 s sem resposta: fecha a conexão, para a Luna ou o celular não ficarem presos nela
                Conversa.cancelar(gerador);
                if (porVoz) amb.diag("resposta demorou mais de " + LIMITE_TOTAL_S + " s: cancelei o pedido");
                return null;
            }
        } catch (InterruptedException e) { Conversa.cancelar(gerador); Thread.currentThread().interrupt(); return null; }
        return partes.isEmpty() ? null : String.join(" ", partes);
    }

    /** Diagnóstico: ela começou a falar antes da resposta inteira chegar? Se todas as frases chegaram juntas no fim, a
     *  API mandou a resposta de uma vez (sem streaming) e ela só pode falar depois de tudo. */
    static String ritmoDaResposta(int frases, long primeiraMs, long ultimaMs, long fimMs) {
        String p = String.format(java.util.Locale.ROOT, "%.1f", primeiraMs / 1000.0).replace('.', ',');
        String f = String.format(java.util.Locale.ROOT, "%.1f", fimMs / 1000.0).replace('.', ',');
        if (frases == 1) return "resposta: 1 frase, chegou em " + p + " s";
        if (ultimaMs - primeiraMs < 150)
            return "resposta: " + frases + " frases chegaram juntas em " + p + " s (a API mandou tudo de uma vez, sem streaming)";
        return "resposta: começou a falar em " + p + " s, enquanto o resto chegava (" + frases + " frases, fim em " + f + " s)";
    }

    // ------------------------------------------------------------------ atendimento por voz
    public static final class Resultado {
        public final String texto, resposta; public final boolean parouDeOuvir;
        Resultado(String texto, String resposta) {
            this.texto = texto; this.resposta = resposta;
            this.parouDeOuvir = resposta != null && resposta.startsWith("Pronto, parei de ouvir");
        }
    }

    /** Comando dito depois do nome. Bloqueado só vale o que dispensa a tela; o resto passa antes pelo desbloqueio por
     *  voz (código e voz do Jorge, ver Desbloqueio) e segue o pedido se abrir. Sem ele configurado, pede para desbloquear. */
    String executarAtivacao(String texto) {
        if (PARAR_DE_OUVIR.matcher(texto).find()) {
            amb.pausarEscuta();
            return "Pronto, parei de ouvir. Para voltar, toque e segure a bolha.";
        }
        Boolean b = amb.bloqueado();
        if (DESBLOQUEAR.matcher(texto).find() && soDesbloquear(texto)) {
            if (b != null && !b) return JA_ABERTO;
            Boolean abriu = porVoz ? amb.desbloquearPorVoz() : null;
            if (abriu == null) return RECUSA_DESBLOQUEIO;
            return abriu ? ABRI : null;  // não abriu: o motivo já foi falado
        }
        if (b == null || b) {  // na dúvida, bloqueado
            Router.Rota r = Router.classificar(texto);
            // bloqueado dá para marcar lembrete/alarme (e responder a hora), mas não ouvir a lista nem apagar
            boolean lembrete = ("acao:lembrete".equals(r.nome) && "criar".equals(r.parametros.get("op")))
                    || Lembretes.respondeHora(texto, System.currentTimeMillis());
            // avião, dados, localização, ponto de acesso e NFC passam pelo desbloqueio (lanterna, volume, brilho... não)
            if (!lembrete && (!PERMITIDAS_BLOQUEADO.contains(r.nome) || Ajustes.precisaDesbloqueio(r))) {
                Boolean abriu = porVoz ? amb.desbloquearPorVoz() : null;
                if (abriu == null) return BLOQUEADO;
                if (!abriu) return null;  // o motivo já foi falado
            }
        }
        return processar(texto);
    }

    /** "desbloqueia" sozinho (ou "abre o celular"), sem outro pedido junto ("desbloqueia e abre o WhatsApp" segue o pedido). */
    static boolean soDesbloquear(String texto) {
        String t = Texto.normalizar(texto).replaceAll("[^a-z0-9 ]", " ").trim();
        t = DESBLOQUEAR_FRASE.matcher(t).replaceAll(" ").replaceAll("\\b(o|a|meu|minha|celular|telefone|aparelho|tela|por favor|pra mim|ai|e|ja|agora)\\b", " ").trim();
        return t.isEmpty();
    }

    private static final Pattern DESBLOQUEAR_FRASE = Pattern.compile("\\b(desbloque\\w*|destranc\\w*|destrav\\w*|liber\\w*|abr\\w*)\\b");

    // ------------------------------------------------------------------ atendimento por texto (chat do app)
    /** Valor de {@link #canal} quando o pedido veio escrito no chat do app (vai para o histórico como "via"). */
    public static final String CANAL_TEXTO = "texto";
    /** Valor de {@link #canal} quando o pedido veio de uma ordem do Claude por notificação ({@link OrdensClaude}). */
    public static final String CANAL_CLAUDE = "claude";
    /** Por onde veio o pedido em andamento: {@link #CANAL_TEXTO}, {@link #CANAL_CLAUDE} ou "" (voz). Só muda com {@link #ocupado}. */
    private String canal = "";

    /** Pedido escrito (chat do app ou ordem do Claude): resposta só escrita, a confirmação é só no cartão. */
    private boolean porEscrito() { return CANAL_TEXTO.equals(canal) || CANAL_CLAUDE.equals(canal); }

    /** Ordem do Claude por notificação (ver {@link OrdensClaude}): como o chat do app, mas sem o "responda aqui" do
     *  começo (antes "responda" caía no responder do WhatsApp) e com o aviso de que quem pede é o Claude e que a
     *  resposta volta para a conversa com ele. Chamar na thread de {@link #fila}. */
    public String atenderOrdemClaude(String ordem) {
        String texto = OrdensClaude.preparar(ordem);
        if (texto.isEmpty()) return null;
        ocupado.lock();
        String antes = canal;
        try {
            canal = CANAL_CLAUDE;
            String r = processarSemTrava(texto);
            return r == null ? AVISO_DEMOROU : r;
        } catch (Exception e) {
            Log.w(TAG, "erro na ordem do Claude: " + e, e);
            return "Deu um erro ao executar o comando.";
        } finally { canal = antes; ocupado.unlock(); }
    }

    /** Uma mensagem escrita no chat do app: o mesmo caminho da voz (ações, agente de tela, lembretes, conversa com a
     *  memória e a personalidade), mas a resposta só volta como texto, sem falar: ele escreve quando não pode falar.
     *  Quem está escrevendo está com o celular na mão e desbloqueado, então não passa pela trava do bloqueio.
     *  Chamar na thread de {@link #fila} (um atendimento por vez, junto com a voz). */
    public String atenderPorTexto(String texto) {
        if (texto == null || texto.trim().isEmpty()) return null;
        Matcher m = CHAMADA.matcher(texto);
        String limpo = m.find() ? texto.substring(m.end()).trim() : texto.trim();
        if (limpo.isEmpty()) limpo = texto.trim();
        if (PARAR_DE_OUVIR.matcher(limpo).find()) {
            amb.pausarEscuta();
            return "Pronto, parei de ouvir. Para voltar, ligue a escuta na configuração ou toque e segure a bolha.";
        }
        ocupado.lock();
        String antes = canal;
        try {
            canal = CANAL_TEXTO;
            String r = processarSemTrava(limpo);
            return r == null ? AVISO_DEMOROU : r;
        } catch (Exception e) {
            Log.w(TAG, "erro ao atender por texto: " + e, e);
            return "Deu um erro ao executar o comando.";
        } finally { canal = antes; ocupado.unlock(); }
    }

    /** Uma fala: executa pelo mesmo caminho do texto e responde falando. {@code seguimento}: sem a palavra de ativação
     *  (silêncio não gera "Não entendi"). Chamar na thread de {@link #fila}. */
    public Resultado atenderPorVoz(String texto, boolean seguimento) {
        porVoz = true; falouConversa = false;
        amb.estado("pensando");
        String resposta;
        if (texto == null || texto.trim().isEmpty()) {
            porVoz = false;
            if (seguimento) return new Resultado(null, null);
            resposta = "Não entendi. Pode repetir?";
        } else {
            Matcher m = CHAMADA.matcher(texto);
            String limpo = m.find() ? texto.substring(m.end()).trim() : texto.trim();
            if (limpo.isEmpty()) limpo = texto.trim();
            texto = limpo;
            try { resposta = executarAtivacao(texto); }
            catch (Exception e) { Log.w(TAG, "erro ao executar: " + e, e); resposta = "Deu um erro ao executar o comando."; }
            finally { porVoz = false; }
        }
        if (resposta != null && (!falouConversa || resposta.equals(AVISO_DEMOROU))) {
            amb.estado("falando");
            amb.falar(resposta);
        }
        amb.aguardarFala(90000);
        return new Resultado(texto, resposta);
    }
}
