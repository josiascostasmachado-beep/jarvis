package com.josias.jarvis.cerebro;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * O que o Jorge quer abrir: um app instalado ou um site (num navegador escolhido ou no padrão).
 * Sem Android aqui dentro, para dar para testar fora do celular (TesteAbertura).
 *
 * "abre o YouTube Music no Brave" = site music.youtube.com no Brave; "abre o YouTube Music" = o app;
 * "abre o site do g1", "abre g1.globo.com", "abre o youtube ponto com" = site no navegador padrão.
 */
public final class Abertura {
    private Abertura() { }

    /** Um app com ícone no lançador. */
    public static final class App {
        public final String rotulo, pacote;
        public App(String rotulo, String pacote) { this.rotulo = rotulo; this.pacote = pacote; }
        @Override public String toString() { return rotulo + " (" + pacote + ")"; }
    }

    /** O pedido já entendido. */
    public static final class Pedido {
        public final boolean site;
        /** App: o nome falado. Site: o nome falado (ou o domínio). */
        public final String nome;
        /** Só para site: o endereço https a abrir. */
        public final String url;
        /** Só para site: o navegador falado ("brave", "chrome"...) ou "" para o padrão. */
        public final String navegador;
        Pedido(boolean site, String nome, String url, String navegador) {
            this.site = site; this.nome = nome; this.url = url; this.navegador = navegador;
        }
        @Override public String toString() { return site ? "site " + url + (navegador.isEmpty() ? "" : " no " + navegador) : "app " + nome; }
    }

    /** Navegadores pelo nome falado (já normalizado) e o pacote mais comum de cada um. */
    public static final Map<String, String> NAVEGADORES = new LinkedHashMap<>();
    static {
        NAVEGADORES.put("brave", "com.brave.browser");
        NAVEGADORES.put("google chrome", "com.android.chrome");
        NAVEGADORES.put("chrome", "com.android.chrome");
        NAVEGADORES.put("firefox", "org.mozilla.firefox");
        NAVEGADORES.put("opera", "com.opera.browser");
        NAVEGADORES.put("microsoft edge", "com.microsoft.emmx");
        NAVEGADORES.put("edge", "com.microsoft.emmx");
        NAVEGADORES.put("samsung internet", "com.sec.android.app.sbrowser");
        NAVEGADORES.put("duckduckgo", "com.duckduckgo.mobile.android");
        NAVEGADORES.put("vivaldi", "com.vivaldi.browser");
        NAVEGADORES.put("mi browser", "com.mi.globalbrowser");
    }

    /** Sites conhecidos pelo nome falado (normalizado). */
    public static final Map<String, String> SITES = new LinkedHashMap<>();
    static {
        SITES.put("youtube music", "https://music.youtube.com");
        SITES.put("youtube", "https://www.youtube.com");
        SITES.put("gmail", "https://mail.google.com");
        SITES.put("google", "https://www.google.com");
        SITES.put("google drive", "https://drive.google.com");
        SITES.put("drive", "https://drive.google.com");
        SITES.put("google maps", "https://maps.google.com");
        SITES.put("maps", "https://maps.google.com");
        SITES.put("whatsapp", "https://web.whatsapp.com");
        SITES.put("whatsapp web", "https://web.whatsapp.com");
        SITES.put("instagram", "https://www.instagram.com");
        SITES.put("facebook", "https://www.facebook.com");
        SITES.put("mercado livre", "https://www.mercadolivre.com.br");
        SITES.put("shopee", "https://shopee.com.br");
        SITES.put("amazon", "https://www.amazon.com.br");
        SITES.put("netflix", "https://www.netflix.com");
        SITES.put("spotify", "https://open.spotify.com");
        SITES.put("chatgpt", "https://chatgpt.com");
        SITES.put("claude", "https://claude.ai");
        SITES.put("tiktok", "https://www.tiktok.com");
        SITES.put("twitter", "https://x.com");
        SITES.put("github", "https://github.com");
        SITES.put("linkedin", "https://www.linkedin.com");
        SITES.put("outlook", "https://outlook.live.com");
        SITES.put("bling", "https://www.bling.com.br");
        SITES.put("g1", "https://g1.globo.com");
        SITES.put("uol", "https://www.uol.com.br");
        SITES.put("wikipedia", "https://pt.wikipedia.org");
    }

