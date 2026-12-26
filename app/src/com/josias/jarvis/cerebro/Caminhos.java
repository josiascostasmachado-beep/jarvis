package com.josias.jarvis.cerebro;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Caminhos aprendidos pelo agente de tela: quando um pedido dá certo, a Safira guarda os passos que levaram ao acerto
 * (sem as voltas erradas) e, no mesmo pedido da próxima vez, repete esses passos direto, sem perguntar ao modelo a
 * cada tela. Se um passo guardado não aparece na tela, ela volta a explorar com o modelo, usando o caminho como guia,
 * e guarda o caminho novo quando der certo.
 *
 * Correções: se um pedido não deu certo e, nos minutos seguintes, o Jorge vai ensinando ("toca no Brave", "digita
 * music.youtube.com", outro pedido do agente), esses passos entram na mesma tentativa; quando ela der certo (ou ele
 * disser "deu certo" / "aprende isso"), o caminho inteiro fica guardado no pedido original.
 *
 * Privacidade: nunca guarda senha nem o conteúdo de um campo preenchido. O texto digitado só fica guardado quando é
 * um endereço de site; quando é parte do próprio pedido ("procura furadeira") vira uma lacuna que o pedido novo
 * preenche ("procura parafuso"). Qualquer outro texto (uma mensagem) não é guardado: nesse passo o modelo decide.
 * Fica cifrado (o mesmo cofre das lembranças) em memory/caminhos.bin.
 */
public final class Caminhos {
    private Caminhos() { }
    static final String TAG = "JarvisBolha";
    static final String ARQUIVO = "caminhos.bin";
    static final int MAX_CAMINHOS = 80;
    static final int MAX_PASSOS = 30;
    /** Correções valem por tanto tempo depois do último passo da tentativa. */
    static final long JANELA_CORRECAO_MS = 5 * 60_000L;
    /** Um caminho que falhou tantas vezes seguidas é esquecido. */
    static final int FALHAS_MAX = 2;
    static final double PARECIDO_MIN = 0.75;
    static final String LACUNA = "\u0001";

    // ------------------------------------------------------------------ passos
    public static final class Passo {
        public String acao = "";      // abrir_app, tocar, segurar, digitar, enter, rolar, voltar, inicio, livre
        public String texto = "";     // tocar/segurar: rótulo do item; digitar: rótulo do campo vazio
        public String tipo = "";      // tipo do nó (botao, campo, texto, interruptor)
        public String app = "";       // abrir_app
        public String direcao = "";   // rolar
        public String digitado = "";  // digitar: só endereço de site
        public boolean lacuna;        // digitar: o texto vem do pedido
        public boolean substituir;
        public int xm = -1, ym = -1;  // posição na tela, 0 a 1000 (desempate)

        JSONObject json() {
            JSONObject o = new JSONObject();
            try {
                o.put("a", acao);
                if (!texto.isEmpty()) o.put("t", texto);
                if (!tipo.isEmpty()) o.put("k", tipo);
                if (!app.isEmpty()) o.put("app", app);
                if (!direcao.isEmpty()) o.put("d", direcao);
                if (!digitado.isEmpty()) o.put("dig", digitado);
                if (lacuna) o.put("lac", true);
                if (substituir) o.put("sub", true);
                if (xm >= 0) { o.put("x", xm); o.put("y", ym); }
            } catch (Exception e) { /* não acontece */ }
            return o;
        }

        static Passo de(JSONObject o) {
            Passo p = new Passo();
            p.acao = o.optString("a", ""); p.texto = o.optString("t", ""); p.tipo = o.optString("k", "");
            p.app = o.optString("app", ""); p.direcao = o.optString("d", ""); p.digitado = o.optString("dig", "");
            p.lacuna = o.optBoolean("lac", false); p.substituir = o.optBoolean("sub", false);
            p.xm = o.optInt("x", -1); p.ym = o.optInt("y", -1);
            return p;
        }

