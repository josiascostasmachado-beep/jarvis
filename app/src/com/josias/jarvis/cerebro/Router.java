package com.josias.jarvis.cerebro;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Decide o que fazer com a frase: ação no celular, tarefa ou conversa. Porta de core/router.py e da
 *  camada de ações (core/camada_acoes.py). O classificador de modelo 0.5B foi trocado por regras
 *  conservadoras: na dúvida, vai para a conversa (nunca executa ação por palpite). */
public final class Router {
    private Router() { }

    public static final class Rota {
        public final String nome;                       // "acao:abrir_app", "modelo:1_5b"...
        public final Map<String, String> parametros = new HashMap<>();
        public boolean complexa;
        Rota(String nome) { this.nome = nome; }
        @Override public String toString() { return nome; }
    }

    // aplicados ao texto já normalizado
    private static final Map<String, String> PADROES_ACAO = new LinkedHashMap<>();
    static {
        // todos ancorados no começo do pedido ({@link #pedido}): o verbo é dirigido a ela. No meio de uma frase de conversa
        // ("ver a série tem um peso redobrado", "o próximo episódio foi foda", "eu abri a porta") não é comando.
        PADROES_ACAO.put("^continu[ae] (a )?(minha )?(serie|assistindo|de onde parei)", "continuar_netflix");
        PADROES_ACAO.put("^(?:abre|abra|abri|abrir)\\b (o |a )?(.+)", "abrir_app");
        PADROES_ACAO.put("^(?:liga|ligue|ligar|desliga|desligue|desligar)\\b (o |a )?wifi\\b", "toggle_wifi");
        PADROES_ACAO.put("^(?:toca|toque|tocar|pausa|pause|pausar)\\b|^(?:(?:passa|vai|pula|pular|passar)\\s+(?:pra|para|pro)\\s+(?:a |o )?)?proxim[oa]\\b(?:\\s+(?:musica|faixa|video|episodio))?$"
                + "|^(?:musica|faixa) anterior\\b|^volta (?:a |para a |pra )?(?:musica|faixa)\\b", "controle_midia");
        PADROES_ACAO.put("^que horas? (?:sao|e|eh)\\b", "hora_atual");
    }

    private static final Pattern COMANDO = Pattern.compile(
            "\\b(?:abre|abra|abri|abrir|liga|ligue|ligar|desliga|desligue|desligar|toca|toque|tocar|pausa|pause|pausar|continua|continue)\\b");

    private static final String[] PALAVRAS_COMPLEXIDADE = {"compare", "explique", "por que", "analis", "codigo", "planeje",
            "escreva um", "resuma", "calcule"};

    // ---------------------------------------------------------------- negação e valores (camada_acoes)
    private static final java.util.Set<String> NEGACOES = new java.util.HashSet<>(java.util.Arrays.asList("nao", "nunca", "nem", "jamais"));

    private static final Map<String, Map<String, Pattern>> PALAVRAS = new HashMap<>();
    static {
        Map<String, Pattern> wifi = new LinkedHashMap<>();
        wifi.put("desligar", Pattern.compile("\\bdeslig|\\bdesativ|\\bsem (o )?(wifi|internet)\\b|\\bcorta"));
        wifi.put("ligar", Pattern.compile("\\blig|\\bativ|\\bconecta"));
        PALAVRAS.put("toggle_wifi", wifi);
        Map<String, Pattern> midia = new LinkedHashMap<>();
        midia.put("pausar", Pattern.compile("\\bpaus|(?<!volta )(?<!voltar )\\bpara a musica\\b|\\bpera\\b|\\bsegura\\b"));
        midia.put("tocar", Pattern.compile("\\btoca\\b|\\bsolta o som\\b|\\bcontinua|\\bdespaus"));
        midia.put("proxima", Pattern.compile("\\bproxim|\\bpula|\\bavanca|\\bseguinte\\b"));
        midia.put("anterior", Pattern.compile("\\banterior\\b|\\bvolta a musica\\b"));
        PALAVRAS.put("controle_midia", midia);
    }

    static String normalizarSimples(String texto) {
        return Texto.semAcento(texto).replaceAll("\\bwi[- ]fi\\b", "wifi");
    }