    private static final String NOMES_NAVEGADOR;
    static {
        StringBuilder sb = new StringBuilder();
        for (String n : NAVEGADORES.keySet()) sb.append(sb.length() == 0 ? "" : "|").append(Pattern.quote(n));
        NOMES_NAVEGADOR = sb.toString();
    }

    private static final String LIGA = "(?:dentro do|dentro da|dentro de|no|na|pelo|pela|com o|com a|usando o|usando a|em)";
    /** "<coisa> no brave", "<coisa> no navegador", "<coisa> no navegador brave". */
    private static final Pattern NAVEGADOR_NO_FIM = Pattern.compile(
            "^(.+?)\\s+" + LIGA + "\\s+(?:(?:o |a )?navegador(?:\\s+(?:do |da )?(" + NOMES_NAVEGADOR + "))?|(?:app (?:do |da )?)?(" + NOMES_NAVEGADOR + "))$");
    /** "no brave o youtube music", "no navegador o g1". */
    private static final Pattern NAVEGADOR_NO_INICIO = Pattern.compile(
            "^" + LIGA + "\\s+(?:(?:o |a )?navegador(?:\\s+(" + NOMES_NAVEGADOR + "))?|(" + NOMES_NAVEGADOR + "))\\s+(?:o |a )?(.+)$");
    /** "brave e o youtube music", "brave e entra no youtube music dentro dele": abrir o navegador e um site nele. Outro verbo
     *  depois do "e" ("brave e procura furadeira") não é site: é o agente de tela. */
    private static final Pattern NAVEGADOR_E_SITE = Pattern.compile(
            "^(?:(?:o |a )?navegador(?:\\s+(" + NOMES_NAVEGADOR + "))?|(" + NOMES_NAVEGADOR + "))\\s+e\\s+(?:depois\\s+|entao\\s+|ai\\s+|la\\s+)?"
            + "(?:(?:abre|abra|abrir|abri|entra|entre|entrar|vai|va|acessa|acesse|acessar|carrega|carregue)\\s+)?(?:no |na |em |para o |para a |pro |pra |o |a )?"
            + "(?!(?:me\\s+)?(?:procura|procure|pesquisa|pesquise|busca|busque|le|leia|mostra|mostre|toca|toque|clica|clique|digita|digite|escreve|escreva|manda|mande|ve|veja|olha|olhe|faz|faca|coloca|ponha|baixa|baixe|fecha|feche)\\b)"
            + "(.+?)(?:\\s+" + LIGA + "\\s+(?:o |a )?(?:navegador|ele|" + NOMES_NAVEGADOR + "))?(?:\\s+(?:nele|dentro dele))?$");
    /** "site do g1", "pagina da shopee", "a versao web do whatsapp". */
    private static final Pattern PALAVRA_SITE = Pattern.compile(
            "^(?:o |a )?(?:site|pagina|pagina web|endereco|versao web|versao do site)\\s+(?:do |da |de |dos |das |o |a )?(.+)$");
    /** "youtube site", "whatsapp web", "g1 online". */
    private static final Pattern SITE_NO_FIM = Pattern.compile("^(.+?)\\s+(?:site|web|online)$");
    /** Um domínio dito ou digitado: "g1.globo.com", "music.youtube.com/explore". */
    private static final Pattern DOMINIO = Pattern.compile(
            "^(?:https?://)?((?:[a-z0-9-]+\\.)+(?:com|br|org|net|io|ai|app|dev|gov|edu|me|tv|co|info|xyz|site|online|store|shop)(?:\\.br)?)(/\\S*)?$");
    private static final Pattern ARTIGO = Pattern.compile("^(?:o|a|os|as|um|uma)\\s+");