        /** Para o prompt e para o histórico: "tocar em "Pesquisar"". */
        public String descrever() {
            switch (acao) {
                case Acao.ABRIR_APP: return "abrir o app " + app;
                case Acao.TOCAR: return texto.isEmpty() ? "tocar no campo de texto" : "tocar em \"" + texto + "\"";
                case Acao.SEGURAR: return "segurar \"" + texto + "\"";
                case Acao.DIGITAR: return (substituir ? "reescrever " : "digitar ") + (lacuna ? "o que o pedido diz" : !digitado.isEmpty() ? "\"" + digitado + "\"" : "o texto")
                        + (texto.isEmpty() ? "" : " no campo \"" + texto + "\"");
                case Acao.ENTER: return "apertar enter";
                case Acao.ROLAR: return "rolar para " + direcao;
                case Acao.VOLTAR: return "voltar";
                case Acao.INICIO: return "ir para a tela inicial";
                default: return "um passo que o modelo decidiu olhando a tela";
            }
        }
    }

    public static final class Caminho {
        public String pedido = "";
        /** O pedido limpo com {@link #LACUNA} no lugar do texto digitado ("procura \u0001 no mercado livre"); "" se não tem lacuna. */
        String molde = "";
        /** O texto da lacuna na vez que deu certo (para um pedido dito de outro jeito com o mesmo texto). */
        String valorLacuna = "";
        String pacoteInicial = "";
        public final List<Passo> passos = new ArrayList<>();
        public int usos;
        int falhas;
        long quando;

        JSONObject json() {
            JSONObject o = new JSONObject();
            try {
                o.put("pedido", pedido).put("molde", molde).put("lac", valorLacuna).put("ini", pacoteInicial)
                        .put("usos", usos).put("falhas", falhas).put("quando", quando);
                JSONArray a = new JSONArray();
                for (Passo p : passos) a.put(p.json());
                o.put("passos", a);
            } catch (Exception e) { /* não acontece */ }
            return o;
        }

        static Caminho de(JSONObject o) {
            Caminho c = new Caminho();
            c.pedido = o.optString("pedido", ""); c.molde = o.optString("molde", ""); c.valorLacuna = o.optString("lac", "");
            c.pacoteInicial = o.optString("ini", ""); c.usos = o.optInt("usos", 0); c.falhas = o.optInt("falhas", 0);
            c.quando = o.optLong("quando", 0);
            JSONArray a = o.optJSONArray("passos");
            if (a != null) for (int i = 0; i < a.length(); i++) { JSONObject p = a.optJSONObject(i); if (p != null) c.passos.add(Passo.de(p)); }
            return c;
        }