    // ---------------------------------------------------------------- pedido direto (verbo dirigido a ela)
    /** Interjeições e chamadas no começo: "ok, ...", "oi, ...", "e aí ...", "então ...". */
    private static final Pattern INTERJEICAO = Pattern.compile(
            "^(?:(?:ok|okay|beleza|blz|entao|agora|e|ei|oi|ola|ai|tipo|bom|certo|ta|vai|amor|linda|gata|por favor|pfv|" + Cerebro.NOMES + ")\\b[\\s,.!:;-]*)+");
    /** Jeito educado de pedir: "pode...", "você consegue...", "quero que você...", "me faz um favor:". */
    private static final Pattern MODAL = Pattern.compile(
            "^(?:(?:voce|vc|tu)\\s+)?(?:pode|poderia|podia|consegue|conseguiria|da pra|da para|tem como|me faz um favor|faz um favor)\\b[\\s,:]*(?:(?:pra|para)\\s+mim\\s+)?(?:me\\s+)?"
            + "|^(?:eu\\s+)?(?:quero|queria|preciso|gostaria)\\s+que\\s+(?:(?:voce|vc|tu)\\s+)?(?:me\\s+)?");
    /** "quero continuar vendo minha série", "bora ouvir música": desejo dele seguido de infinitivo. */
    private static final Pattern QUERO = Pattern.compile("^(?:eu\\s+)?(?:quero|queria|preciso|vamos|bora|vamo|deixa eu|me deixa)\\s+");
    /** Verbos no começo de um pedido: imperativo, ou infinitivo depois de "pode"/"quero". */
    private static final Pattern VERBO_PEDIDO = Pattern.compile(
            "^(?:me\\s+)?(?:abre|abra|abrir|abri|liga|ligue|ligar|desliga|desligue|desligar|ativa|ative|ativar|desativa|desative|desativar|"
            + "toca|toque|tocar|pausa|pause|pausar|despausa|despausar|para(?!\\s+(?:mim|voce|vc|ele|ela|eles|elas|nos|que|quem|onde|quando|isso|de))|pare|parar|"
            + "continua|continue|continuar|retoma|retome|retomar|volta|volte|voltar|pula|pule|pular|passa|passe|passar|avanca|avance|avancar|"
            + "bota|bote|botar|coloca|coloque|colocar|poe|ponha|por|solta|solte|soltar|segura|segure|entra|entre|entrar|acessa|acesse|acessar|"
            + "usa|use|usar|mostra|mostre|mostrar|inicia|inicie|iniciar|ver|ve|veja|assiste|assista|assistir|ouvir|ouve|ouca|diz|fala|informa|que horas?)\\b"
            + "|^proxim[oa](?:\\s+(?:musica|faixa|video|episodio))?$|^(?:musica|faixa) anterior$");

    /** Máximo de palavras no nome do app de "abre X". */
    static final int NOME_APP_MAX = 8;

    /** O pedido direto da fala (texto normalizado), sem interjeição nem "você pode"/"quero que você", ou null se a fala
     *  não começa com um verbo dirigido a ela. "ver a série tem um peso redobrado" e "gosto de tudo nele" dão null. */
    private static final Pattern INFINITIVO_SOLTO = Pattern.compile("^(?:me\\s+)?(?:ver|ouvir|assistir|parar|usar|entrar|passar|pular|botar|soltar|por)\\b");
    private static final Pattern PALAVRA = Pattern.compile("\\w+");
    static String pedido(String q) {
        String t = semCortesia(q == null ? "" : q).replaceAll("[?!.]+$", "").trim();
        t = INTERJEICAO.matcher(t).replaceFirst("");
        boolean educado = false;
        Matcher m = MODAL.matcher(t);
        if (m.find() && m.end() > 0) { t = t.substring(m.end()).trim(); educado = true; }
        else if ((m = QUERO.matcher(t)).find()) { t = t.substring(m.end()).trim(); educado = true; }
        if (t.isEmpty() || !VERBO_PEDIDO.matcher(t).find()) return null;
        // infinitivo solto no começo ("ver a série depois...") só vale depois de "pode"/"quero"
        if (!educado && INFINITIVO_SOLTO.matcher(t).find()) return null;
        return t;
    }

    /** A fala sem cortesia, interjeição, chamada e "você pode"/"quero que você" (texto já normalizado), sem exigir verbo. */
    static String semEducado(String q) {
        String t = semCortesia(q == null ? "" : q).replaceAll("[?!.]+$", "").trim();
        t = INTERJEICAO.matcher(t).replaceFirst("");
        Matcher m = MODAL.matcher(t);
        if (m.find() && m.end() > 0) t = t.substring(m.end()).trim();
        else if ((m = QUERO.matcher(t)).find()) t = t.substring(m.end()).trim();
        return semCortesia(t);
    }