    /** Entende o que vem depois de "abre". Nunca devolve null (no pior caso, é um app com esse nome). */
    public static Pedido interpretar(String falado) {
        String bruto = falado == null ? "" : Texto.semAcento(falado).trim();
        String t = Texto.normalizar(falado == null ? "" : falado);
        t = ARTIGO.matcher(t).replaceAll("");

        // 1) navegador nomeado: é site, mesmo que exista um app com esse nome
        String navegador = null, coisa = null;
        Matcher m = NAVEGADOR_E_SITE.matcher(t);
        if (m.find()) {  // antes do "no fim": em "brave e o youtube music dentro do brave" o navegador vem dos dois lados
            coisa = m.group(3);
            navegador = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : "";
            bruto = dominioNoMeio(bruto);
        } else if ((m = NAVEGADOR_NO_FIM.matcher(t)).find()) {
            coisa = m.group(1);
            navegador = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : "";
            bruto = cortarFimBruto(bruto);
        } else if ((m = NAVEGADOR_NO_INICIO.matcher(t)).find()) {
            coisa = m.group(3);
            navegador = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : "";
            bruto = null;
        }
        if (navegador != null) {
            coisa = ARTIGO.matcher(coisa).replaceAll("");
            Matcher ps = PALAVRA_SITE.matcher(coisa);
            if (ps.find()) coisa = ps.group(1);
            return new Pedido(true, coisa, url(coisa, bruto), navegador);
        }

        // "abre o navegador", "abre a internet": o navegador padrão na página do Google
        if (t.matches("(?:navegador|internet|browser)")) return new Pedido(true, t, SITES.get("google"), "");

        // 2) domínio ("g1.globo.com", "youtube ponto com")
        String dom = dominio(bruto, t);
        if (dom != null) return new Pedido(true, dom.replaceFirst("^https://", ""), dom, "");

        // 3) "site do ...", "... web"
        m = PALAVRA_SITE.matcher(t);
        if (m.find()) { String c = ARTIGO.matcher(m.group(1)).replaceAll(""); return new Pedido(true, c, url(c, null), ""); }
        m = SITE_NO_FIM.matcher(t);
        if (m.find() && (SITES.containsKey(t) || SITES.containsKey(m.group(1)) || !t.endsWith(" online"))) {
            String c = SITES.containsKey(t) ? t : m.group(1);
            return new Pedido(true, c, url(c, null), "");
        }

        // 4) app
        return new Pedido(false, t, null, "");
    }

    /** Tira o "no brave" do fim do texto cru, para achar um domínio dito junto ("g1.globo.com no brave"). */
    private static String cortarFimBruto(String bruto) {
        // corta palavra a palavra até sobrar algo que pareça um domínio, ou desiste
        String b = bruto;
        for (int k = 0; k < 4 && b.contains(" "); k++) {
            b = b.substring(0, b.lastIndexOf(' ')).trim();
            String ultimo = b.contains(" ") ? b.substring(b.lastIndexOf(' ') + 1) : b;
            if (DOMINIO.matcher(ultimo.replaceAll("[,!?]+$", "")).find()) return ultimo;
        }
        return null;
    }

    /** Um domínio dito no meio da frase ("brave e entra no g1.globo.com"), ou null. */
    private static String dominioNoMeio(String bruto) {
        if (bruto == null) return null;
        for (String w : bruto.split("\\s+")) {
            String x = w.replaceAll("[,!?]+$", "").replaceAll("\\.$", "");
            if (DOMINIO.matcher(x).find()) return x;
        }
        return null;
    }

    /** O que vem depois de "abre" é um navegador e um site nele ("o Brave e o YouTube Music")? */
    public static boolean navegadorESite(String falado) {
        String t = ARTIGO.matcher(Texto.normalizar(falado == null ? "" : falado)).replaceAll("");
        return NAVEGADOR_E_SITE.matcher(t).find();
    }

    /** "https://dominio/caminho" se o texto for um domínio; senão null. */
    static String dominio(String bruto, String normalizado) {
        if (bruto != null) {
            String b = bruto.replaceAll("^(?:o|a)\\s+", "").replaceAll("[,!?]+$", "").replaceAll("\\.$", "");
            Matcher m = DOMINIO.matcher(b);
            if (m.find()) return "https://" + m.group(1) + (m.group(2) == null ? "" : m.group(2));
        }
        // falado: "youtube ponto com", "g1 ponto globo ponto com"
        if (normalizado != null && normalizado.contains(" ponto ")) {
            String d = normalizado.replace(" ponto ", ".").replace(" ", "");
            Matcher m = DOMINIO.matcher(d);
            if (m.find()) return "https://" + m.group(1) + (m.group(2) == null ? "" : m.group(2));
        }
        return null;
    }