        /** Para o prompt do modelo: os passos numerados. */
        public String roteiro() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < passos.size(); i++) sb.append(i + 1).append(". ").append(passos.get(i).descrever()).append('\n');
            return sb.toString();
        }
    }

    /** Um caminho achado para um pedido, com o texto da lacuna já preenchido (null se não deu para saber). */
    public static final class Achado {
        public final Caminho caminho;
        public final String lacuna;
        Achado(Caminho c, String lacuna) { this.caminho = c; this.lacuna = lacuna; }
    }

    // ------------------------------------------------------------------ tentativa (o que está sendo feito agora)
    /** Os passos de um pedido em andamento, com as correções que vierem depois. */
    public static final class Tentativa {
        public final String pedido;
        public final String pacoteInicial;
        final List<Passo> passos = new ArrayList<>();
        final List<Integer> telas = new ArrayList<>();
        /** O texto digitado que é parte do pedido (vira a lacuna). */
        String valorLacuna = "";
        long ultimo;
        /** Guia usado nesta tentativa (para contar acerto ou falha). */
        Caminho guia;
        boolean guiaFalhou;

        Tentativa(String pedido, String pacoteInicial, long agora) { this.pedido = pedido; this.pacoteInicial = pacoteInicial == null ? "" : pacoteInicial; this.ultimo = agora; }

        /**
         * Anota um passo feito, a partir da tela {@code telaAntes} (hash do resumo; 0 = desconhecida). Se o passo sai de
         * uma tela que já apareceu antes nesta tentativa, o que foi feito depois dela era volta errada e sai do caminho.
         */
        synchronized void anotar(int telaAntes, Passo p, long agora) {
            if (p == null) return;
            ultimo = agora;
            if (telaAntes != 0) {
                int i = telas.indexOf(telaAntes);
                if (i >= 0) while (passos.size() > i) { passos.remove(passos.size() - 1); telas.remove(telas.size() - 1); }
            }
            passos.add(p); telas.add(telaAntes);
            while (passos.size() > MAX_PASSOS) { passos.remove(0); telas.remove(0); }
        }

        public synchronized int tamanho() { return passos.size(); }
        synchronized List<Passo> copia() { return new ArrayList<>(passos); }
    }

    private static Tentativa aberta;

    /**
     * Começa (ou continua) a tentativa de um pedido do agente. Continua a aberta quando ela não deu certo há pouco e o
     * pedido novo parece uma correção dela (não é o mesmo pedido repetido e não fala de outro app).
     */
    public static synchronized Tentativa comecar(String pedido, String pacoteInicial, long agora) {
        Tentativa t = aberta;
        if (t != null && temOnde() && agora - t.ultimo <= JANELA_CORRECAO_MS && !parecidos(t.pedido, pedido) && !outroApp(t.pedido, pedido)) {
            t.ultimo = agora;
            return t;
        }
        aberta = new Tentativa(pedido, pacoteInicial, agora);
        return aberta;
    }

    /** A tentativa aberta, se ainda estiver na janela de correção. */
    public static synchronized Tentativa aberta(long agora) {
        if (aberta != null && agora - aberta.ultimo > JANELA_CORRECAO_MS) aberta = null;
        return aberta;
    }

    /** Fecha a tentativa sem guardar (pedido novo não relacionado, ou o Jorge mandou esquecer). */
    public static synchronized void fechar() { aberta = null; }

    /** Um comando de tela por voz ("toca em Pesquisar", "digita ...") dito enquanto uma tentativa está aberta: é correção. */
    public static void anotarCorrecao(int telaAntes, Passo p, long agora) {
        Tentativa t = aberta(agora);
        if (t != null && p != null) t.anotar(telaAntes, p, agora);
    }

    /**
     * Deu certo: guarda o caminho da tentativa no pedido original (e no pedido que fechou a tentativa, se for outro).
     * Devolve quantos passos ficaram guardados (0 = nada a guardar).
     */
    public static synchronized int acertou(Tentativa t, String pedidoAtual, long agora) {
        if (t == null) return 0;
        if (aberta == t) aberta = null;
        List<Passo> ps = t.copia();
        if (ps.isEmpty()) return 0;
        // o guia foi seguido até o fim, sem desviar: só conta mais um uso
        if (t.guia != null && !t.guiaFalhou && ps.size() == t.guia.passos.size()) {
            Lista l = carregar();
            Caminho c = l.achar(t.guia.pedido);
            if (c != null) { c.usos++; c.falhas = 0; c.quando = agora; guardar(l); return 0; }
        }
        Lista l = carregar();
        l.por(novo(t.pedido, t.pacoteInicial, ps, t.valorLacuna, agora));
        if (pedidoAtual != null && !limpo(pedidoAtual).equals(limpo(t.pedido)) && !parecidos(pedidoAtual, t.pedido))
            l.por(novo(pedidoAtual, t.pacoteInicial, ps, t.valorLacuna, agora));
        return guardar(l) ? ps.size() : 0;
    }

    /** Não deu certo seguindo um caminho guardado: conta a falha (duas seguidas e ele é esquecido). A tentativa fica aberta para correções. */
    public static synchronized void falhou(Tentativa t, long agora) {
        if (t == null) return;
        t.ultimo = agora;
        if (t.guia == null) return;
        Lista l = carregar();
        Caminho c = l.achar(t.guia.pedido);
        if (c == null) return;
        if (++c.falhas >= FALHAS_MAX) l.itens.remove(c);
        guardar(l);
        t.guia = null;
    }

    static Caminho novo(String pedido, String pacoteInicial, List<Passo> passos, String valorLacuna, long agora) {
        Caminho c = new Caminho();
        c.pedido = pedido.trim();
        c.pacoteInicial = pacoteInicial == null ? "" : pacoteInicial;
        c.quando = agora;
        c.usos = 1;
        String lp = limpo(pedido);
        boolean temLacuna = false;
        for (Passo p : passos) if (p.lacuna) temLacuna = true;
        if (temLacuna && !valorLacuna.isEmpty()) {
            String v = Texto.normalizar(valorLacuna);
            int i = (" " + lp + " ").indexOf(" " + v + " ");
            if (i >= 0) { c.molde = (lp.substring(0, i) + LACUNA + lp.substring(i + v.length())).trim(); c.valorLacuna = v; }
        }
        if (c.molde.isEmpty()) {  // sem lacuna no pedido: o texto digitado não volta (o modelo decide nesse passo)
            for (Passo p : passos) if (p.lacuna) { p.lacuna = false; p.acao = "livre"; }
        }
        c.passos.addAll(passos);
        return c;
    }

    // ------------------------------------------------------------------ passos a partir das ações
    /** Endereço de site digitado ("music.youtube.com"): pode ficar guardado. */
    static final Pattern ENDERECO = Pattern.compile("^(?:https?://)?(?:[a-z0-9-]+\\.)+[a-z]{2,}(?:/\\S*)?$");

    /** O passo de tocar (ou segurar) num nó. Campo preenchido não guarda o conteúdo; senha não vira passo. */
    public static Passo toque(String acao, Controle.No n, int largura, int altura) {
        if (n == null || n.senha) return null;
        Passo p = new Passo();
        p.acao = acao; p.tipo = n.tipo;
        p.texto = "campo".equals(n.tipo) && !n.vazio ? "" : cortar(n.texto);
        if (largura > 0 && altura > 0) { p.xm = n.x * 1000 / largura; p.ym = n.y * 1000 / altura; }
        return p;
    }

    /** O passo de digitar: guarda o rótulo do campo (só se estava vazio) e o texto só se for endereço ou parte do pedido. */
    public static Passo digitacao(Tentativa t, String texto, Controle.No campo, boolean substituir) {
        if (campo != null && campo.senha) return null;
        Passo p = new Passo();
        p.acao = Acao.DIGITAR; p.substituir = substituir;
        if (campo != null && campo.vazio) p.texto = cortar(campo.texto);
        String bruto = texto == null ? "" : texto.trim();
        String n = Texto.normalizar(bruto);
        if (ENDERECO.matcher(bruto.toLowerCase(Locale.ROOT)).matches()) p.digitado = bruto.toLowerCase(Locale.ROOT);
        else if (t != null && !n.isEmpty() && (" " + limpo(t.pedido) + " ").contains(" " + n + " ")
                && (t.valorLacuna.isEmpty() || t.valorLacuna.equals(n))) {
            p.lacuna = true; t.valorLacuna = n;
        } else p.acao = "livre";
        return p;
    }

    public static Passo simples(String acao, String direcao) {
        Passo p = new Passo(); p.acao = acao; p.direcao = direcao == null ? "" : direcao; return p;
    }

    public static Passo abrirApp(String app) { Passo p = new Passo(); p.acao = Acao.ABRIR_APP; p.app = app == null ? "" : app.trim(); return p; }

    private static String cortar(String s) {
        s = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        return s.length() > 60 ? s.substring(0, 60) : s;
    }

    // ------------------------------------------------------------------ repetir um passo na tela atual
    /** Resultado de {@link #paraAcao}: a ação pronta, ou ainda não apareceu (esperar), ou não dá para repetir (o modelo decide). */
    public static final class Mapeado {
        public final Acao acao;
        public final boolean esperar;
        Mapeado(Acao a, boolean esperar) { this.acao = a; this.esperar = esperar; }
    }

    /** Transforma o passo guardado numa ação para a tela atual (o índice do nó de agora). */
    public static Mapeado paraAcao(Passo p, ResumoTela r, String lacuna, int largura, int altura) {
        Acao a = new Acao();
        a.tipo = p.acao;
        switch (p.acao) {
            case Acao.ABRIR_APP:
                if (p.app.isEmpty()) return new Mapeado(null, false);
                a.app = p.app; return new Mapeado(a, false);
            case Acao.ENTER: case Acao.VOLTAR: case Acao.INICIO: return new Mapeado(a, false);
            case Acao.ROLAR: a.direcao = p.direcao.isEmpty() ? "baixo" : p.direcao; return new Mapeado(a, false);
            case Acao.TOCAR: case Acao.SEGURAR: {
                int i = achar(p, r, largura, altura);
                if (i < 1) return new Mapeado(null, true);
                a.indice = i; return new Mapeado(a, false);
            }
            case Acao.DIGITAR: {
                String txt = p.lacuna ? lacuna : p.digitado;
                if (txt == null || txt.isEmpty()) return new Mapeado(null, false);
                a.texto = txt; a.substituir = p.substituir; a.indice = 0;
                if (!p.texto.isEmpty()) {
                    Passo campo = new Passo(); campo.acao = Acao.TOCAR; campo.texto = p.texto; campo.tipo = "campo"; campo.xm = p.xm; campo.ym = p.ym;
                    int i = achar(campo, r, largura, altura);
                    if (i >= 1 && "campo".equals(r.no(i).tipo)) a.indice = i;
                }
                return new Mapeado(a, false);
            }
            default: return new Mapeado(null, false);
        }
    }

    /** Índice (1..n) do nó da tela que corresponde ao passo; 0 se não está na tela. */
    static int achar(Passo p, ResumoTela r, int largura, int altura) {
        String alvo = Texto.normalizar(p.texto);
        int melhor = 0;
        double melhorNota = -1;
        for (int i = 1; i <= r.nos.size(); i++) {
            Controle.No n = r.no(i);
            if (n.senha) continue;
            String t = Texto.normalizar(n.texto);
            double nota;
            if (alvo.isEmpty()) {  // campo preenchido: qualquer campo, o mais perto
                if (!"campo".equals(n.tipo) || !"campo".equals(p.tipo)) continue;
                nota = 1;
            } else if (t.equals(alvo)) nota = 3;
            else if (parecido(alvo, t) && "campo".equals(n.tipo) == "campo".equals(p.tipo)) nota = 1.5;
            else continue;
            if (!p.tipo.isEmpty() && p.tipo.equals(n.tipo)) nota += 0.5;
            if (p.xm >= 0 && largura > 0 && altura > 0) {
                double dx = n.x * 1000.0 / largura - p.xm, dy = n.y * 1000.0 / altura - p.ym;
                nota -= Math.min(0.4, Math.sqrt(dx * dx + dy * dy) / 2500.0);
            }
            if (nota > melhorNota) { melhorNota = nota; melhor = i; }
        }
        return melhor;
    }

    /** Um texto contém o outro e o menor tem pelo menos 60% do maior ("Pesquisar" ~ "Pesquisar no Brave"). */
    static boolean parecido(String a, String b) {
        if (a.length() < 3 || b.length() < 3) return false;
        String menor = a.length() <= b.length() ? a : b, maior = menor == a ? b : a;
        return maior.contains(menor) && menor.length() * 10 >= maior.length() * 6;
    }

    // ------------------------------------------------------------------ achar o caminho de um pedido
    /** Palavras que não mudam o pedido. */
    static final Set<String> VAZIAS = new HashSet<>(Arrays.asList(
            "o", "a", "os", "as", "um", "uma", "e", "de", "do", "da", "dos", "das", "no", "na", "nos", "nas", "em", "pra", "pro", "para", "por", "pelo", "pela",
            "me", "mim", "ai", "la", "aqui", "agora", "favor", "pode", "voce", "vc", "consegue", "quero", "que", "dentro", "app", "aplicativo", "depois", "entao",
            "jarvis", "jarves", "safira", "zafira", "saphira", "sapphira", "sefira", "amor", "por favor"));
    private static final Pattern NOMES_INICIO = Pattern.compile("^(?:" + Cerebro.NOMES + "\\s+)+");
    private static final Pattern CORTESIA = Pattern.compile("^(?:(?:por favor|pfv|pf|ei|oi|hey|amor)\\s+)+|\\s+(?:por favor|pfv|pf)$");
    private static final Pattern MODAL = Pattern.compile("^(?:(?:voce|vc)\\s+)?(?:pode|poderia|consegue|conseguiria|quero que (?:voce|vc)|preciso que (?:voce|vc))\\s+");

    /** O pedido normalizado, sem o nome dela nem cortesia: "Safira, pode abrir o Brave por favor" -> "abrir o brave". */
    static String limpo(String pedido) {
        String t = Texto.normalizar(pedido == null ? "" : pedido);
        t = NOMES_INICIO.matcher(t).replaceFirst("");
        t = CORTESIA.matcher(t).replaceAll("").trim();
        t = MODAL.matcher(t).replaceFirst("");
        t = t.replaceAll("^(abrir|abri|abra)\\b", "abre").replaceAll("^(entrar|entre)\\b", "entra");
        return t.trim();
    }

    static Set<String> palavras(String pedido) {
        Set<String> s = new HashSet<>();
        for (String w : limpo(pedido).split("\\s+")) if (!w.isEmpty() && !VAZIAS.contains(w)) s.add(w);
        return s;
    }

    static double parecenca(String a, String b) {
        Set<String> x = palavras(a), y = palavras(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        Set<String> uni = new HashSet<>(x); uni.addAll(y);
        Set<String> com = new HashSet<>(x); com.retainAll(y);
        return com.size() / (double) uni.size();
    }

    static boolean parecidos(String a, String b) { return parecenca(a, b) >= PARECIDO_MIN; }

    /** O pedido novo fala de um app ou site que o original não fala? Então não é correção, é outro pedido. */
    static boolean outroApp(String original, String novo) {
        Set<String> o = palavras(original), n = palavras(novo);
        List<String> nomes = new ArrayList<>(Ponte.MAPA_APPS.keySet());
        nomes.addAll(Abertura.NAVEGADORES.keySet());
        nomes.addAll(Abertura.SITES.keySet());
        String lo = " " + limpo(original) + " ", ln = " " + limpo(novo) + " ";
        for (String nome : nomes) {
            String k = " " + nome + " ";
            if (ln.contains(k) && !lo.contains(k)) return true;
        }
        return false;
    }

    /** O melhor caminho guardado para este pedido, ou null. */
    public static Achado achar(String pedido) {
        Lista l = carregar();
        if (l.itens.isEmpty()) return null;
        String lp = limpo(pedido);
        // 1) mesmo pedido com outro texto na lacuna: "procura parafuso no mercado livre"
        for (Caminho c : l.itens) {
            if (c.molde.isEmpty()) continue;
            String[] partes = c.molde.split(LACUNA, -1);
            if (partes.length != 2) continue;
            Matcher m = Pattern.compile("^" + Pattern.quote(partes[0]) + "(.+?)" + Pattern.quote(partes[1]) + "$").matcher(lp);
            if (m.find() && !m.group(1).trim().isEmpty()) return new Achado(c, m.group(1).trim());
        }
        // 2) pedido parecido (dito de outro jeito)
        Caminho melhor = null;
        double nota = 0;
        for (Caminho c : l.itens) {
            double p = parecenca(c.pedido, pedido);
            if (p >= PARECIDO_MIN && p > nota) { nota = p; melhor = c; }
        }
        if (melhor == null) return null;
        String lac = !melhor.valorLacuna.isEmpty() && (" " + lp + " ").contains(" " + melhor.valorLacuna + " ") ? melhor.valorLacuna : null;
        return new Achado(melhor, lac);
    }

    // ------------------------------------------------------------------ lista guardada
    static final class Lista {
        final List<Caminho> itens = new ArrayList<>();

        Caminho achar(String pedido) {
            String lp = limpo(pedido);
            for (Caminho c : itens) if (limpo(c.pedido).equals(lp)) return c;
            return null;
        }

        /** Põe (ou troca) o caminho deste pedido; passa do limite, sai o usado há mais tempo. */
        void por(Caminho novo) {
            Caminho velho = achar(novo.pedido);
            if (velho != null) { itens.remove(velho); novo.usos = velho.usos + 1; }
            itens.add(novo);
            while (itens.size() > MAX_CAMINHOS) {
                Caminho maisVelho = itens.get(0);
                for (Caminho c : itens) if (c.quando < maisVelho.quando) maisVelho = c;
                itens.remove(maisVelho);
            }
        }

        String json() {
            JSONArray a = new JSONArray();
            for (Caminho c : itens) a.put(c.json());
            return a.toString();
        }

        static Lista de(String json) {
            Lista l = new Lista();
            try {
                JSONArray a = new JSONArray(json);
                for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) l.itens.add(Caminho.de(o)); }
            } catch (Exception e) { /* lista vazia */ }
            return l;
        }
    }

    /** Nos testes: onde fica o arquivo, e sem cifra. */
    static File arquivoTeste;

    private static File arquivo() { return arquivoTeste != null ? arquivoTeste : Armazem.memoria(ARQUIVO); }
    private static boolean temOnde() { return arquivoTeste != null || Armazem.contexto() != null; }

    static synchronized Lista carregar() {
        if (!temOnde()) return new Lista();
        File f = arquivo();
        if (!f.exists()) return new Lista();
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] b = Armazem.lerTudo(in);
            return Lista.de(new String(arquivoTeste != null ? b : Lembrancas.cofre.abrir(b), StandardCharsets.UTF_8));
        } catch (Exception e) {
            aviso("não consegui abrir os caminhos: " + e);
            // a próxima gravação sobrescreveria o arquivo: guarda uma cópia antes (pode ter sido só uma falha passageira)
            try { java.nio.file.Files.copy(f.toPath(), new File(f.getPath() + ".ilegivel-" + System.currentTimeMillis() / 1000).toPath()); }
            catch (Exception ignorada) { }
            return new Lista();
        }
    }

    static synchronized boolean guardar(Lista l) {
        if (!temOnde()) return false;
        try {
            byte[] b = l.json().getBytes(StandardCharsets.UTF_8);
            return Armazem.gravar(arquivo(), arquivoTeste != null ? b : Lembrancas.cofre.fechar(b));
        } catch (Exception e) { aviso("não consegui guardar os caminhos: " + e); return false; }
    }

    /** Quantos caminhos estão guardados. */
    public static int quantos() { return carregar().itens.size(); }

    /** Todos, dos usados mais recentemente para os mais antigos. */
    public static List<Caminho> todos() {
        List<Caminho> l = new ArrayList<>(carregar().itens);
        l.sort((a, b) -> Long.compare(b.quando, a.quando));
        return l;
    }

    /** Apaga o caminho deste pedido (cartão Memórias de execução, ou por voz). false se não tinha. */
    public static synchronized boolean apagar(String pedido) {
        Lista l = carregar();
        Caminho c = l.achar(pedido);
        if (c == null) return false;
        l.itens.remove(c);
        if (aberta != null && limpo(aberta.pedido).equals(limpo(pedido))) aberta = null;
        return guardar(l);
    }

    /** "Esquece os caminhos": apaga tudo, e a tentativa aberta. */
    public static synchronized void esquecerTudo() {
        aberta = null;
        if (!temOnde()) return;
        File f = arquivo();
        if (f.exists() && !f.delete()) guardar(new Lista());
    }

    private static void aviso(String m) { try { Log.w(TAG, m); } catch (RuntimeException e) { System.err.println(m); } }
}
