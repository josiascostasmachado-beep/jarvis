package com.josias.jarvis.cerebro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Os botões da aba de configurações rápidas (a que desce no canto superior direito) por pedido direto, sem IA (pedido do
 *  Jorge 27/12): Bluetooth, dados móveis, modo avião, lanterna, brilho, volume, silencioso/vibrar, não perturbe, economia de
 *  bateria, localização, rotação, modo escuro, ponto de acesso e NFC. O Wi-Fi continua no {@link Ponte#toggleWifi}.
 *  <p>Ordem de tentativa: API do Android, comando no shell (depuração sem fio ou Shizuku) e só no fim o botão da aba pela
 *  acessibilidade. Brilho e volume nunca vão pela aba: nos testes ela não conseguia mexer nas barras (Jorge 27/12). */
public final class Ajustes {
    private Ajustes() { }

    // ------------------------------------------------------------------ o que cada botão é
    static final class Alvo {
        final String id, nome; final boolean feminino;
        final String[] ligar, desligar, bloco;
        Alvo(String id, String nome, boolean feminino, String[] ligar, String[] desligar, String... bloco) {
            this.id = id; this.nome = nome; this.feminino = feminino; this.ligar = ligar; this.desligar = desligar; this.bloco = bloco;
        }
        String estado(boolean on) { return on ? (feminino ? "ligada" : "ligado") : (feminino ? "desligada" : "desligado"); }
        String artigo() { return feminino ? "a " : "o "; }
    }

    private static String[] c(String... s) { return s; }

    static final Map<String, Alvo> ALVOS = new LinkedHashMap<>();
    static void alvo(Alvo a) { ALVOS.put(a.id, a); }
    static {
        alvo(new Alvo("bluetooth", "Bluetooth", false, c("cmd bluetooth_manager enable", "svc bluetooth enable"),
                c("cmd bluetooth_manager disable", "svc bluetooth disable"), "Bluetooth"));
        alvo(new Alvo("dados", "Dados móveis", false, c("svc data enable"), c("svc data disable"), "Dados móveis", "Dados", "Internet móvel"));
        alvo(new Alvo("aviao", "Modo avião", false, c("cmd connectivity airplane-mode enable"), c("cmd connectivity airplane-mode disable"),
                "Modo avião", "Avião"));
        alvo(new Alvo("lanterna", "Lanterna", true, c(), c(), "Lanterna"));
        alvo(new Alvo("economia", "Economia de bateria", true, c("cmd power set-mode 1"), c("cmd power set-mode 0"),
                "Economia de bateria", "Economizar bateria", "Economia de energia", "Poupança de bateria"));
        alvo(new Alvo("localizacao", "Localização", true, c("cmd location set-location-enabled true"), c("cmd location set-location-enabled false"),
                "Localização", "GPS"));
        alvo(new Alvo("rotacao", "Rotação automática", true, c("settings put system accelerometer_rotation 1"),
                c("settings put system accelerometer_rotation 0"), "Girar automaticamente", "Rotação automática", "Girar tela"));
        alvo(new Alvo("escuro", "Modo escuro", false, c("cmd uimode night yes"), c("cmd uimode night no"), "Modo escuro", "Tema escuro"));
        alvo(new Alvo("nao_perturbe", "Não perturbe", false, c("cmd notification set_dnd on"), c("cmd notification set_dnd off"),
                "Não perturbe", "Não perturbar"));
        alvo(new Alvo("hotspot", "Ponto de acesso", false, c(), c(), "Ponto de acesso", "Hotspot", "Roteador Wi-Fi", "Roteador", "Ancoragem"));
        alvo(new Alvo("nfc", "NFC", false, c("svc nfc enable"), c("svc nfc disable"), "NFC"));
        alvo(new Alvo("brilho_auto", "Brilho automático", false, c("settings put system screen_brightness_mode 1"),
                c("settings put system screen_brightness_mode 0"), "Brilho automático", "Brilho adaptável"));
    }

    /** Com o celular bloqueado, estes passam antes pelo desbloqueio: alguém com o celular na mão não corta a internet nem a
     *  localização dele. Lanterna, volume, brilho, silencioso e o resto valem bloqueado (como o Wi-Fi já valia). */
    static final java.util.Set<String> SO_DESBLOQUEADO = new java.util.HashSet<>(Arrays.asList("aviao", "dados", "localizacao", "hotspot", "nfc"));

    // ------------------------------------------------------------------ o pedido
    /** Um ajuste pedido. op: ligar, desligar, mais, menos, valor (0-100) ou modo (normal, vibrar, silencioso). */
    public static final class Item {
        public final String alvo, op; public final int valor; public final String extra;
        Item(String alvo, String op, int valor, String extra) { this.alvo = alvo; this.op = op; this.valor = valor; this.extra = extra == null ? "" : extra; }
        String codificar() { return alvo + ":" + op + ":" + valor + ":" + extra; }
        static Item ler(String s) {
            String[] p = s.split(":", -1);
            return p.length < 4 ? null : new Item(p[0], p[1], Integer.parseInt(p[2]), p[3]);
        }
        @Override public String toString() { return codificar(); }
    }

    static final String VERBO_LIGAR = "liga|ligue|ligar|ativa|ative|ativar|acende|acenda|acender|habilita|habilite|habilitar|poe|ponha|por|coloca|coloque|colocar|bota|bote|botar|deixa|deixe|deixar";
    static final String VERBO_DESLIGAR = "desliga|desligue|desligar|desativa|desative|desativar|apaga|apague|apagar|desabilita|desabilite|desabilitar|tira|tire|tirar";
    static final String VERBO_MAIS = "aumenta|aumente|aumentar|sobe|suba|subir|levanta|levante|levantar";
    static final String VERBO_MENOS = "diminui|diminua|diminuir|abaixa|abaixe|abaixar|baixa|baixe|baixar|reduz|reduza|reduzir";
    static final String VERBO_VALOR = "coloca|coloque|colocar|bota|bote|botar|poe|ponha|por|deixa|deixe|deixar|muda|mude|mudar|ajusta|ajuste|ajustar|joga|jogue|seta|define|defina";
    static final String VERBOS = VERBO_LIGAR + "|" + VERBO_DESLIGAR + "|" + VERBO_MAIS + "|" + VERBO_MENOS + "|" + VERBO_VALOR + "|silencia|silencie|silenciar|muta|mute|mutar";

    private static final Pattern INICIO_VERBO = Pattern.compile("^(?:me\\s+)?(" + VERBOS + ")\\b\\s*(.*)$");
    /** Vários pedidos numa fala: "liga o bluetooth e desliga o wifi". */
    private static final Pattern DIVISAO = Pattern.compile("\\s*(?:,|\\be depois\\b|\\bdepois\\b|\\be tambem\\b|\\be\\b|\\btambem\\b)\\s+(?=(?:me\\s+)?(?:" + VERBOS + ")\\b)");
    /** "volume no 50", "brilho no máximo", "som mais alto", "volume do toque em 30" (sem "tá", "ficou": isso é conversa). */
    private static final Pattern BARE_NIVEL = Pattern.compile(
            "^(?:o |a )?(?:volume|som|brilho|luz)(?: (?:do|da|das|dos|de) \\w+)?\\s+(?:no|na|em|pra|para|ao|mais|menos|\\d)\\b");
    /** Outro pedido junto ("liga o bluetooth e abre o spotify"): não é só ajuste, fica com o resto do roteador. */
    private static final Pattern OUTRO_PEDIDO = Pattern.compile(
            "\\b(?:e|depois|entao)\\s+(?:me\\s+)?(?:abre|abra|abrir|toca|toque|manda|mande|envia|envie|procura|procure|pesquisa|busca|entra|entre|vai|mostra|le|leia|"
            + "responde|escreve|digita|chama|liga pra|liga para|faz|faca|pausa|pula|passa|volta|tira|lembra)\\b");
    private static final Pattern NEGADO = Pattern.compile("^(?:nao|nunca|nem|jamais)\\b");

    private static final Object[][] NOMES = {
            {"brilho_auto", "\\bbrilho (?:automatico|adaptavel|adaptativo)\\b|\\bauto brilho\\b"},
            {"bluetooth", "\\bblue ?tooth\\b|\\bbluetu\\w*|\\bblutu\\w*"},
            {"aviao", "\\b(?:modo )?avia?o\\b"},
            {"dados", "\\bdados(?: moveis| do celular| da operadora| do chip)?\\b|\\binternet (?:movel|do chip|da operadora|do celular)\\b|\\b[45]g\\b"},
            {"lanterna", "\\blanterna\\b|\\bflash\\b"},
            {"economia", "\\b(?:modo (?:de )?)?econom\\w*(?: de)?(?: (?:bateria|energia))?\\b|\\bpoupanca de (?:bateria|energia)\\b"},
            {"localizacao", "\\blocalizacao\\b|\\bgps\\b"},
            {"rotacao", "\\b(?:auto ?)?rotacao(?: automatica| da tela)?\\b|\\bgirar(?: a tela)?(?: automaticamente)?\\b|\\bgiro automatico\\b"},
            {"escuro", "\\b(?:modo|tema) escuro\\b|\\bdark mode\\b"},
            {"nao_perturbe", "\\bnao (?:perturbe|perturbar)\\b|\\bdnd\\b"},
            {"hotspot", "\\bhot ?spot\\b|\\bponto de acesso\\b|\\broteador\\b|\\bancoragem\\b|\\broteamento\\b|\\bcompartilh\\w* (?:a )?internet\\b"},
            {"nfc", "\\bnfc\\b"},
            {"wifi", "\\bwifi\\b|\\brede sem fio\\b"},
    };
    private static final List<Object[]> PADROES = new ArrayList<>();
    static { for (Object[] n : NOMES) PADROES.add(new Object[]{n[0], Pattern.compile((String) n[1])}); }

    private static final Pattern BRILHO = Pattern.compile("\\bbrilho\\b|\\bluz da tela\\b|\\bluminosidade\\b|\\btela mais (?:clara|escura)\\b");
    private static final Pattern LUZ = Pattern.compile("\\bluz\\b");
    private static final Pattern LUZ_DE_CASA = Pattern.compile("\\bluz (?:da|do|de) (?:sala|quarto|cozinha|banheiro|casa|garagem|varanda|corredor|area)\\b|\\bluzes\\b");
    private static final Pattern VOLUME = Pattern.compile("\\bvolume\\b|\\bsom\\b");
    private static final Pattern SILENCIOSO = Pattern.compile("\\bsilencios[oa]\\b|\\bsilencio\\b|\\bmodo mudo\\b|\\bno mudo\\b");
    private static final Pattern VIBRAR = Pattern.compile("\\bvibr(?:ar|a|acao|atorio|ando)\\b");
    private static final Pattern NORMAL = Pattern.compile("\\b(?:modo |toque )?normal\\b|\\bcom som\\b");
    private static final Pattern NUMERO = Pattern.compile("\\b(\\d{1,3})\\s*(?:%|por cento|porcento)?");
    private static final Pattern MAXIMO = Pattern.compile("\\bmaxim[oa]\\b|\\bno talo\\b|\\bno ultimo\\b|\\btudo\\b|\\bcompleto\\b");
    private static final Pattern MINIMO = Pattern.compile("\\bminim[oa]\\b|\\bzero\\b");
    private static final Pattern METADE = Pattern.compile("\\bmetade\\b|\\bmeio\\b");
    private static final Pattern POUCO = Pattern.compile("\\bum pouco\\b|\\bpouquinho\\b|\\bum tiquinho\\b|\\bpouco\\b");
    private static final Pattern MUITO = Pattern.compile("\\bbastante\\b|\\bmuito\\b|\\bbem mais\\b");
    private static final Pattern MAIS_ALTO = Pattern.compile("\\bmais alto\\b|\\bmais forte\\b|\\bmais claro\\b|\\bmais clara\\b|\\bmais\\b");
    private static final Pattern MAIS_BAIXO = Pattern.compile("\\bmais baixo\\b|\\bmais fraco\\b|\\bmais escuro\\b|\\bmais escura\\b|\\bmenos\\b");
    private static final String[][] NUMEROS = {{"cem", "100"}, {"noventa", "90"}, {"oitenta", "80"}, {"setenta", "70"}, {"sessenta", "60"},
            {"cinquenta", "50"}, {"quarenta", "40"}, {"trinta", "30"}, {"vinte", "20"}, {"dez", "10"}};

    /** "toque": o volume da campainha; "musica": o de mídia (o padrão). */
    static String fluxo(String t) {
        if (Pattern.compile("\\b(?:alarme|despertador)\\b").matcher(t).find()) return "alarme";
        if (Pattern.compile("\\bnotificac\\w*\\b|\\bavisos?\\b").matcher(t).find()) return "notificacao";
        if (Pattern.compile("\\b(?:toque|campainha|ring|toque do celular|chamada recebida)\\b").matcher(t).find()) return "toque";
        if (Pattern.compile("\\b(?:ligacao|chamada|conversa)\\b").matcher(t).find()) return "chamada";
        return "musica";
    }

    /** Sem acento, minúsculo, sem pontuação, com a cortesia, a chamada e o "você pode" tirados. */
    static String nucleo(String fala) { return Router.semEducado(Texto.normalizar(fala == null ? "" : fala)); }

    /** O pedido de ajuste da fala, ou null se não for (o roteador segue normal). */
    public static List<Item> ler(String fala) {
        String q = nucleo(fala);
        if (q.isEmpty() || NEGADO.matcher(q).find()) return null;
        String[] partes = DIVISAO.split(q);
        List<Item> out = new ArrayList<>();
        for (String p : partes) {
            List<Item> its = lerParte(p.trim());
            if (its == null || its.isEmpty()) return null;  // uma parte que não é ajuste: não faz pela metade
            out.addAll(its);
        }
        return out.isEmpty() ? null : out;
    }

    private static int numero(String t) {
        for (String[] n : NUMEROS) t = t.replaceAll("\\b" + n[0] + "\\b", n[1]);
        Matcher m = NUMERO.matcher(t);
        if (m.find()) return Math.max(0, Math.min(100, Integer.parseInt(m.group(1))));
        if (MAXIMO.matcher(t).find()) return 100;
        if (MINIMO.matcher(t).find()) return 0;
        if (METADE.matcher(t).find()) return 50;
        return -1;
    }

    private static String grupo(String verbo) {
        if (Pattern.compile("^(?:" + VERBO_MAIS + ")$").matcher(verbo).find()) return "mais";
        if (Pattern.compile("^(?:" + VERBO_MENOS + ")$").matcher(verbo).find()) return "menos";
        if (Pattern.compile("^(?:silencia|silencie|silenciar)$").matcher(verbo).find()) return "silenciar";
        if (Pattern.compile("^(?:muta|mute|mutar)$").matcher(verbo).find()) return "mutar";
        if (Pattern.compile("^(?:" + VERBO_DESLIGAR + ")$").matcher(verbo).find()) return "desligar";
        boolean valor = Pattern.compile("^(?:" + VERBO_VALOR + ")$").matcher(verbo).find();
        boolean ligar = Pattern.compile("^(?:" + VERBO_LIGAR + ")$").matcher(verbo).find();
        return valor && ligar ? "por" : valor ? "valor" : ligar ? "ligar" : "";
    }

    /** Uma parte da fala ("desliga o wifi e o bluetooth", "volume no 50", "coloca no silencioso"). */
    static List<Item> lerParte(String t) {
        if (t.isEmpty() || OUTRO_PEDIDO.matcher(t).find()) return null;
        String verbo = "", resto = t;
        Matcher m = INICIO_VERBO.matcher(t);
        if (m.find()) { verbo = m.group(1); resto = m.group(2); }
        String g = verbo.isEmpty() ? "" : grupo(verbo);
        List<Item> out = new ArrayList<>();

        // volume e brilho: valor, mais ou menos
        boolean brilho = BRILHO.matcher(resto).find() || (LUZ.matcher(resto).find() && !LUZ_DE_CASA.matcher(resto).find()
                && (g.equals("mais") || g.equals("menos") || ((g.equals("valor") || g.equals("por") || g.isEmpty()) && numero(resto) >= 0)));
        boolean volume = VOLUME.matcher(resto).find();
        // sem verbo, só a frase curta começando pelo nome: "volume no 50", "brilho no máximo" ("o som tá mais alto" é conversa)
        if ((brilho || volume) && verbo.isEmpty() && !(BARE_NIVEL.matcher(t).find() && t.split("\\s+").length <= 7)) return null;
        if (brilho && !Pattern.compile("\\bbrilho (?:automatico|adaptavel|adaptativo)\\b").matcher(resto).find()) {
            Item i = nivel("brilho", g, resto, "");
            return i == null ? null : Arrays.asList(i);
        }
        if (volume && !SILENCIOSO.matcher(resto).find() && !VIBRAR.matcher(resto).find()) {
            if (g.equals("mutar") || g.equals("silenciar")) return Arrays.asList(new Item("volume", "valor", 0, fluxo(resto)));
            // "desliga o som"/"liga o som" fica com a mídia (pausar/tocar); "tira o som do celular" é o silencioso
            if (g.equals("desligar") && Pattern.compile("\\bdo (?:celular|telefone|toque)\\b").matcher(resto).find())
                return Arrays.asList(new Item("toque", "modo", 0, "silencioso"));
            Item i = nivel("volume", g, resto, fluxo(resto));
            return i == null ? null : Arrays.asList(i);
        }

        // modo do toque: silencioso, vibrar, normal
        if (g.equals("silenciar") || g.equals("mutar")) {
            if (resto.isEmpty() || resto.matches("^(?:o |a )?(?:celular|telefone|aparelho|tudo|toque)\\b.*")) return Arrays.asList(new Item("toque", "modo", 0, "silencioso"));
            return null;
        }
        boolean sil = SILENCIOSO.matcher(resto).find(), vib = VIBRAR.matcher(resto).find(), nor = NORMAL.matcher(resto).find();
        if (sil || vib || (nor && !g.isEmpty() && !g.equals("desligar"))) {
            // sem verbo, só o nome do modo ("modo silencioso", "no vibrar"); "o celular tá no silencioso?" é pergunta
            if (verbo.isEmpty() && !t.matches("^(?:(?:modo|no|celular no) )?(?:silencioso|silencio|vibrar|vibracao|normal)$")) return null;
            if (!(g.isEmpty() || g.equals("ligar") || g.equals("por") || g.equals("valor") || g.equals("desligar"))) return null;
            String modo = g.equals("desligar") ? "normal" : nor && !sil && !vib ? "normal" : vib && !sil ? "vibrar" : "silencioso";
            if (g.equals("desligar") && (vib || sil) && Pattern.compile("\\bpara o (?:silencioso|vibrar)\\b").matcher(resto).find()) modo = "normal";
            return Arrays.asList(new Item("toque", "modo", 0, modo));
        }

        // botões: liga/desliga X (e Y)
        String op = g.equals("desligar") ? "desligar" : (g.equals("ligar") || g.equals("por")) ? "ligar" : verbo.isEmpty() ? "ligar" : null;
        if (op == null) return null;
        // "coloca/bota" sozinho só para modo ("bota no modo avião"); "coloca o bluetooth" não diz ligar nem desligar
        if (g.equals("por") && !Pattern.compile("^(?:no |em |pra |para |o celular (?:no|em) )").matcher(resto).find()) return null;
        if (verbo.isEmpty() && !Pattern.compile("^(?:modo )").matcher(t).find()) return null;  // sem verbo só "modo avião", "modo escuro"...
        String r = resto;
        List<int[]> pos = new ArrayList<>();
        for (Object[] p : PADROES) {
            Matcher x = ((Pattern) p[1]).matcher(r);
            if (x.find()) {
                boolean jaTem = false;
                for (Item i : out) if (i.alvo.equals(p[0])) jaTem = true;
                if (!jaTem) { out.add(new Item((String) p[0], op, 0, "")); pos.add(new int[]{x.start()}); }
                // "brilho automático" já pegou o "brilho"; o resto dos padrões olha o texto sem ele
                r = r.substring(0, x.start()) + " " + r.substring(x.end());
            }
        }
        // "liga a luz" / "apaga a luz": a lanterna (a luz da tela vai pelo brilho, com valor)
        if (LUZ.matcher(r).find() && !LUZ_DE_CASA.matcher(r).find() && (g.equals("ligar") || g.equals("desligar"))) {
            out.add(new Item("lanterna", op, 0, "luz"));
            pos.add(new int[]{r.indexOf("luz")});
        }
        if (out.isEmpty()) return null;
        // ordem em que ele falou
        List<Item> ordem = new ArrayList<>(out);
        ordem.sort((a, b) -> Integer.compare(pos.get(out.indexOf(a))[0], pos.get(out.indexOf(b))[0]));
        // o que sobrou precisa ser só ligação entre os nomes ("o", "e", "a", "do celular"): senão é conversa
        r = r.replaceAll("\\b(?:que|porque|pq|pois|pra eu|para eu|pra mim|para mim|enquanto)\\b.*$", " ");  // "liga o bluetooth que eu vou conectar o fone"
        String sobra = r.replaceAll("\\bluz\\b", " ").replaceAll("\\b(?:o|a|os|as|e|de|do|da|no|na|em|pra|para|modo|meu|minha|celular|telefone|aparelho|agora|ja|tambem|ai|la|rapidinho|rapido|ligado|ligada|desligado|desligada|isso|esse|essa|por favor)\\b", " ").trim();
        if (verbo.isEmpty() ? !sobra.isEmpty() : sobra.split("\\s+").length > 3) return null;
        return ordem;
    }

    /** Volume ou brilho: "no 50", "no máximo", "aumenta um pouco", "mais alto". */
    private static Item nivel(String alvo, String g, String resto, String extra) {
        int n = numero(resto);
        int passo = POUCO.matcher(resto).find() ? 10 : MUITO.matcher(resto).find() ? 35 : 20;
        if (g.equals("mais")) return n >= 0 && Pattern.compile("\\b(?:pra|para|ate|no|na|em)\\s+\\d").matcher(resto).find()
                ? new Item(alvo, "valor", n, extra) : new Item(alvo, "mais", passo, extra);
        if (g.equals("menos")) return n >= 0 && Pattern.compile("\\b(?:pra|para|ate|no|na|em)\\s+\\d").matcher(resto).find()
                ? new Item(alvo, "valor", n, extra) : new Item(alvo, "menos", passo, extra);
        if (n >= 0 && (g.isEmpty() || g.equals("valor") || g.equals("por") || g.equals("ligar"))) return new Item(alvo, "valor", n, extra);
        if (g.isEmpty() || g.equals("valor") || g.equals("por")) {
            if (MAIS_BAIXO.matcher(resto).find()) return new Item(alvo, "menos", passo, extra);
            if (MAIS_ALTO.matcher(resto).find()) return new Item(alvo, "mais", passo, extra);
        }
        return null;
    }

    // ------------------------------------------------------------------ rota
    static Router.Rota rota(String fala) {
        List<Item> its = ler(fala);
        if (its == null) return null;
        if (its.size() == 1 && its.get(0).alvo.equals("wifi")) {
            Router.Rota r = new Router.Rota("acao:toggle_wifi");
            r.parametros.put("estado", its.get(0).op);
            return r;
        }
        Router.Rota r = new Router.Rota("acao:ajuste");
        StringBuilder b = new StringBuilder();
        for (Item i : its) b.append(b.length() == 0 ? "" : ";").append(i.codificar());
        r.parametros.put("itens", b.toString());
        return r;
    }

    static List<Item> itens(Map<String, String> par) {
        List<Item> out = new ArrayList<>();
        String s = par.get("itens");
        if (s == null || s.isEmpty()) return out;
        for (String p : s.split(";")) { Item i = Item.ler(p); if (i != null) out.add(i); }
        return out;
    }

    /** Com o celular bloqueado, este pedido passa antes pelo desbloqueio? */
    public static boolean precisaDesbloqueio(Router.Rota r) {
        if (r == null || !"acao:ajuste".equals(r.nome)) return false;
        for (Item i : itens(r.parametros)) if (SO_DESBLOQUEADO.contains(i.alvo)) return true;
        return false;
    }

    // ------------------------------------------------------------------ execução
    /** O que o executor precisa do celular (o Android em {@link AjustesAndroid}; os testes trocam por um falso). */
    public interface Sistema {
        /** Está ligado agora? null se não dá para saber. */
        Boolean ligado(String alvo);
        /** Liga ou desliga pela API do Android. false se não deu (sem permissão, sem API). */
        boolean api(String alvo, boolean ligar);
        /** Roda no shell (depuração sem fio ou Shizuku). null se não há shell ou o comando falhou. */
        String shell(String comando);
        /** Toca no botão da aba de configurações rápidas. -1 não achou, 0 já estava assim, 1 tocou. */
        int bloco(String[] nomes, boolean ligar);
        /** {atual, máximo} do volume; null se não deu. */
        int[] volume(String fluxo);
        boolean volume(String fluxo, int indice);
        /** {atual, máximo} do brilho; null se não deu. */
        int[] brilho();
        boolean brilho(int valor);
        /** "normal", "vibrar" ou "silencioso"; null se não deu. */
        String modoToque();
        boolean modoToque(String modo);
        void esperar(long ms);
        /** Pacote do app (para dar a ele o acesso ao não perturbe pelo shell). */
        default String pacote() { return "com.josias.jarvis"; }
    }

    static final String SEM_SHELL = "para isso preciso da depuração sem fio conectada (cartão Depuração sem fio na Configuração) ou do Shizuku";

    /** Executa todos e junta as respostas. {@code wifi}: liga/desliga o Wi-Fi (o {@link Ponte#toggleWifi}). */
    public static String executar(List<Item> itens, Sistema s, java.util.function.Function<Boolean, String> wifi) {
        List<String> rs = new ArrayList<>();
        for (Item i : itens) {
            String r;
            try { r = i.alvo.equals("wifi") ? wifi.apply("ligar".equals(i.op)) : executar(i, s); }
            catch (RuntimeException e) { r = "Não consegui mexer " + nomeCom(i) + ": " + e.getMessage() + "."; }
            rs.add(r);
        }
        if (rs.size() == 1) return rs.get(0);
        // "Pronto, Bluetooth desligado (confirmado). Pronto, Wi-Fi..." fica repetido: tira o "Pronto, " do meio
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < rs.size(); k++) {
            String r = rs.get(k).trim();
            if (k > 0 && r.startsWith("Pronto, ")) r = Character.toUpperCase(r.charAt(8)) + r.substring(9);
            b.append(k == 0 ? "" : " ").append(r);
        }
        return b.toString();
    }

    private static String nomeCom(Item i) {
        Alvo a = ALVOS.get(i.alvo);
        if (a != null) return "n" + a.artigo().trim() + " " + a.nome;
        return i.alvo.equals("volume") ? "no volume" : i.alvo.equals("brilho") ? "no brilho" : "no ajuste";
    }

    static String executar(Item i, Sistema s) {
        switch (i.alvo) {
            case "volume": return volume(i, s);
            case "brilho": return brilho(i, s);
            case "toque": return toque(i.extra, s);
            default: {
                Alvo a = ALVOS.get(i.alvo);
                if (a == null) return "Não sei mexer nisso ainda.";
                return alternar(a, "ligar".equals(i.op), s);
            }
        }
    }

    /** Espera o Android mostrar o estado novo (até ~4 s). */
    private static boolean confirma(Sistema s, String alvo, boolean ligar) {
        for (int k = 0; k < 8; k++) {
            if (Boolean.valueOf(ligar).equals(s.ligado(alvo))) return true;
            s.esperar(500);
        }
        return false;
    }

    static String alternar(Alvo a, boolean ligar, Sistema s) {
        String verbo = ligar ? "ligar" : "desligar";
        Boolean antes = s.ligado(a.id);
        if (antes != null && antes == ligar) return "Pronto, " + a.artigo() + a.nome + " já estava " + a.estado(ligar) + ".";
        boolean conhece = antes != null;
        // 1) API do Android
        if (s.api(a.id, ligar)) {
            if (!conhece || confirma(s, a.id, ligar)) return "Pronto, " + a.nome + " " + a.estado(ligar) + (conhece ? " (confirmado)." : ".");
        }
        // 2) shell (a depuração sem fio cai junto quando o avião desliga o Wi-Fi: o comando já foi entregue, confere pelo estado)
        boolean temShell = false;
        if (a.id.equals("nao_perturbe")) s.shell("cmd notification allow_dnd " + s.pacote());
        for (String cmd : ligar ? a.ligar : a.desligar) {
            String out = s.shell(cmd);
            if (out == null) { if (a.id.equals("aviao") && confirma(s, a.id, ligar)) return "Pronto, " + a.nome + " " + a.estado(ligar) + " (confirmado)."; continue; }
            temShell = true;
            if (!conhece) return "Pronto, mandei " + verbo + " " + a.artigo() + a.nome + ".";
            if (confirma(s, a.id, ligar)) return "Pronto, " + a.nome + " " + a.estado(ligar) + " (confirmado).";
        }
        // 3) o botão da aba de configurações rápidas (último recurso)
        int r = a.bloco.length == 0 ? -1 : s.bloco(a.bloco, ligar);
        if (r == 0) return "Pronto, " + a.artigo() + a.nome + " já estava " + a.estado(ligar) + ".";
        if (r == 1) {
            if (!conhece) return "Pronto, toquei em " + a.nome + " na aba de configurações rápidas.";
            if (confirma(s, a.id, ligar)) return "Pronto, " + a.nome + " " + a.estado(ligar) + " (confirmado).";
            return "Toquei em " + a.nome + " na aba, mas " + a.artigo() + a.nome + " continua " + a.estado(!ligar) + ".";
        }
        if (temShell && conhece) return "Não consegui " + verbo + " " + a.artigo() + a.nome + ": mandei o comando, mas continua " + a.estado(!ligar) + ".";
        return "Não consegui " + verbo + " " + a.artigo() + a.nome + ": " + (temShell ? "o Android recusou o comando" : SEM_SHELL)
                + (a.bloco.length == 0 ? "" : ", e não achei o botão na aba de configurações rápidas") + ".";
    }

    static String nomeFluxo(String f) {
        switch (f) {
            case "toque": return "volume do toque";
            case "alarme": return "volume do alarme";
            case "notificacao": return "volume das notificações";
            case "chamada": return "volume da ligação";
            default: return "volume";
        }
    }

    static int pct(int atual, int max) { return max <= 0 ? 0 : Math.round(100f * atual / max); }

    static String volume(Item i, Sistema s) {
        int[] v = s.volume(i.extra);
        if (v == null || v[1] <= 0) return "Não consegui ler o " + nomeFluxo(i.extra) + ".";
        int alvo;
        if (i.op.equals("valor")) alvo = Math.round(i.valor * v[1] / 100f);
        else {
            int passo = Math.max(1, Math.round(i.valor * v[1] / 100f));
            alvo = v[0] + (i.op.equals("mais") ? passo : -passo);
        }
        alvo = Math.max(0, Math.min(v[1], alvo));
        String nome = nomeFluxo(i.extra);
        if (alvo == v[0]) return "Pronto, o " + nome + " já está em " + pct(alvo, v[1]) + "%.";
        if (!s.volume(i.extra, alvo)) {
            int[] stream = {3, 2, 4, 5, 0};
            String[] nomes = {"musica", "toque", "alarme", "notificacao", "chamada"};
            int n = Arrays.asList(nomes).indexOf(i.extra);
            if (s.shell("cmd media_session volume --stream " + stream[Math.max(0, n)] + " --set " + alvo) == null)
                return "Não consegui mudar o " + nome + ".";
        }
        int[] depois = s.volume(i.extra);
        if (depois != null && depois[0] == alvo) return "Pronto, " + nome + " em " + pct(alvo, v[1]) + "% (confirmado).";
        return "Pronto, " + nome + " em " + pct(alvo, v[1]) + "%.";
    }

    /** O brilho que a barra mostra não é linear: 50% na barra é bem menos que metade do valor. Aproximação da curva do Android. */
    static int brilhoDoPct(int pct, int max) {
        if (pct <= 0) return 1;
        return Math.max(1, Math.min(max, (int) Math.round(max * Math.pow(pct / 100.0, 2.2))));
    }

    static int pctDoBrilho(int valor, int max) {
        if (max <= 0) return 0;
        return (int) Math.round(100 * Math.pow(Math.max(0, Math.min(max, valor)) / (double) max, 1 / 2.2));
    }

    static String brilho(Item i, Sistema s) {
        int[] b = s.brilho();
        if (b == null || b[1] <= 0) return "Não consegui ler o brilho.";
        int atualPct = pctDoBrilho(b[0], b[1]);
        int pctAlvo = i.op.equals("valor") ? i.valor : atualPct + (i.op.equals("mais") ? i.valor : -i.valor);
        pctAlvo = Math.max(1, Math.min(100, pctAlvo));
        int valor = brilhoDoPct(pctAlvo, b[1]);
        // brilho automático ligado brigaria com o valor: desliga antes
        if (Boolean.TRUE.equals(s.ligado("brilho_auto")) && !s.api("brilho_auto", false))
            s.shell("settings put system screen_brightness_mode 0");
        if (!s.brilho(valor) && s.shell("settings put system screen_brightness " + valor) == null)
            return "Não consegui mudar o brilho: " + SEM_SHELL + ".";
        return "Pronto, brilho em " + pctAlvo + "%.";
    }

    static String nomeModo(String m) { return m.equals("vibrar") ? "no vibrar" : m.equals("silencioso") ? "no silencioso" : "com som normal"; }

    static String toque(String modo, Sistema s) {
        String antes = s.modoToque();
        if (modo.equals(antes)) return "Pronto, o celular já estava " + nomeModo(modo) + ".";
        // o silencioso mexe no não perturbe: sem o acesso, o Android recusa; o shell dá o acesso e ela tenta de novo
        boolean ok = s.modoToque(modo);
        if (!ok && s.shell("cmd notification allow_dnd " + s.pacote()) != null) ok = s.modoToque(modo);
        if (ok) {
            for (int k = 0; k < 4; k++) { if (modo.equals(s.modoToque())) return "Pronto, celular " + nomeModo(modo) + " (confirmado)."; s.esperar(400); }
        }
        // a aba: "Silencioso" e "Vibrar" são botões de liga/desliga
        int r;
        if (modo.equals("normal")) {
            r = s.bloco(new String[]{"Silencioso", "Modo silencioso"}, false);
            if ("vibrar".equals(antes) || r < 0) r = Math.max(r, s.bloco(new String[]{"Vibrar", "Vibração"}, false));
        } else r = s.bloco(modo.equals("vibrar") ? new String[]{"Vibrar", "Vibração"} : new String[]{"Silencioso", "Modo silencioso"}, true);
        if (r >= 0) {
            for (int k = 0; k < 4; k++) { if (modo.equals(s.modoToque())) return "Pronto, celular " + nomeModo(modo) + " (confirmado)."; s.esperar(400); }
            if (r == 1 && s.modoToque() == null) return "Pronto, toquei no botão da aba para deixar " + nomeModo(modo) + ".";
        }
        return "Não consegui deixar o celular " + nomeModo(modo) + ".";
    }
}