    /** A mensagem pede que ela faça algo (no começo ou depois de uma pausa)? Usado para conferir a marca [tela:...]
     *  da conversa: sem pedido, ela não mexe no celular. */
    public static boolean pedeAcao(String texto) {
        if (texto == null || texto.trim().isEmpty()) return false;
        // as pausas (vírgula, ponto) somem no normalizar: separa antes
        java.util.List<String> partes = new java.util.ArrayList<>();
        for (String frase : Texto.semAcento(texto).split("[,.;!?:\\n]+"))
            partes.addAll(java.util.Arrays.asList(Texto.normalizar(frase).split("\\s+(?:e|entao|depois)\\s+(?=(?:me\\s+)?(?:" + VERBOS_AGENTE + ")\\b)")));
        for (String parte : partes) {
            String p = parte.trim();
            if (p.isEmpty()) continue;
            if (pedido(p) != null || comandoDeAgente(p) != null) return true;
            String sem = INTERJEICAO.matcher(semCortesia(p)).replaceFirst("");
            Matcher m = MODAL.matcher(sem);
            boolean educado = m.find() && m.end() > 0;
            if (educado) sem = sem.substring(m.end());
            if (INICIA_VERBO_AGENTE.matcher(sem).find()
                    && (educado || !INICIA_INFINITIVO_AGENTE.matcher(sem).find())) return true;
        }
        return false;
    }

    private static boolean negado(String t, int inicio) {
        String[] oracoes = t.substring(0, inicio).split("[,.;:!?]", -1);
        String oracao = oracoes[oracoes.length - 1];
        Matcher w = PALAVRA.matcher(oracao);
        java.util.List<String> ps = new java.util.ArrayList<>();
        while (w.find()) ps.add(w.group());
        for (int i = Math.max(0, ps.size() - 3); i < ps.size(); i++) if (NEGACOES.contains(ps.get(i))) return true;
        return false;
    }

    /** O trecho que casa com o padrão vem negado? ("não desliga o wifi") */
    static boolean comandoNegado(String texto, String padrao) {
        String t = normalizarSimples(texto);
        Matcher m = Pattern.compile(normalizarSimples(padrao)).matcher(t);
        while (m.find()) if (negado(t, m.start())) return true;
        return false;
    }

    /** Valor do parâmetro pelas palavras-chave. null se nenhuma bater, se mais de um bater ou se vier negada. */
    static String valorPorPalavras(String acao, String texto) {
        String t = normalizarSimples(texto);
        java.util.List<String> achados = new java.util.ArrayList<>();
        for (Map.Entry<String, Pattern> e : PALAVRAS.get(acao).entrySet()) {
            Matcher m = e.getValue().matcher(t);
            boolean achou = false;
            while (m.find()) { achou = true; if (negado(t, m.start())) return null; }
            if (achou) achados.add(e.getKey());
        }
        return achados.size() == 1 ? achados.get(0) : null;
    }

