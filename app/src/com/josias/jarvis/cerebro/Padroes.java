package com.josias.jarvis.cerebro;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Padrões: pedidos de sempre feitos por uma sequência fixa de passos, sem IA, sempre do mesmo jeito (pedido do Jorge
 * 25/12: "não precisa ser diferente, pode seguir o mesmo padrão, sempre"). A Safira reconhece o objetivo pelas palavras
 * do pedido (todas as palavras de um gatilho, em qualquer ordem e com qualquer frase em volta), roda os passos lendo a
 * tela pela acessibilidade, e no fim lê a tela de novo para conferir se chegou (o "print"). Se um passo não der, ela
 * para, anota onde parou e por quê ({@link #registrarFalha}, a autoanálise da madrugada lê) e o agente de tela continua
 * dali com a IA.
 *
 * O primeiro padrão vem pronto (a playlist de rock: Brave, YouTube Music, Biblioteca, "rock"). Os que a autoanálise
 * aprende dos pedidos repetidos e os que o Jorge cria ou edita (cartão Memórias de execução, ou por voz:
 * {@link MemoriaExecucao}) ficam em memory/padroes.json. O do Jorge vale por cima: a autoanálise não troca nem recria um
 * padrão que ele editou ou apagou ("apagados" guarda os ids apagados).
 */
public final class Padroes {
    private Padroes() { }

    // ------------------------------------------------------------------ modelo
    public static final class Passo {
        /** url (alvo = navegador, valor = endereço), app (alvo = nome), esperar (alvo = textos), tocar (alvo = textos),
         *  digitar (valor), enter, rolar (valor = baixo/cima), voltar, inicio. Textos alternativos separados por "|". */
        public final String acao, alvo, valor;
        /** Passo que pode faltar (não para o padrão). */
        public final boolean opcional;
        /** Só roda se o pedido tiver uma destas palavras ("toca|ouvir"). "" = sempre. */
        public final String se;
        public final long ms;
        Passo(String acao, String alvo, String valor, boolean opcional, String se, long ms) {
            this.acao = acao; this.alvo = alvo == null ? "" : alvo; this.valor = valor == null ? "" : valor;
            this.opcional = opcional; this.se = se == null ? "" : se; this.ms = ms;
        }
        static Passo de(JSONObject o) {
            return new Passo(o.optString("a"), o.optString("alvo"), o.optString("valor"), o.optBoolean("opcional"), o.optString("se"), o.optLong("ms", 0));
        }
        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject().put("a", acao);
            if (!alvo.isEmpty()) o.put("alvo", alvo);
            if (!valor.isEmpty()) o.put("valor", valor);
            if (opcional) o.put("opcional", true);
            if (!se.isEmpty()) o.put("se", se);
            if (ms > 0) o.put("ms", ms);
            return o;
        }
        /** Em palavras, para o relatório e para o agente de tela continuar. */
        public String descrever() {
            switch (acao) {
                case "url": return "abrir " + valor.replaceFirst("^https://", "") + (alvo.isEmpty() ? "" : " no " + alvo);
                case "app": return "abrir o app " + alvo;
                case "esperar": return "esperar aparecer \"" + alvo.replace("|", "\" ou \"") + "\"";
                case "tocar": return "tocar em \"" + alvo.replace("|", "\" ou \"") + "\"";
                case "digitar": return "digitar \"" + valor + "\"";
                case "rolar": return "rolar para " + (valor.isEmpty() ? "baixo" : valor);
                default: return acao;
            }
        }
    }

    /** De onde veio o padrão. */
    public static final String ORIGEM_FIXO = "fixo", ORIGEM_AUTO = "autoanalise", ORIGEM_JORGE = "jorge";

    public static final class Padrao {
        public final String id, nome, conferir, pronto;
        /** {@link #ORIGEM_FIXO} (veio pronto), {@link #ORIGEM_AUTO} (autoanálise) ou {@link #ORIGEM_JORGE} (ele criou ou editou). */
        public String origem;
        /** Cada gatilho é um conjunto de palavras (normalizadas): o pedido tem que ter todas as de algum deles. */
        public final List<Set<String>> gatilhos = new ArrayList<>();
        public final List<Passo> passos = new ArrayList<>();
        public final boolean aprendido;
        /** Endereço que prova que chegou e que dá para abrir direto da próxima vez (regex no texto da tela, normalmente a
         *  barra do navegador). "" = o padrão não aprende atalho. */
        public String aprender = "";
        Padrao(String id, String nome, String conferir, String pronto, boolean aprendido) {
            this.id = id; this.nome = nome; this.conferir = conferir == null ? "" : conferir;
            this.pronto = pronto == null || pronto.isEmpty() ? "Pronto." : pronto; this.aprendido = aprendido;
            this.origem = aprendido ? ORIGEM_AUTO : ORIGEM_FIXO;
        }
        public boolean doJorge() { return ORIGEM_JORGE.equals(origem); }
        static Padrao de(JSONObject o, boolean aprendido) {
            Padrao p = new Padrao(o.optString("id"), o.optString("nome"), o.optString("conferir"), o.optString("pronto"), aprendido);
            p.aprender = o.optString("aprender", "");
            if (aprendido) p.origem = o.optString("origem", ORIGEM_AUTO);
            JSONArray g = o.optJSONArray("gatilhos");
            for (int i = 0; g != null && i < g.length(); i++) { Set<String> s = palavras(g.optString(i)); if (!s.isEmpty()) p.gatilhos.add(s); }
            JSONArray a = o.optJSONArray("passos");
            for (int i = 0; a != null && i < a.length(); i++) { JSONObject x = a.optJSONObject(i); if (x != null) p.passos.add(Passo.de(x)); }
            return p;
        }
        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject().put("id", id).put("nome", nome).put("conferir", conferir).put("pronto", pronto).put("origem", origem);
            if (!aprender.isEmpty()) o.put("aprender", aprender);
            JSONArray g = new JSONArray();
            for (Set<String> s : gatilhos) g.put(String.join(" ", new java.util.TreeSet<>(s)));
            JSONArray a = new JSONArray();
            for (Passo p : passos) a.put(p.json());
            return o.put("gatilhos", g).put("passos", a);
        }
    }

    /** Os padrões que vêm prontos. A playlist: o Jorge (25/12) explicou o caminho, Brave > YouTube Music > Biblioteca > "rock". */
    static final String EMBUTIDOS = "[{\"id\":\"playlist_rock\",\"nome\":\"Playlist de rock no YouTube Music (Brave)\","
            + "\"gatilhos\":[\"playlist rock\",\"lista rock\"],"
            + "\"passos\":["
            + "{\"a\":\"url\",\"alvo\":\"Brave\",\"valor\":\"https://music.youtube.com/library/playlists\"},"
            + "{\"a\":\"esperar\",\"alvo\":\"rock\",\"ms\":15000},"
            + "{\"a\":\"tocar\",\"alvo\":\"rock\"},"
            + "{\"a\":\"esperar\",\"alvo\":\"reproduzir|play|aleatorio|ordem aleatoria|shuffle|tocar\",\"ms\":12000,\"opcional\":true},"
            + "{\"a\":\"tocar\",\"alvo\":\"reproduzir|play|tocar\",\"opcional\":true,\"se\":\"toca|tocar|toque|ouvir|escutar|coloca|bota|poe|play\"}"
            + "],\"conferir\":\"rock\",\"aprender\":\"music\\\\.youtube\\\\.com/playlist\\\\?list=[A-Za-z0-9_-]{10,}\","
            + "\"pronto\":\"Pronto, abri sua playlist de rock no YouTube Music.\"}]";

    // ------------------------------------------------------------------ reconhecer o pedido
    /** Palavras que não dizem o objetivo: artigos, cortesia, o nome dela e os verbos de pedido. */
    static final Set<String> VAZIAS = new HashSet<>(Arrays.asList(
            "o", "a", "os", "as", "um", "uma", "de", "do", "da", "dos", "das", "no", "na", "nos", "nas", "pra", "para", "pro", "e",
            "me", "mim", "eu", "voce", "vc", "ai", "ae", "por", "favor", "safira", "jarvis", "ei", "oi", "que", "com", "em", "ta",
            "agora", "minha", "meu", "minhas", "meus", "sua", "seu", "la", "aqui", "ja", "so", "isso", "esse", "essa",
            "abre", "abra", "abrir", "abro", "abri", "entra", "entre", "entrar", "coloca", "coloque", "bota", "poe", "mostra",
            "mostre", "quero", "queria", "pode", "poderia", "consegue", "toca", "tocar", "toque", "ouvir", "escutar", "play", "liga"));

    static Set<String> palavras(String texto) {
        Set<String> s = new HashSet<>();
        String n = Texto.normalizar(texto == null ? "" : texto).replaceAll("[^a-z0-9 ]", " ");
        for (String w : n.split("\\s+")) if (w.length() > 1 && !VAZIAS.contains(w)) s.add(plural(w));
        return s;
    }

    /** "playlists" e "musicas" valem como "playlist" e "musica". */
    static String plural(String w) { return w.length() > 4 && w.endsWith("s") && !w.endsWith("ss") ? w.substring(0, w.length() - 1) : w; }

    /** Pedido que nega ("não abre a playlist") ou só fala dela ("gostei da playlist de rock?") não roda o padrão. */
    private static final Pattern NEGA = Pattern.compile("\\b(?:nao|nunca|para de|pare de|fecha|fechar|sai d)\\b");
    /** "me lembra de abrir a playlist amanhã", "todo dia às 8": é lembrete ou rotina, não agora. */
    private static final Pattern NAO_AGORA = Pattern.compile("\\b(?:lembr\\w*|alarme|desperta\\w*|amanha|depois|daqui|todo dia|toda|a cada|as \\d|quando)\\b");
    /** "muda o passo 2 da playlist de rock": é mexer na memória do caminho, não rodar ele. */
    private static final Pattern EDITA = Pattern.compile("\\b(?:mud\\w*|troc\\w*|alter\\w*|apag\\w*|tira|tire|remov\\w*|acrescent\\w*|adicion\\w*|edit\\w*|cri\\w*|guard\\w*|como e)\\b.*\\b(?:passos?|caminhos?|gatilhos?|padro(?:es)?|padrao)\\b");

    /** O padrão do pedido, ou null. */
    public static Padrao achar(String pedido) {
        if (pedido == null || pedido.trim().isEmpty()) return null;
        String n = Texto.normalizar(pedido);
        if (NEGA.matcher(n).find() || NAO_AGORA.matcher(n).find() || EDITA.matcher(n).find()) return null;
        Set<String> tem = palavras(pedido);
        for (Padrao p : todos())
            for (Set<String> g : p.gatilhos) if (casa(tem, g)) return p;
        return null;
    }

    /** O pedido tem todas as palavras do gatilho. Gatilho de uma palavra só ("netflix") vale só se o pedido não diz mais nada. */
    static boolean casa(Set<String> pedido, Set<String> gatilho) {
        if (gatilho.isEmpty()) return false;
        return gatilho.size() == 1 ? pedido.equals(gatilho) : pedido.containsAll(gatilho);
    }

    // ------------------------------------------------------------------ guardados
    static File arquivoTeste;

    private static File arquivo() { return arquivoTeste != null ? arquivoTeste : Armazem.contexto() == null ? null : Armazem.memoria("padroes.json"); }

    /** Os do Jorge, depois os da autoanálise, depois os prontos (um guardado com o mesmo id de um pronto vale no lugar dele;
     *  um pronto que o Jorge apagou não volta). */
    public static synchronized List<Padrao> todos() {
        List<Padrao> out = new ArrayList<>();
        List<Padrao> guardados = aprendidos();
        for (Padrao p : guardados) if (p.doJorge()) out.add(p);
        for (Padrao p : guardados) if (!p.doJorge()) out.add(p);
        Set<String> ids = new HashSet<>();
        for (Padrao p : out) ids.add(p.id);
        Set<String> apagados = apagados();
        for (Padrao p : embutidos()) if (!ids.contains(p.id) && !apagados.contains(p.id)) out.add(p);
        return out;
    }

    static List<Padrao> embutidos() {
        List<Padrao> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(EMBUTIDOS);
            for (int i = 0; i < a.length(); i++) out.add(Padrao.de(a.getJSONObject(i), false));
        } catch (JSONException e) { throw new IllegalStateException("padrões prontos com JSON errado: " + e.getMessage()); }
        return out;
    }

    /** O pronto com este id (null se não é um dos prontos). */
    public static Padrao embutido(String id) {
        for (Padrao p : embutidos()) if (p.id.equals(id)) return p;
        return null;
    }

    private static JSONObject lerArquivo() {
        File f = arquivo();
        if (f == null || !f.isFile()) return new JSONObject();
        try { return new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); }
        catch (Exception e) { return new JSONObject(); }  // arquivo estragado: fica só com os prontos
    }

    static synchronized List<Padrao> aprendidos() {
        List<Padrao> out = new ArrayList<>();
        JSONArray a = lerArquivo().optJSONArray("padroes");
        for (int i = 0; a != null && i < a.length(); i++) { JSONObject x = a.optJSONObject(i); if (x != null) out.add(Padrao.de(x, true)); }
        return out;
    }

    /** Ids que o Jorge apagou: a autoanálise não recria e o pronto não volta. */
    static synchronized Set<String> apagados() {
        Set<String> s = new HashSet<>();
        JSONArray a = lerArquivo().optJSONArray("apagados");
        for (int i = 0; a != null && i < a.length(); i++) s.add(a.optString(i));
        return s;
    }

    private static boolean escrever(List<Padrao> l, Set<String> apagados) {
        File f = arquivo();
        if (f == null) return false;
        try {
            JSONArray a = new JSONArray();
            for (Padrao p : l) a.put(p.json());
            JSONArray ap = new JSONArray();
            for (String id : new java.util.TreeSet<>(apagados)) ap.put(id);
            byte[] b = new JSONObject().put("padroes", a).put("apagados", ap).toString(1).getBytes(StandardCharsets.UTF_8);
            return Armazem.gravar(f, b);
        } catch (Exception e) { return false; }
    }

    /** Até 40 guardados; passou, sai primeiro o mais antigo que não é do Jorge. */
    private static void cortar(List<Padrao> l) {
        while (l.size() > 40) {
            int i = 0;
            while (i < l.size() && l.get(i).doJorge()) i++;
            l.remove(i < l.size() ? i : 0);
        }
    }

    /** Guarda um padrão da autoanálise (troca o de mesmo id). Não troca um que o Jorge editou nem recria um que ele apagou.
     *  false se não guardou. */
    static synchronized boolean guardar(Padrao novo) {
        if (arquivo() == null) return false;
        Set<String> ap = apagados();
        if (ap.contains(novo.id)) return false;
        List<Padrao> l = aprendidos();
        for (Padrao p : l) if (p.id.equals(novo.id) && p.doJorge()) return false;
        if (embutido(novo.id) != null) return false;  // a autoanálise não troca um pronto
        l.removeIf(p -> p.id.equals(novo.id));
        l.add(novo);
        cortar(l);
        return escrever(l, ap);
    }

    /** O Jorge criou ou editou (cartão ou voz): vale por cima de tudo com o mesmo id. */
    public static synchronized boolean guardarDoJorge(Padrao novo) {
        if (arquivo() == null) return false;
        novo.origem = ORIGEM_JORGE;
        Set<String> ap = apagados();
        ap.remove(novo.id);
        List<Padrao> l = aprendidos();
        l.removeIf(p -> p.id.equals(novo.id));
        l.add(novo);
        cortar(l);
        return escrever(l, ap);
    }

    /** O Jorge apagou: some da lista e fica marcado para a autoanálise não recriar (e o pronto não voltar). */
    public static synchronized boolean apagar(String id) {
        if (arquivo() == null || id == null || id.isEmpty()) return false;
        List<Padrao> l = aprendidos();
        boolean tinha = l.removeIf(p -> p.id.equals(id)) || embutido(id) != null;
        if (!tinha) return false;
        Set<String> ap = apagados();
        ap.add(id);
        return escrever(l, ap);
    }

    /** Volta o pronto como veio (tira a edição do Jorge e a marca de apagado). */
    public static synchronized boolean restaurar(String id) {
        if (arquivo() == null || embutido(id) == null) return false;
        List<Padrao> l = aprendidos();
        l.removeIf(p -> p.id.equals(id));
        Set<String> ap = apagados();
        ap.remove(id);
        return escrever(l, ap);
    }

    // ------------------------------------------------------------------ atalhos (endereço direto aprendido)
    static File arquivoAtalhosTeste;

    private static File arquivoAtalhos() {
        return arquivoAtalhosTeste != null ? arquivoAtalhosTeste : Armazem.contexto() == null ? null : Armazem.memoria("padroes_atalhos.json");
    }

    private static JSONObject lerAtalhos() {
        File f = arquivoAtalhos();
        if (f == null || !f.isFile()) return new JSONObject();
        try { return new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); }
        catch (Exception e) { return new JSONObject(); }
    }

    /** O endereço direto aprendido para o padrão (a playlist pelo link dela), ou null. */
    public static synchronized String atalho(String id) {
        String u = lerAtalhos().optString(id, "");
        return u.startsWith("https://") ? u : null;
    }

    static synchronized boolean guardarAtalho(String id, String url) {
        File f = arquivoAtalhos();
        if (f == null || url == null || !url.startsWith("https://")) return false;
        try {
            JSONObject o = lerAtalhos().put(id, url);
            java.nio.file.Files.write(f.toPath(), o.toString(1).getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) { return false; }
    }

    static synchronized void esquecerAtalho(String id) {
        File f = arquivoAtalhos();
        if (f == null || !f.isFile()) return;
        try {
            JSONObject o = lerAtalhos();
            o.remove(id);
            java.nio.file.Files.write(f.toPath(), o.toString(1).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { /* fica */ }
    }

    // ------------------------------------------------------------------ falhas (a autoanálise lê)
    static File arquivoFalhasTeste;

    private static File arquivoFalhas() {
        return arquivoFalhasTeste != null ? arquivoFalhasTeste : Armazem.contexto() == null ? null : Armazem.memoria("padroes_falhas.json");
    }

    /** Onde o padrão parou: objetivo (o pedido), até onde chegou, o passo que faltou, por quê e o que estava na tela. */
    static synchronized void registrarFalha(String id, String pedido, int passo, String descricao, String motivo, String tela, long quando) {
        File f = arquivoFalhas();
        if (f == null) return;
        try {
            JSONArray a = f.isFile() ? new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)) : new JSONArray();
            a.put(new JSONObject().put("id", id).put("pedido", pedido).put("passo", passo).put("desc", descricao).put("motivo", motivo)
                    .put("tela", tela == null ? "" : tela.length() > 400 ? tela.substring(0, 400) : tela).put("quando", quando));
            JSONArray fim = new JSONArray();
            for (int i = Math.max(0, a.length() - 30); i < a.length(); i++) fim.put(a.get(i));
            java.nio.file.Files.write(f.toPath(), fim.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { /* não atrapalha o pedido */ }
    }

    /** As falhas de padrão das últimas {@code janelaMs}, em uma linha cada (a autoanálise limpa antes de mandar). */
    static synchronized List<String> falhasRecentes(long agora, long janelaMs) {
        List<String> out = new ArrayList<>();
        File f = arquivoFalhas();
        if (f == null || !f.isFile()) return out;
        try {
            JSONArray a = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (agora - o.optLong("quando") > janelaMs) continue;
                out.add(o.optString("id") + ": pedido \"" + o.optString("pedido") + "\" parou no passo " + o.optInt("passo") + " ("
                        + o.optString("desc") + "): " + o.optString("motivo") + ". Na tela: " + o.optString("tela"));
            }
        } catch (Exception e) { /* sem falhas legíveis */ }
        return out;
    }

    // ------------------------------------------------------------------ aprender da autoanálise
    /** Um padrão a partir de um caminho que o agente de tela já acertou (sem lacuna nem texto de mensagem).
     *  null se o caminho tem passo que não dá para repetir sem a IA. */
    static Padrao deCaminho(Caminhos.Caminho c, String exemplo) {
        Set<String> g = palavras(exemplo);
        if (g.size() < 2 || c.passos.isEmpty()) return null;
        String id = "aprendido_" + String.join("_", new java.util.TreeSet<>(g)).replaceAll("[^a-z0-9_]", "");
        Padrao p = new Padrao(id.length() > 60 ? id.substring(0, 60) : id, exemplo, "", "Pronto, fiz do jeito de sempre.", true);
        p.gatilhos.add(g);
        for (Caminhos.Passo x : c.passos) {
            switch (x.acao) {
                case Acao.ABRIR_APP: p.passos.add(new Passo("app", x.app, "", false, "", 0)); break;
                case Acao.TOCAR:
                    if (x.texto.isEmpty() || AgenteTela.confirmacao(x.tipo, x.texto, "", false) != null) return null;  // toque sensível fica no cartão
                    p.passos.add(new Passo("esperar", alvoDe(x.texto), "", false, "", 10000));
                    p.passos.add(new Passo("tocar", alvoDe(x.texto), "", false, "", 0));
                    break;
                case Acao.DIGITAR:
                    if (x.lacuna || x.digitado.isEmpty()) return null;  // texto que muda a cada vez: fica com a IA
                    p.passos.add(new Passo("digitar", "", x.digitado, false, "", 0));
                    break;
                case Acao.ENTER: p.passos.add(new Passo("enter", "", "", false, "", 0)); break;
                case Acao.ROLAR: p.passos.add(new Passo("rolar", "", x.direcao, false, "", 0)); break;
                case Acao.VOLTAR: p.passos.add(new Passo("voltar", "", "", false, "", 0)); break;
                case Acao.INICIO: p.passos.add(new Passo("inicio", "", "", false, "", 0)); break;
                default: return null;
            }
        }
        return p;
    }

    private static String alvoDe(String texto) { return Texto.normalizar(texto).replace("|", " ").trim(); }

    // ------------------------------------------------------------------ rodar
    public static final class Resultado {
        public final boolean ok;
        /** Número do passo (1...) em que parou; 0 se deu certo. */
        public final int parouEm;
        public final String motivo, resposta;
        Resultado(boolean ok, int parouEm, String motivo, String resposta) { this.ok = ok; this.parouEm = parouEm; this.motivo = motivo; this.resposta = resposta; }
    }

    /** Roda os passos sem IA. Para no primeiro passo obrigatório que não der e diz onde e por quê. */
    public static final class Executor {
        final Controle c;
        final Ponte ponte;
        /** Escala das esperas (100 = normal; os testes usam 0). */
        public int ritmoPct = 100;

        public Executor(Controle c, Ponte ponte) { this.c = c; this.ponte = ponte; }

        private boolean dormir(long ms) {
            long fim = System.currentTimeMillis() + ms * ritmoPct / 100;
            while (System.currentTimeMillis() < fim) {
                if (AgenteTela.pararPedido) return false;
                try { Thread.sleep(Math.min(100, Math.max(1, fim - System.currentTimeMillis()))); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            }
            return !AgenteTela.pararPedido;
        }

        /** O nó que casa com um dos textos: igual, depois começa com a palavra, depois tem a palavra. Nunca campo de digitar. */
        Controle.No achar(String alvos, List<Controle.No> nos) {
            Controle.No comeca = null, contem = null;
            for (String alt : alvos.split("\\|")) {
                String a = Texto.normalizar(alt).trim();
                if (a.isEmpty()) continue;
                Pattern palavra = Pattern.compile("(?:^|[^a-z0-9])" + Pattern.quote(a) + "(?:$|[^a-z0-9])");
                for (Controle.No n : nos) {
                    if ("campo".equals(n.tipo) || n.senha) continue;
                    String t = Texto.normalizar(n.texto).trim();
                    if (t.equals(a)) return n;
                    if (comeca == null && t.startsWith(a + " ")) comeca = n;
                    if (contem == null && t.length() <= a.length() + 40 && palavra.matcher(t).find()) contem = n;
                }
            }
            return comeca != null ? comeca : contem;
        }

        private List<Controle.No> ler() { try { return c.lerNos(); } catch (RuntimeException e) { return new ArrayList<>(); } }

        /** Espera um dos textos aparecer (lendo a tela a cada 0,5 s). */
        private Controle.No esperar(String alvos, long ms) {
            long fim = System.currentTimeMillis() + Math.max(ms, 1500) * ritmoPct / 100;
            while (true) {
                Controle.No n = achar(alvos, ler());
                if (n != null) return n;
                if (System.currentTimeMillis() >= fim || !dormir(500)) return null;
            }
        }

        private boolean rolar(String direcao) {
            int w = c.largura(), h = c.altura();
            boolean cima = "cima".equals(direcao);
            return c.deslizar(w / 2, cima ? h * 3 / 10 : h * 7 / 10, w / 2, cima ? h * 7 / 10 : h * 3 / 10, 300);
        }

        static String telaResumida(List<Controle.No> nos) {
            StringBuilder sb = new StringBuilder();
            for (Controle.No n : nos) {
                if (n.senha || n.texto.trim().isEmpty()) continue;
                if (sb.length() > 0) sb.append(" | ");
                sb.append(n.texto.trim());
                if (sb.length() > 300) break;
            }
            return sb.toString();
        }

        public Resultado rodar(Padrao p, String pedido) {
            try { c.webCompleto(true); } catch (RuntimeException e) { /* segue */ }
            try { return rodarComWeb(p, pedido); }
            finally { try { c.webCompleto(false); } catch (RuntimeException e) { } }
        }

        /** O endereço aprendível que está na tela agora (a barra do navegador), com https://, ou null. */
        public String urlNaTela(Padrao p) {
            if (p.aprender.isEmpty()) return null;
            Pattern r;
            try { r = Pattern.compile(p.aprender); } catch (RuntimeException e) { return null; }
            for (Controle.No n : ler()) {
                java.util.regex.Matcher m = r.matcher(n.texto == null ? "" : n.texto);
                if (m.find()) return "https://" + m.group().replaceFirst("^https?://", "");
            }
            return null;
        }

        /** Chegou: guarda o endereço da tela como atalho da próxima vez. */
        public boolean aprenderAtalho(Padrao p) {
            String u = urlNaTela(p);
            return u != null && guardarAtalho(p.id, u);
        }

        private Resultado rodarComWeb(Padrao p, String pedido) {
            String falado = Texto.normalizar(pedido == null ? "" : pedido);
            Resultado direto = peloAtalho(p, falado);
            if (direto != null) return direto;
            Resultado r = pelosPassos(p, pedido);
            if (r.ok) aprenderAtalho(p);
            return r;
        }

        /** Com o endereço aprendido: abre direto no mesmo navegador e confere pela barra (o conteúdo da página pode não vir).
         *  null se não tem atalho ou ele não deu (aí segue o caminho completo e esquece o atalho). */
        private Resultado peloAtalho(Padrao p, String falado) {
            String at = atalho(p.id);
            if (at == null) return null;
            String nav = "";
            for (Passo s : p.passos) if ("url".equals(s.acao)) { nav = s.alvo; break; }
            if (passo(new Passo("url", nav, at, false, "", 0)) != null) { esquecerAtalho(p.id); return null; }
            long fim = System.currentTimeMillis() + 8000L * ritmoPct / 100;
            String naTela;
            while ((naTela = urlNaTela(p)) == null && System.currentTimeMillis() < fim && dormir(500)) { }
            if (naTela == null && (p.conferir.isEmpty() || achar(p.conferir, ler()) == null)) { esquecerAtalho(p.id); return null; }
            for (Passo s : p.passos)  // os passos opcionais do fim (Reproduzir com "toca")
                if (s.opcional && "tocar".equals(s.acao) && !s.se.isEmpty() && Pattern.compile("\\b(?:" + s.se + ")\\b").matcher(falado).find()) passo(s);
            return new Resultado(true, 0, null, p.pronto);
        }

        private Resultado pelosPassos(Padrao p, String pedido) {
            String falado = Texto.normalizar(pedido == null ? "" : pedido);
            int i = 0;
            for (Passo s : p.passos) {
                i++;
                if (AgenteTela.pararPedido) return new Resultado(false, i, "você mandou parar", "Parei.");
                if (!s.se.isEmpty() && !Pattern.compile("\\b(?:" + s.se + ")\\b").matcher(falado).find()) continue;
                String falha = passo(s);
                if (falha != null && !s.opcional) return new Resultado(false, i, falha, null);
            }
            // a conferência: lê a tela de novo e procura o que prova que chegou
            if (!p.conferir.isEmpty() && esperar(p.conferir, 4000) == null)
                return new Resultado(false, p.passos.size() + 1, "no fim não achei \"" + p.conferir + "\" na tela", null);
            return new Resultado(true, 0, null, p.pronto);
        }

        /** null se deu; senão o motivo. */
        private String passo(Passo s) {
            switch (s.acao) {
                case "url": {
                    String r = ponte.abrirSite(new Abertura.Pedido(true, s.valor, s.valor, Texto.normalizar(s.alvo)), true, null);
                    if (r.contains("(confirmado)")) return null;
                    return r.startsWith("Abri") || r.startsWith("Mandei") ? null : r;  // sem confirmar o foco: segue e o próximo passo confere
                }
                case "app": {
                    String r = ponte.abrirApp(s.alvo);
                    return r.contains("confirmado") ? null : r;
                }
                case "esperar":
                    return esperar(s.alvo, s.ms > 0 ? s.ms : 8000) != null ? null : "não apareceu \"" + s.alvo.replace("|", "\" nem \"") + "\" na tela";
                case "tocar": {
                    Controle.No n = esperar(s.alvo, s.ms > 0 ? s.ms : 6000);
                    for (int k = 0; n == null && k < 3; k++) {  // pode estar mais embaixo
                        if (!rolar("baixo") || !dormir(700)) break;
                        n = achar(s.alvo, ler());
                    }
                    if (n == null) return "não achei \"" + s.alvo.replace("|", "\" nem \"") + "\" na tela";
                    List<Controle.No> agora = ler();
                    if (AgenteTela.confirmacao(n.tipo, n.texto, c.foco(), false, AgenteTela.temSenha(agora)) != null)
                        return "o toque em \"" + n.texto + "\" é o último clique (pagar, mandar, irreversível ou login) e fica no cartão";
                    if (!c.tocar(n.x, n.y)) return "o toque em \"" + n.texto + "\" falhou";
                    return dormir(1200) ? null : "você mandou parar";
                }
                case "digitar": return c.digitar(s.valor) && dormir(500) ? null : "não consegui digitar";
                case "enter": return c.enter() && dormir(1500) ? null : "o enter falhou";
                case "rolar": return rolar(s.valor) && dormir(700) ? null : "não consegui rolar";
                case "voltar": return c.voltar() && dormir(800) ? null : "voltar falhou";
                case "inicio": return c.home() && dormir(800) ? null : "não fui para a tela inicial";
                default: return "passo desconhecido: " + s.acao;
            }
        }

        /** A tela agora, resumida (para anotar a falha). */
        String telaAgora() { return telaResumida(ler()); }
    }

    /** O pedido para o agente de tela continuar de onde o padrão parou. */
    static String continuar(Padrao p, Resultado r, String pedido) {
        StringBuilder sb = new StringBuilder(pedido == null ? p.nome : pedido);
        sb.append(" (O jeito fixo para isto é: ");
        int i = 0;
        for (Passo s : p.passos) sb.append(++i > 1 ? "; " : "").append(i).append(". ").append(s.descrever());
        sb.append(". Ele parou no passo ").append(r.parouEm).append(" porque ").append(r.motivo)
                .append(". Continue daí para cumprir o pedido; não abra outro app.)");
        return sb.toString();
    }
}