    /** Endereço do site: domínio dito, site conhecido, ou uma busca no Google pelo nome. */
    static String url(String coisa, String bruto) {
        String d = dominio(bruto, coisa);
        if (d != null) return d;
        String c = coisa.trim();
        if (SITES.containsKey(c)) return SITES.get(c);
        String semWeb = c.replaceAll("\\s+(?:site|web|online)$", "");
        if (SITES.containsKey(semWeb)) return SITES.get(semWeb);
        return "https://www.google.com/search?q=" + URLEncoder.encode(c, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ achar o app pelo nome

    /** Nota de 0 a 100 para o quanto {@code rotulo}/{@code pacote} combina com o nome falado {@code alvo} (normalizados). */
    static int nota(String alvo, String rotulo, String pacote) {
        if (alvo.isEmpty() || rotulo.isEmpty()) return 0;
        if (rotulo.equals(alvo)) return 100;
        String a0 = alvo.replace(" ", ""), r0 = rotulo.replace(" ", "");
        if (r0.equals(a0)) return 95;
        int dist = distancia(a0, r0);
        if (a0.length() >= 5 && dist <= Math.max(1, a0.length() / 6)) return 90 - dist;   // erro do reconhecimento de voz
        if (alvo.length() >= 3 && rotulo.startsWith(alvo + " ")) return 80;                 // "mercado" -> "Mercado Livre"
        if (alvo.length() >= 3 && rotulo.contains(" " + alvo)) return 72;                   // "home" -> "Xiaomi Home"
        if (todasAsPalavras(alvo, rotulo)) return 70;                                        // "mi home" -> "Mi Home Xiaomi"
        if (a0.length() >= 4 && r0.startsWith(a0)) return 68;                               // "whats" -> "WhatsApp"
        if (pacote != null && a0.length() >= 4) {                                            // "brave" -> com.brave.browser
            for (String parte : pacote.toLowerCase().split("\\.")) {
                if (parte.equals(a0)) return 66;
            }
        }
        return 0;
    }

    private static boolean todasAsPalavras(String alvo, String rotulo) {
        String[] pa = alvo.split(" ");
        if (pa.length < 2) return false;
        java.util.Set<String> pr = new java.util.HashSet<>(java.util.Arrays.asList(rotulo.split(" ")));
        for (String p : pa) if (!pr.contains(p)) return false;
        return true;
    }

    /** Distância de edição (Levenshtein). */
    static int distancia(String a, String b) {
        int[] ant = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) ant[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int custo = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, ant[j] + 1), ant[j - 1] + custo);
            }
            int[] tmp = ant; ant = cur; cur = tmp;
        }
        return ant[b.length()];
    }

    /** Nota mínima para abrir sem perguntar. */
    public static final int MINIMO = 66;

    /** O app instalado que mais combina com o nome falado, ou null. Empate: o de nome mais curto. */
    public static App melhorApp(String falado, List<App> apps) {
        String alvo = ARTIGO.matcher(Texto.normalizar(falado == null ? "" : falado)).replaceAll("");
        App melhor = null;
        int notaMelhor = 0;
        for (App app : apps) {
            int n = nota(alvo, Texto.normalizar(app.rotulo), app.pacote);
            if (n > notaMelhor || (n == notaMelhor && n > 0 && melhor != null && app.rotulo.length() < melhor.rotulo.length())) {
                melhor = app; notaMelhor = n;
            }
        }
        return notaMelhor >= MINIMO ? melhor : null;
    }

    /** O app instalado deste pacote, ou null. */
    public static App porPacote(String pacote, List<App> apps) {
        for (App a : apps) if (a.pacote.equals(pacote)) return a;
        return null;
    }

    /** Navegador instalado para o nome falado ("" = padrão, devolve null). Pacote conhecido primeiro, depois pelo nome. */
    public static App navegador(String falado, List<App> apps) {
        if (falado == null || falado.isEmpty()) return null;
        String p = NAVEGADORES.get(falado);
        App a = p == null ? null : porPacote(p, apps);
        if (a != null) return a;
        if ("chrome".equals(falado) || "google chrome".equals(falado)) {
            if ((a = porPacote("com.chrome.beta", apps)) != null) return a;
        }
        return melhorApp(falado, apps);
    }

    /** Nome bonito do navegador para a fala ("Brave", "Chrome"). */
    public static String nomeNavegador(String falado) {
        if (falado == null || falado.isEmpty()) return "navegador padrão";
        StringBuilder sb = new StringBuilder();
        for (String p : falado.split(" ")) {
            if (p.isEmpty()) continue;
            sb.append(sb.length() == 0 ? "" : " ").append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString().replace("Duckduckgo", "DuckDuckGo");
    }
}