    // ---------------------------------------------------------------- rotas
    public static Rota classificar(String query) {
        String q = Texto.normalizar(query);

        // WhatsApp antes de tudo, só com o pedido no começo da frase ("responde o João que...", "lê a conversa da Maria");
        // "cria uma tarefa de responder o João" continua sendo tarefa
        Rota zap = WhatsApp.rota(query);
        if (zap != null) return zap;

        // lembretes e alarmes: "me lembra de ligar pro fornecedor às 18h", "me acorda às 7", "cancela o alarme das 7"
        Rota lembrete = Lembretes.rota(query);
        if (lembrete != null) return lembrete;

        // avisos sozinhos: "silencia os avisos por 1 hora", "volta a me avisar", "sempre me avisa da Maria"
        Rota avisos = Avisos.rota(query);
        if (avisos != null) return avisos;

        // botões da aba de configurações rápidas: "desliga o bluetooth", "volume no 50", "liga a lanterna" (direto, sem IA)
        Rota ajuste = Ajustes.rota(query);
        if (ajuste != null) return ajuste;

        // "abre o Brave e o YouTube Music dentro do Brave", "abre o Brave e entra no YouTube Music": o site no navegador,
        // direto (antes ia para o agente procurar um app com esse nome todo na tela inicial)
        Matcher nav = ABRE_NAVEGADOR.matcher(semCortesia(q));
        if (nav.find() && Abertura.navegadorESite(nav.group(1))) {
            Rota r = new Rota("acao:abrir_app");
            // o nome do texto cru, sem normalizar: um endereço dito junto ("g1.globo.com") precisa dos pontos
            Matcher cru = ABRE_NAVEGADOR.matcher(Texto.semAcento(query).replaceAll("[,!?;:]+", " ").replaceAll("\\s+", " ").trim());
            r.parametros.put("nome_app", cru.find() ? cru.group(1).replaceAll("[.]+$", "").trim() : nav.group(1));
            return r;
        }

        // "abre o Gmail e lê o último email": pediu para abrir o app, então é o agente de tela, não o resumo das notificações
        if (ABRE_E_FAZ.matcher(semCortesia(q)).find()) return comandoDeAgente(query);

        // lista de tarefas antes do resto: "cria uma tarefa de abrir o Spotify" não é "abrir_app"
        if (Tarefas.ehComando(query)) return new Rota("acao:tarefa");

        // "atualiza o Jarvis", "tem versão nova?": verifica a Release e pede o toque em Confirmar
        if (ehAtualizacao(q)) return new Rota("acao:atualizar");

        // pedido de vários passos num app ("abre o Mercado Livre e procura furadeira"): agente de tela
        Rota agente = comandoDeAgente(query);
        if (agente != null) return agente;

        // comandos de tela vêm antes da mídia: "toca em Enviar" não é "tocar música"
        Rota tela = comandoDeTela(query);
        if (tela != null) return tela;

        // clima vem antes: "vai chover no próximo sábado" casaria com o "próximo" da mídia
        if (!COMANDO.matcher(q).find() && Clima.ehPergunta(q)) return new Rota("acao:clima");

        // daqui para baixo só com pedido direto: verbo dirigido a ela no começo da fala ("abre...", "pode abrir...",
        // "quero continuar minha série"). Conversa, opinião ou gosto vai para a conversa, mesmo citando série, app ou música.
        String ped = pedido(q);
        if (ped != null) {
            // "você pode abrir o Mercado Livre e procurar furadeira": o mesmo pedido de vários passos, sem o "você pode"
            if (!ped.equals(semCortesia(q))) {
                Rota ag = comandoDeAgente(ped);
                if (ag != null) { ag.parametros.put("pedido", query.trim()); return ag; }
            }
            boolean negou = false;
            for (Map.Entry<String, String> e : PADROES_ACAO.entrySet()) {
                Matcher m = Pattern.compile(e.getKey()).matcher(ped);
                if (m.find()) {
                    if (PALAVRAS.containsKey(e.getValue()) && comandoNegado(ped, e.getKey())) { negou = true; break; }
                    // "abre o jogo comigo, o que você acha de mim?": nome comprido demais não é app
                    if ("abrir_app".equals(e.getValue()) && m.group(2) != null && m.group(2).trim().split("\\s+").length > NOME_APP_MAX) break;
                    return new Rota("acao:" + e.getValue());
                }
            }
            if (!negou) {
                Rota r = classificarAcaoPorRegras(ped, query.trim());
                if (r != null) return r;
            }
        }

        int numPalavras = q.isEmpty() ? 0 : q.split(" ").length;
        boolean complexa = numPalavras > 25;
        for (String p : PALAVRAS_COMPLEXIDADE) if (q.contains(p)) complexa = true;
        Rota conversa = new Rota("modelo:1_5b");
        conversa.complexa = complexa;
        return conversa;
    }

    // ---------------------------------------------------------------- atualizar o próprio Jarvis
    /** Sem dizer de quê, ou dizendo que é do Jarvis: "tem atualização do WhatsApp" não é. */
    private static final String DO_JARVIS = "(?: (?:sua|tua|do jarvis|da safira|pra voce|para voce|pra vc|do app|do aplicativo))?(?: ai| agora)?$";
    private static final Pattern ATUALIZAR = Pattern.compile(
            "^(?:" + Cerebro.NOMES + " )?(?:se )?atualiza(?:r)?(?: (?:voce|vc|a?i|agora|sozinho|o app|o aplicativo))*$"
            + "|\\batualiz\\w* (?:o |a )?(?:jarvis|safira|voce|vc|(?:o )?(?:seu|teu) (?:app|aplicativo))\\b"
            + "|\\b(?:tem|ha|existe|saiu|chegou) (?:alguma |uma )?(?:versao nova|nova versao|atualizacao)" + DO_JARVIS
            + "|\\b(?:verific|procur|chec|busc|olh)\\w* (?:se (?:tem|ha|saiu) )?(?:alguma |uma |a )?(?:atualizac\\w*|versao nova|nova versao)" + DO_JARVIS);

