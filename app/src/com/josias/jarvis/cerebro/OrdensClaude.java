package com.josias.jarvis.cerebro;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ordens do Claude por notificação: o Claude (app Claude ou Claude Duet, da Anthropic) manda uma mensagem no chat do
 * Jorge que começa com a marca da Safira ({@code #safira abre o YouTube}); o leitor de notificações (ou, com o chat
 * aberto, a acessibilidade lendo a tela: {@link #conferirTela}) passa o texto aqui
 * e, se bater, a Safira cumpre a ordem pelo cérebro de sempre e responde no mesmo chat com {@link #MARCA_RESPOSTA} na
 * frente. Notificação do Claude sem a marca continua sendo só aviso, como sempre. A marca não é senha: só diz que a
 * mensagem é para ela (o Jorge escolhe no cartão; padrão {@link #MARCA_PADRAO}).
 *
 * Regras (nada disso muda por vir de notificação):
 * - só notificação de app da Anthropic (pelo pacote, nunca pelo título); de qualquer outro app nunca vira ordem;
 * - desligado por padrão; o Jorge liga no cartão "Ordens do Claude";
 * - o texto tem que começar com a marca; só o trecho depois dela é a ordem (até a primeira linha em branco, no máximo
 *   {@link #MAX_ORDEM} letras); o resto da notificação é ignorado;
 * - resposta da própria Safira ({@link #MARCA_RESPOSTA}) nunca é ordem (sem laço);
 * - mensagem velha ou repetida não roda de novo; no máximo {@link #MAX_POR_HORA} por hora;
 * - as confirmações de sempre (mandar, pagar, apagar, senha, banco, permissões) continuam no cartão do Jarvis;
 * - desbloquear o celular para cumprir é outra chave, também desligada por padrão.
 * Sem Android aqui, para testar fora do celular.
 */
public final class OrdensClaude {
    private OrdensClaude() { }

    public static final String MARCA_PADRAO = "#safira";
    public static final String MARCA_RESPOSTA = "[Safira]";
    public static final int MAX_ORDEM = 500;
    public static final int MAX_RESPOSTA = 1500;
    public static final int MAX_POR_HORA = 30;
    public static final long VALIDADE_MS = 10 * 60_000;

    /** Pacotes aceitos: os apps da Anthropic no celular (Claude e Claude Duet). */
    public static boolean doClaude(String pacote) {
        return pacote != null && (pacote.equals("com.anthropic.claude") || pacote.startsWith("com.anthropic."));
    }

    public enum Situacao { ORDEM, SEM_MARCA, OUTRO_APP, PROPRIA, DESLIGADO, VELHA, REPETIDA, LIMITE, VAZIA, CORTADA, ANTIGA }

    public static final class Resultado {
        public final Situacao situacao;
        public final String ordem;
        public final long quando;
        Resultado(Situacao s, String ordem, long quando) { situacao = s; this.ordem = ordem; this.quando = quando; }
        @Override public String toString() { return situacao + (ordem == null ? "" : "|" + ordem); }
    }

    /** Um texto da notificação e a hora dele (a mensagem dentro da conversa, ou a própria notificação). */
    public static final class Trecho {
        public final String texto;
        public final long quando;
        public Trecho(String texto, long quando) { this.texto = texto; this.quando = quando; }
    }

    private static CodigoVoz.Guarda guarda;
    private static final Deque<String> vistas = new ArrayDeque<>();
    private static final Deque<Long> cumpridas = new ArrayDeque<>();
    private static final Deque<String> registro = new ArrayDeque<>();

    /** Liga às preferências privadas do app. */
    public static synchronized void usar(CodigoVoz.Guarda g) { guarda = g; }

    // ------------------------------------------------------------------ configuração (cartão)
    public static synchronized boolean ligado() { return guarda != null && "1".equals(guarda.ler("ordens_ligado")); }

    public static synchronized void ligar(boolean sim) { if (guarda != null) guarda.gravar("ordens_ligado", sim ? "1" : null); }

    public static synchronized boolean podeDesbloquear() { return guarda != null && "1".equals(guarda.ler("ordens_desbloquear")); }

    public static synchronized void permitirDesbloquear(boolean sim) { if (guarda != null) guarda.gravar("ordens_desbloquear", sim ? "1" : null); }

    /** A marca escolhida no cartão (padrão {@link #MARCA_PADRAO}). */
    public static synchronized String marca() {
        String m = guarda == null ? null : guarda.ler("ordens_marca");
        return m == null || m.trim().isEmpty() ? MARCA_PADRAO : m.trim();
    }

    /** Troca a marca: de 3 a 30 letras, sem espaço, diferente da marca das respostas dela. Vazio volta ao padrão. null se deu certo. */
    public static synchronized String definirMarca(String marca) {
        String m = marca == null ? "" : marca.trim();
        if (m.isEmpty()) { if (guarda != null) guarda.gravar("ordens_marca", null); return null; }
        if (m.length() < 3 || m.length() > 30 || m.matches(".*\\s.*")) return "A marca precisa ter de 3 a 30 letras, sem espaço.";
        if (MARCA_RESPOSTA.toLowerCase(Locale.ROOT).startsWith(m.toLowerCase(Locale.ROOT))
                || m.toLowerCase(Locale.ROOT).startsWith(MARCA_RESPOSTA.toLowerCase(Locale.ROOT)))
            return "Essa é a marca das respostas dela; escolha outra.";
        if (guarda != null) guarda.gravar("ordens_marca", m);
        return null;
    }

    // ------------------------------------------------------------------ conferir uma notificação
    /** A marca no começo do texto. Antes dela só aceita o nome de quem mandou com "Claude" ("Claude: ", "Claude Duet: "),
     *  para uma frase citada ("Olha o que achei: #safira ...") não virar ordem. Depois da marca, espaço, ":" ou "-". */
    static Pattern forma(String marca) {
        return Pattern.compile("^(?:[^:\\n]{0,12}claude[^:\\n]{0,12}:\\s*)?" + Pattern.quote(marca) + "(?:[\\s:,;\\-–—]+|$)(.*)$",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    /** Só para saber se vale anotar no diagnóstico: a marca aparece em algum lugar do texto. */
    public static boolean temMarca(String t) { return t != null && t.toLowerCase(Locale.ROOT).contains(marca().toLowerCase(Locale.ROOT)); }

    /** Confere os textos de uma notificação e devolve a primeira ordem válida (ou o motivo de não ser). */
    public static synchronized Resultado conferir(String pacote, List<Trecho> textos, long agora) {
        if (!doClaude(pacote)) return new Resultado(Situacao.OUTRO_APP, null, 0);
        Pattern forma = forma(marca());
        Resultado melhor = new Resultado(Situacao.SEM_MARCA, null, 0);
        for (Trecho t : textos) {
            if (t == null || t.texto == null) continue;
            String s = t.texto.trim();
            if (s.regionMatches(true, 0, MARCA_RESPOSTA, 0, MARCA_RESPOSTA.length())) {
                if (melhor.situacao == Situacao.SEM_MARCA) melhor = new Resultado(Situacao.PROPRIA, null, t.quando);
                continue;
            }
            Matcher m = forma.matcher(s);
            if (!m.find()) continue;
            Resultado r = conferirUma(m.group(1), t.quando, agora);
            if (r.situacao == Situacao.ORDEM) return r;
            if (melhor.situacao == Situacao.SEM_MARCA || melhor.situacao == Situacao.PROPRIA) melhor = r;
        }
        return melhor;
    }

    private static Resultado conferirUma(String resto, long quando, long agora) {
        String ordem = cortar(resto);
        if (!ligado()) return new Resultado(Situacao.DESLIGADO, ordem, quando);
        if (ordem.isEmpty()) return new Resultado(Situacao.VAZIA, null, quando);
        if (ordem.endsWith("…") || ordem.endsWith("...")) return new Resultado(Situacao.CORTADA, ordem, quando);  // prévia cortada: não adivinha o resto
        String id = quando + "|" + normal(ordem);
        if (vistas.contains(id)) return new Resultado(Situacao.REPETIDA, ordem, quando);
        lembrar(id);  // a mesma notificação volta atualizada: cumpre uma vez só
        if (quando > 0 && (agora - quando > VALIDADE_MS || quando - agora > VALIDADE_MS)) return new Resultado(Situacao.VELHA, ordem, quando);
        return aceitar(ordem, quando, agora);
    }

    /** Última conferência, comum à notificação e à tela: a mesma ordem vista pelos dois caminhos roda uma vez só, e o
     *  limite por hora vale para os dois. */
    private static Resultado aceitar(String ordem, long quando, long agora) {
        String n = normal(ordem);
        for (Iterator<Map.Entry<String, Long>> it = porTexto.entrySet().iterator(); it.hasNext(); )
            if (agora - it.next().getValue() > ENTRE_CAMINHOS_MS) it.remove();
        if (porTexto.containsKey(n)) return new Resultado(Situacao.REPETIDA, ordem, quando);
        while (!cumpridas.isEmpty() && agora - cumpridas.peekFirst() > 3600_000L) cumpridas.pollFirst();
        if (cumpridas.size() >= MAX_POR_HORA) return new Resultado(Situacao.LIMITE, ordem, quando);
        cumpridas.addLast(agora);
        porTexto.put(n, agora);
        return new Resultado(Situacao.ORDEM, ordem, quando);
    }

    // ------------------------------------------------------------------ ordem lida na tela (chat do Claude aberto)
    /** Com o chat do Claude aberto a notificação não vem: a acessibilidade lê a tela e passa os textos aqui. */
    public static final long ESTAVEL_MS = 2500;
    /** A mesma ordem pela notificação e pela tela, dentro deste tempo, roda uma vez só. */
    public static final long ENTRE_CAMINHOS_MS = 3 * 60_000;
    private static final Map<String, Long> porTexto = new HashMap<>();
    private static String telaPacote;
    private static final Map<String, Integer> telaBase = new HashMap<>();
    private static final Map<String, long[]> telaEsperando = new HashMap<>();

    /**
     * Confere os textos da tela do app do Claude (de cima para baixo, sem o campo de digitar). Só vale mensagem que
     * aparece depois que o app abriu: o que já estava na tela ao abrir, ou que surge logo depois de uma rolagem
     * ({@code rolou}: mensagem antiga voltando à vista), entra como já visto. A ordem nova tem que ser a última com a
     * marca na tela e ficar parada {@link #ESTAVEL_MS} (o Claude escreve aos poucos; o começo não vale). Devolve a
     * ordem, o motivo de recusar, ou null quando não há nada novo (ou ainda está esperando parar: ver {@link #telaEsperando}).
     */
    public static synchronized Resultado conferirTela(String pacote, List<String> textos, boolean rolou, long agora) {
        if (!doClaude(pacote) || !ligado()) { telaPacote = null; telaBase.clear(); telaEsperando.clear(); return null; }
        Pattern forma = forma(marca());
        Map<String, Integer> conta = new HashMap<>();
        String ultima = null;
        for (String t : textos) {
            if (t == null) continue;
            String s = t.trim();
            if (s.regionMatches(true, 0, MARCA_RESPOSTA, 0, MARCA_RESPOSTA.length()) || !forma.matcher(s).find()) continue;
            conta.merge(s, 1, Integer::sum);
            ultima = s;
        }
        if (!pacote.equals(telaPacote)) {  // acabou de abrir: tudo que está na tela já é velho
            telaPacote = pacote; telaBase.clear(); telaBase.putAll(conta); telaEsperando.clear();
            return null;
        }
        telaEsperando.keySet().retainAll(conta.keySet());
        Resultado aviso = null;
        for (Map.Entry<String, Integer> e : conta.entrySet()) {
            int base = telaBase.getOrDefault(e.getKey(), 0);
            if (e.getValue() <= base) continue;
            if (rolou || !e.getKey().equals(ultima)) {  // voltou à vista rolando, ou não é a mais nova: só marca como vista
                telaBase.put(e.getKey(), e.getValue());
                telaEsperando.remove(e.getKey());
                if (!rolou) aviso = new Resultado(Situacao.ANTIGA, null, 0);
                continue;
            }
            long[] esp = telaEsperando.get(e.getKey());
            if (esp == null || esp[1] != e.getValue()) { telaEsperando.put(e.getKey(), new long[]{agora, e.getValue()}); continue; }
            if (agora - esp[0] < ESTAVEL_MS) continue;
            telaBase.put(e.getKey(), e.getValue());
            telaEsperando.remove(e.getKey());
            Matcher m = forma.matcher(e.getKey());
            m.find();
            String ordem = cortar(m.group(1));
            if (ordem.isEmpty()) return new Resultado(Situacao.VAZIA, null, 0);
            return aceitar(ordem, 0, agora);
        }
        return aviso;
    }

    /** Tem ordem na tela esperando parar de mudar? Aí a acessibilidade confere de novo daqui a pouco. */
    public static synchronized boolean telaEsperando() { return !telaEsperando.isEmpty(); }

    private static String normal(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim(); }

    private static void lembrar(String id) {
        vistas.addLast(id);
        while (vistas.size() > 200) vistas.pollFirst();
    }

    /** A ordem: até a primeira linha em branco, espaços juntos, no máximo {@link #MAX_ORDEM} letras. */
    static String cortar(String resto) {
        String r = resto == null ? "" : resto.split("\\n\\s*\\n", 2)[0];
        r = r.replaceAll("\\s+", " ").trim();
        return r.length() > MAX_ORDEM ? r.substring(0, MAX_ORDEM).trim() : r;
    }

    // ------------------------------------------------------------------ preparar a ordem para o cérebro
    /** "Responda aqui dizendo que...", "me responde aqui com...", "diz aqui...": a resposta já volta para o chat do
     *  Claude, então esse começo sai (antes "responda" caía no responder do WhatsApp e ela procurava um contato "aqui"). */
    private static final Pattern RESPONDA_AQUI = Pattern.compile(
            "^(?:por favor,?\\s+)?(?:me\\s+)?(?:responda|responde|responder|escreva|escreve|diga|diz|fala|fale|conte|conta)"
            + "(?:(?:\\s+(?:aqui|no chat|neste chat|nesse chat|nesta conversa|nessa conversa|pra mim|para mim|a mim|de volta))+"
            + "(?:\\s*[,:]\\s*|\\s+(?:dizendo|falando|contando|informando|com)\\s+|\\s+)"
            + "|\\s*[,:]\\s*|\\s+(?:dizendo|falando|contando|informando)\\s+)(?:(?:se|que)\\s+)?",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** A ordem sem o "responda aqui" do começo (ver {@link #RESPONDA_AQUI}). */
    public static String preparar(String ordem) {
        String o = ordem == null ? "" : ordem.trim();
        Matcher m = RESPONDA_AQUI.matcher(o);
        if (m.find() && m.end() < o.length()) o = o.substring(m.end()).trim();
        return o;
    }

    /** O que vai para a conversa: quem pede é o Claude e a resposta volta escrita para essa conversa. Sem as palavras
     *  que puxam as mensagens coletadas (mensagem, notificação, nomes de apps), para não misturar com a caixa. */
    public static String comContexto(String pergunta) {
        return "(Pedido do Claude, o assistente de IA de " + Identidade.dono("quem usa o celular")
                + ", escrito no app do Claude. Sua resposta volta escrita para essa conversa com o Claude: \"aqui\" é essa "
                + "conversa. Responda direto, com o resultado, sem usar outro app para responder.)\n" + pergunta;
    }

    /** O texto que vai de volta para o chat do Claude: sempre com a marca dela na frente, numa linha só por parágrafo. */
    public static String resposta(String texto) {
        String t = texto == null || texto.trim().isEmpty() ? "(sem resposta)" : texto.trim();
        if (t.length() > MAX_RESPOSTA) t = t.substring(0, MAX_RESPOSTA).trim() + "…";
        return MARCA_RESPOSTA + " " + t;
    }

    // ------------------------------------------------------------------ registro (cartão e diagnóstico)
    /** Guarda uma linha "dd/MM HH:mm ordem → resultado". As mais novas no fim. */
    public static synchronized void registrar(String linha, long agora) {
        String l = new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new Date(agora)) + "  " + linha;
        registro.addLast(l);
        while (registro.size() > 20) registro.pollFirst();
        try { Armazem.anexar(Armazem.memoria("ordens_claude.log"), l); } catch (RuntimeException e) { /* sem Android (teste) */ }
    }

    public static synchronized List<String> ultimas(int n) {
        List<String> out = new ArrayList<>(registro);
        return out.subList(Math.max(0, out.size() - n), out.size());
    }

    /** Frase curta do motivo para o diagnóstico. */
    public static String explicar(Situacao s) {
        switch (s) {
            case ORDEM: return "ordem aceita";
            case OUTRO_APP: return "ignorada: não veio de app do Claude";
            case PROPRIA: return "ignorada: é resposta da própria Safira";
            case DESLIGADO: return "ignorada: ordens do Claude desligadas";
            case VELHA: return "ignorada: mensagem com mais de 10 min";
            case REPETIDA: return "ignorada: já cumprida";
            case LIMITE: return "recusada: limite de " + MAX_POR_HORA + " por hora";
            case SEM_MARCA: return "ignorada: a marca não está no começo da mensagem";
            case VAZIA: return "ignorada: sem ordem depois da marca";
            case ANTIGA: return "ignorada: na tela, mas não é a mensagem mais nova";
            case CORTADA: return "ignorada: a notificação veio cortada (manda mais curta)";
            default: return "ignorada";
        }
    }

    /** Só para os testes. */
    static synchronized void zerar() { vistas.clear(); cumpridas.clear(); registro.clear(); porTexto.clear(); telaPacote = null; telaBase.clear(); telaEsperando.clear(); }
}
