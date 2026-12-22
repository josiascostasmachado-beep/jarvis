package com.josias.jarvis.cerebro;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Oferta de ação da Safira e o "pode" dele logo depois. Quando ela fala em fazer algo no celular sem ele ter pedido
 *  ("Vou abrir sua playlist?", ou a marca [tela:] barrada), um sim curto na mensagem seguinte ("por favor pode fazer
 *  isso", "sim, faz", "pode") conta como pedido daquela ação. Caso real (22/12): "por favor pode fazer isso" não
 *  contava, e ela dizia que não conseguia mexer na tela. */
public final class Oferta {
    private Oferta() { }

    /** Quanto tempo o "pode" dele vale depois da oferta dela. */
    static final long JANELA_MS = 10 * 60 * 1000L;
    /** Máximo de palavras num sim curto. */
    static final int PALAVRAS_MAX = 10;

    private static volatile String pendente;
    private static volatile long quando;

    /** Palavras que podem aparecer num sim curto; ao menos uma de {@link #FORTES} precisa estar lá. */
    private static final Set<String> PERMITIDAS = new HashSet<>(Arrays.asList(
            "sim", "pode", "podes", "claro", "bora", "isso", "ok", "okay", "faz", "faca", "fazer", "faze", "manda", "mandar", "quero",
            "aham", "uhum", "beleza", "blz", "vai", "por", "favor", "pfv", "ai", "mesmo", "la", "entao", "agora", "ja", "filha", "amor",
            "linda", "com", "certeza", "pra", "mim", "o", "a", "e", "ir", "abre", "abrir", "coloca", "colocar", "toca", "tocar", "essa",
            "esse", "isto", "ela", "ele", "tudo", "certo", "fechado", "show", "perfeito", "yes", "s", "logo", "seguir", "segue", "continua",
            "voce", "vc", "consegue", "tambem", "tb", "obvio", "lógico", "logico", "positivo", "afirmativo", "porfavor", "nos", "vamos"));
    private static final Set<String> FORTES = new HashSet<>(Arrays.asList(
            "sim", "pode", "podes", "claro", "bora", "isso", "ok", "okay", "faz", "faca", "fazer", "faze", "manda", "mandar", "quero",
            "aham", "uhum", "beleza", "blz", "vai", "abre", "abrir", "coloca", "colocar", "toca", "tocar", "fechado", "yes", "s",
            "positivo", "afirmativo", "vamos", "segue", "continua"));
    private static final Pattern NEGA = Pattern.compile("\\b(?:nao|nem|nunca|espera|depois|deixa|esquece|cancela|para)\\b");

    /** A fala é um sim curto ("por favor pode fazer isso", "sim, faz", "pode")? Com negação ou palavra fora da lista, não. */
    public static boolean ehConfirmacao(String texto) {
        if (texto == null) return false;
        String t = Texto.normalizar(texto).replaceFirst("^(?:" + Cerebro.NOMES + "\\s+)", "");
        if (t.isEmpty() || NEGA.matcher(t).find()) return false;
        String[] ps = t.split("\\s+");
        if (ps.length > PALAVRAS_MAX) return false;
        boolean forte = false;
        for (String p : ps) {
            if (!PERMITIDAS.contains(p)) return false;
            if (FORTES.contains(p)) forte = true;
        }
        return forte;
    }

    /** A resposta dela fala em fazer algo no celular (oferece, pergunta ou promete)? */
    private static final Pattern FALA_DE_ACAO = Pattern.compile(
            "\\bquer que eu\\b|\\b(?:posso|vou|deixa eu|ja)\\s+(?:te\\s+)?(?:abrir|abro|colocar|coloco|tocar|toco|procurar|procuro|fazer|faco|mexer|mandar|mando|"
            + "ver|ligar|desligar|pesquisar|buscar|botar|por|pausar|pular|ler)\\b|\\be so (?:dizer|pedir|falar)\\b|\\bfaco isso\\b");

    static boolean falaDeAcao(String resposta) { return resposta != null && FALA_DE_ACAO.matcher(Texto.normalizar(resposta)).find(); }

    /** Ela ofereceu (marca [tela:] barrada): guarda o pedido para o "pode" dele. */
    static void guardar(String pedido, long agora) { pendente = pedido; quando = agora; }

    static void limpar() { pendente = null; quando = 0; }

    /** O pedido oferecido há pouco (até {@link #JANELA_MS}), ou null. */
    static String pendente(long agora) {
        String p = pendente;
        return p != null && agora - quando <= JANELA_MS ? p : null;
    }

    /** O sim curto dele vem logo depois de uma oferta dela? {@code recentes} na ordem do histórico. */
    static boolean confirma(String texto, List<Memoria.Troca> recentes, long agora) {
        if (!ehConfirmacao(texto)) return false;
        if (pendente(agora) != null) return true;
        if (recentes == null) return false;
        for (int i = recentes.size() - 1; i >= 0; i--) {
            Memoria.Troca t = recentes.get(i);
            if (t.rotina()) continue;
            if (t.quando <= 0 || agora - t.quando > JANELA_MS) return false;
            return falaDeAcao(t.resposta);  // só a última resposta dela conta
        }
        return false;
    }

    /** Com o histórico de verdade (no celular). */
    public static boolean confirmaAgora(String texto) {
        List<Memoria.Troca> r;
        try { r = Memoria.trocas(5); } catch (RuntimeException e) { r = null; }
        return confirma(texto, r, System.currentTimeMillis());
    }

    /** Vai junto da mensagem dele quando ela não vai mexer no celular agora. */
    static final String AVISO_SEM_ACAO = "(Esta mensagem não é um pedido para mexer no celular: não marque [tela:] e não diga que vai "
            + "abrir, tocar ou fazer algo. Se achar que ele quer uma ação, pergunte em poucas palavras se ele quer que você faça, dizendo o quê.)";
    /** Vai junto quando a mensagem dele pede (ou confirma) uma ação. */
    static final String AVISO_COM_ACAO = "(Ele está pedindo ou confirmando uma ação: se para isso precisa ver ou fazer algo no celular, "
            + "faça agora com [tela:pedido completo]. Você consegue mexer na tela: não diga que não consegue nem peça de novo.)";
}