    /** Pedido para o Jarvis se atualizar (texto já normalizado). "atualiza a lista de tarefas" não é. */
    static boolean ehAtualizacao(String q) { return ATUALIZAR.matcher(q).find(); }

    // ---------------------------------------------------------------- agente de tela (pedidos de vários passos)
    /** Infinitivos de pedido ("você pode abrir o Mercado Livre e procurar furadeira"); soltos no começo não são pedido. */
    private static final String INFINITIVOS_AGENTE = "procurar|pesquisar|buscar|mandar|enviar|responder|escrever|digitar|mostrar|entrar|colocar|achar|"
            + "encontrar|olhar|conferir|checar|verificar|tirar|apagar|ligar|desligar|tocar|clicar|salvar|baixar|comprar|adicionar|curtir|postar|publicar|compartilhar";
    private static final String VERBOS_AGENTE = "procura|procure|pesquisa|pesquise|busca|busque|liga|ligue|desliga|desligue|ativa|ative|desativa|desative|"
            + "le|leia|ler|mostra|mostre|manda|mande|envia|envie|toca|toque|clica|clique|aperta|aperte|abre|abra|entra|entre|coloca|ponha|muda|mude|"
            + "configura|configure|compra|compre|adiciona|adicione|segue|curte|responde|responda|escreve|escreva|digita|digite|fecha|feche|ve|veja|"
            + "confere|confira|checa|verifica|verifique|acha|ache|encontra|encontre|salva|baixa|instala|cria|crie|apaga|exclui|posta|publica|compartilha|"
            + "diz|fala|conta|resume|aumenta|diminui|sobe|desce|escolhe|escolha|seleciona|selecione|faz|faca|loga|logue|paga|pague|transfere|transfira|cadastra|cadastre|marca|desmarca|copia|cola|"
            + "mexe|mexa|tira|tire|grava|grave|edita|edite|altera|altere|troca|troque|renomeia|renomeie|anota|anote|pausa|pula|olha|olhe|pega|limpa|limpe|arquiva|deleta|exclua|ativa|desliga|apague|coloque|bote|delete|remova|remove|" + INFINITIVOS_AGENTE;
    // (compilados uma vez: pedeAcao roda a cada frase da conversa)
    private static final Pattern INICIA_VERBO_AGENTE = Pattern.compile("^(?:me\\s+)?(?:" + VERBOS_AGENTE + "|da uma olhada|olha|ajuda)\\b");
    private static final Pattern INICIA_INFINITIVO_AGENTE = Pattern.compile("^(?:me\\s+)?(?:" + INFINITIVOS_AGENTE + "|ler|ver)\\b");
    /** "apaga a última foto da galeria", "desliga o Bluetooth nas configurações": verbo no começo e o app no fim. Sem "toca" (música)
     *  nem "liga pra" (ligação), que têm rotas próprias. O app precisa ser conhecido ({@link #ehApp}). */
    private static final Pattern VERBO_NO_APP = Pattern.compile(
            "^(?:le|leia|ler|ve|veja|mostra|mostre|confere|confira|checa|verifica|verifique|apaga|apague|exclui|exclua|deleta|edita|edite|muda|mude|altera|altere|"
            + "troca|troque|ativa|ative|desativa|desative|liga(?!\\s+(?:pra|para|pro)\\b)|ligue(?!\\s+(?:pra|para|pro)\\b)|desliga|desligue|marca|desmarca|responde|responda|"
            + "escreve|escreva|anota|anote|renomeia|renomeie|adiciona|adicione|salva|salve|arquiva|curte|tira|tire)\\b.*\\s(?:no|na|nos|nas|do|da|dos|das|em|pelo|pela)\\s+(?:app\\s+(?:do|da)\\s+)?(.+)$");
    /** "abre o Brave e ...", com o nome dela ou "pode" na frente. */
    private static final Pattern ABRE_NAVEGADOR = Pattern.compile(
            "^(?:" + Cerebro.NOMES + "\\s+)?(?:(?:voce |vc )?(?:pode|poderia|consegue)\\s+)?(?:abre|abra|abri|abrir|entra|entre|entrar|vai|va|acessa|acesse|acessar)\\s+(?:no |na |em |pro |pra )?(.+)$");
    /** "abre X e <verbo> ...": abrir o app e fazer algo nele. */
    private static final Pattern ABRE_E_FAZ = Pattern.compile(
            "^(?:abre|abra|abri|abrir|entra|entre|vai|va|acessa|acesse)\\s+(?:no |na |em |para o |para a |pro |pra |o |a )?(.+?)\\s+e\\s+(?:depois\\s+|entao\\s+|la\\s+)?(?:me\\s+|ai\\s+|la\\s+)?(?:" + VERBOS_AGENTE + ")\\b.*$");
    /** "procura furadeira no mercado livre". */
    private static final Pattern PROCURA_NO_APP = Pattern.compile("^(?:procura|procure|pesquisa|pesquise|busca|busque|acha|ache)\\s+(.+?)\\s+(?:no|na|em)\\s+(?:o |a )?(.+)$");
    /** "procura furadeira", "pesquisa por furadeira", "busca furadeira na internet": sem app, vale o app aberto (ou o navegador).
     *  Pergunta de conhecimento ("pesquisa sobre buracos negros", "procura o que é…") continua com a conversa. */
    private static final Pattern BUSCA_SOLTA = Pattern.compile(
            "^(?:procura|procure|procurar|pesquisa|pesquise|pesquisar|busca|busque|buscar)\\s+(?:por\\s+|pelo\\s+|pela\\s+)?"
            + "(?!(?:sobre|o que|que|quem|como|quando|onde|qual|quais|quanto|quantos|por que|porque|se|a respeito)\\b)\\S.*$");
    /** "no instagram me lê a última DM". */
    private static final Pattern NO_APP_FAZ = Pattern.compile("^(?:no|na|do|da)\\s+(.+?)[ ,]+(?:me\\s+|ai\\s+)?(?:" + VERBOS_AGENTE + ")\\b.*$");
    private static final Pattern PREFIXO_AGENTE = Pattern.compile("^(?:agente(?: de tela)?|controla o celular|usa o celular|mexe no celular)\\s*[:,]?\\s+(.+)$");
    private static final String[] APPS_EXTRAS = {"configuracao", "configuracoes", "ajustes", "google", "olx", "ifood", "uber", "99", "amazon", "bluetooth", "camera", "galeria", "play store",
            "notas", "calendario", "agenda", "relogio", "contatos", "fotos", "arquivos", "mensagens", "nubank", "zap", "whats", "linkedin", "pinterest", "waze", "x", "twitter", "kwai", "discord"};

    private static boolean ehApp(String nome) {
        nome = nome.replaceAll("^(?:o |a |os |as )", "").replaceAll("\\s+(?:ai|agora|pra mim|para mim)$", "").trim();
        if (Ponte.MAPA_APPS.containsKey(nome)) return true;
        for (String e : APPS_EXTRAS) if (nome.equals(e)) return true;
        return false;
    }

    /** Pedido que precisa de mais de um passo na tela, para o {@link AgenteTela}. null se não for. */
    static Rota comandoDeAgente(String query) {
        String q = semCortesia(Texto.normalizar(query));
        boolean agente = false;
        if (PREFIXO_AGENTE.matcher(q).find() || ABRE_E_FAZ.matcher(q).find()) agente = true;
        else {
            Matcher m = PROCURA_NO_APP.matcher(q);
            if (m.find() && ehApp(m.group(2).trim())) agente = true;
            else if ((m = NO_APP_FAZ.matcher(q)).find() && ehApp(m.group(1).trim())) agente = true;
            else if ((m = VERBO_NO_APP.matcher(q)).find() && ehApp(m.group(1).trim())) agente = true;
            else if (BUSCA_SOLTA.matcher(q).find() && !Clima.ehPergunta(q)) agente = true;  // "procura furadeira" dentro do app aberto
        }
        if (!agente) return null;
        Rota r = new Rota("acao:agente");
        r.parametros.put("pedido", query.trim());
        return r;
    }

    // ---------------------------------------------------------------- comandos de tela (acessibilidade)
    /** "toca em X" exige "em" (ou "no botão/na opção..."), para não confundir com "toca a música". */
    private static final Pattern TOCAR = Pattern.compile(
            "^(?:(?:toca|toque|tocar)\\s+(?:em|no botao|na opcao|no icone|na aba|no link|no campo)"
            + "|(?:clica|clique|clicar|aperta|aperte|apertar|seleciona|selecione|selecionar|pressiona|pressione)(?:\\s+(?:em|no|na|nos|nas|o|a|os|as))?)"
            + "\\s+(?:(?:o|a)\\s+)?(?:botao\\s+|opcao\\s+|icone\\s+|aba\\s+|link\\s+)?(.+)$");
    private static final Pattern ROLAR = Pattern.compile(
            "^(?:rola|role|rolar|desliza|deslize|arrasta|arraste)(?:\\s+(?:a tela|a pagina|isso))?\\s+(?:pra|para)\\s+(baixo|cima)\\b"
            + "|^(desce|descer|sobe|subir)\\s+(?:a tela|a pagina|mais)\\b");
    private static final Pattern VOLTAR = Pattern.compile("^(?:volta|voltar|volte)(?:\\s+(?:uma tela|pra tras|para tras|a tela|uma pagina))?$");
    private static final Pattern INICIO = Pattern.compile("^(?:vai|volta|ir|voltar|va)\\s+(?:pra|para|pro|para o)\\s+(?:a\\s+)?(?:tela inicial|inicio|home)$|^tela inicial$");
    /** "digita isso aqui pra mim", "escreve o texto que você fez", "cola essa mensagem": o texto é o que ela escreveu antes
     *  na conversa, não as palavras "isso aqui pra mim" (caso real 22/12: digitou "isso na barra de mensagens por favor"). */
    private static final Pattern DIGITAR_ISSO = Pattern.compile(
            "^(?:me\\s+)?(?:digita|digite|digitar|escreve|escreva|escrever|cola|cole|colar|coloca|coloque|bota|bote|poe|ponha)\\s+(?:(?:literalmente|exatamente|ai|la|aqui)\\s+)?"
            + "(?:(?:o|esse|este|aquele|teu|seu|aquele)\\s+texto|isso|isto|aquilo|essa mensagem|esta mensagem|a mensagem|essas palavras|"
            + "o que (?:voce|vc|tu) (?:escreveu|disse|falou|mandou|fez)|ele|ela)\\b(?!\\s*[:\\-]\\s*\\S)");
    private static final Pattern DIGITAR = Pattern.compile("^(?:digita|digite|digitar|escreve (?:ai|aqui|no campo)|escreva (?:ai|aqui|no campo))\\s*:?\\s+(.+)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LER_TELA = Pattern.compile(
            "^(?:le|ler|leia|lê)\\s+(?:a|essa|esta)\\s+tela$|^o que (?:tem|esta|ta|aparece) (?:na|nessa|nesta) tela$");

    /** Tirar a cortesia do começo/fim: "por favor toca em Configurações aí". */
    private static String semCortesia(String t) {
        return t.replaceAll("^(?:por favor|pfv|agora|entao|e)\\s+", "").replaceAll("\\s+(?:por favor|pra mim|para mim|ai|pfv)$", "").trim();
    }

    /** Comandos de tela: tocar, rolar, voltar, ir para o início, digitar, ler a tela. null se não for um deles. */
    static Rota comandoDeTela(String query) {
        String q = semCortesia(Texto.normalizar(query));
        Matcher m;
        if ((m = TOCAR.matcher(q)).find()) {
            String alvo = m.group(1).trim();
            if (alvo.isEmpty()) return null;
            Rota r = new Rota("acao:tela"); r.parametros.put("op", "tocar"); r.parametros.put("alvo", alvo); return r;
        }
        if ((m = ROLAR.matcher(q)).find()) {
            String d = m.group(1) != null ? m.group(1) : (m.group(2).startsWith("desc") ? "baixo" : "cima");
            Rota r = new Rota("acao:tela"); r.parametros.put("op", "rolar"); r.parametros.put("direcao", d); return r;
        }
        if (VOLTAR.matcher(q).find()) { Rota r = new Rota("acao:tela"); r.parametros.put("op", "voltar"); return r; }
        if (INICIO.matcher(q).find()) { Rota r = new Rota("acao:tela"); r.parametros.put("op", "inicio"); return r; }
        if (LER_TELA.matcher(q).find()) { Rota r = new Rota("acao:tela"); r.parametros.put("op", "ler"); return r; }
        if (DIGITAR_ISSO.matcher(q).find()) {
            Rota r = new Rota("acao:tela"); r.parametros.put("op", "digitar"); r.parametros.put("anterior", "1"); return r;
        }
        // digitar: o texto vai como foi dito (com maiúsculas e acentos), só sem o verbo
        m = DIGITAR.matcher(Texto.semAcento(query.trim()));
        if (m.find()) {
            String texto = query.trim().substring(m.start(1)).replaceAll("[.!]+$", "").trim();
            if (texto.isEmpty()) return null;
            Rota r = new Rota("acao:tela"); r.parametros.put("op", "digitar"); r.parametros.put("texto", texto); return r;
        }
        return null;
    }

    // ---------------------------------------------------------------- ação em linguagem natural (sem modelo)
    private static final Pattern VERBO_APP = Pattern.compile(
            "\\b(?:abr\\w+|entr(?:ar|a|e) (?:no|na|em)|acess(?:ar|a|e)|usar|mostra(?:r)?|inicia(?:r)?)\\s+(?:(?:o|a)\\s+)?(.+)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CONTEXTO_MIDIA = Pattern.compile("\\b(?:musica|som|faixa|cancao|video|podcast|episodio|player|spotify|youtube)\\b");
    /** "me diz as horas", "que horas são", "que hora é": não "que horas você dorme" nem "meu horário de trabalho". */
    private static final Pattern PERGUNTA_HORA = Pattern.compile("^que horas? (?:sao|e|eh|tem)\\b|^(?:me\\s+)?(?:diz|fala|informa|ve|ver|da)\\s+(?:a |as )?horas?\\b");
    private static final Pattern FALA_NETFLIX = Pattern.compile("serie|seriado|episodio|capitulo|netflix");
    private static final Pattern VERBO_CONTINUAR = Pattern.compile("continu|retom|\\bparei\\b|\\bver\\b|\\bvendo\\b|assist");

    /** Nome do app citado na frase ("" se não der para saber). */
    static String nomeDoApp(String texto) {
        String t = normalizarSimples(texto);
        for (String nome : Ponte.MAPA_APPS.keySet()) if (Pattern.compile("\\b" + nome + "\\b").matcher(t).find()) return nome;
        Matcher m = VERBO_APP.matcher(texto);
        String nome = m.find() ? m.group(1).replaceAll("^[ ,.!?]+|[ ,.!?]+$", "") : "";
        nome = nome.replaceAll("(?i)(?:[\\s,]+(?:por favor|pra mim|para mim|aí))+$", "");
        return nome.split("\\s+").length <= 3 ? nome : "";
    }

    /** {@code ped}: o pedido direto ({@link #pedido}); {@code original}: a fala inteira (para cidade e quando do clima). */
    private static Rota classificarAcaoPorRegras(String ped, String original) {
        String texto = ped;
        String q = ped;
        String t = normalizarSimples(ped);
        boolean temVerboAbrir = Pattern.compile("\\babr(?:e|a|i|ir)\\b").matcher(t).find();
        // wifi: precisa falar de wifi
        if (q.contains("wifi") || q.contains("rede sem fio") || q.contains("internet sem fio")) {
            String v = valorPorPalavras("toggle_wifi", texto);
            if (v != null) { Rota r = new Rota("acao:toggle_wifi"); r.parametros.put("estado", v); return r; }
        }
        // mídia: precisa falar de música/som/faixa
        if (CONTEXTO_MIDIA.matcher(q).find()) {
            String v = valorPorPalavras("controle_midia", texto);
            if (v != null) { Rota r = new Rota("acao:controle_midia"); r.parametros.put("acao", v); return r; }
        }
        if (PERGUNTA_HORA.matcher(q).find()) return new Rota("acao:hora_atual");
        if (FALA_NETFLIX.matcher(q).find() && VERBO_CONTINUAR.matcher(q).find() && !temVerboAbrir) return new Rota("acao:continuar_netflix");
        if (Clima.plausivel(original) && Clima.ehPergunta(Texto.normalizar(original))) {
            Rota r = new Rota("acao:clima");
            String quando = Clima.extrairQuando(Texto.normalizar(original)), cidade = Clima.extrairCidade(original);
            if (!quando.isEmpty()) r.parametros.put("quando", quando);
            if (!cidade.isEmpty()) r.parametros.put("cidade", cidade);
            return r;
        }
        // "quero entrar no spotify", "acessa o chrome": só com app conhecido (nome livre fica para "abre ...")
        if (Pattern.compile("\\b(?:entr(?:ar|a|e) (?:no|na|em)|acess(?:ar|a|e)|usar|mostra(?:r)?|inicia(?:r)?)\\b").matcher(t).find()) {
            String nome = nomeDoApp(texto);
            if (!nome.isEmpty() && Ponte.MAPA_APPS.containsKey(nome)) { Rota r = new Rota("acao:abrir_app"); r.parametros.put("nome_app", nome); return r; }
        }
        return null;
    }
}
