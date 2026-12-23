package com.josias.jarvis.cerebro;

import java.util.List;
import java.util.regex.Matcher;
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

    /** Sinal de que ele aceita ou manda fazer: sim, pode, faz, quero, exatamente, dar sequência, ou um verbo de ação
     *  ("apaga", "digita", "abre"...). Caso real (22/12): "por favor pode dar sequência", "exatamente isso pode fazer isso",
     *  "eu quero isso", "tu vai apagar o que tá na barra" e "eu quero que tu apague..." não contavam e ela perguntava de novo. */
    private static final Pattern ACEITA = Pattern.compile(
            "\\b(?:sim|pode|podes|claro|bora|isso mesmo|isso ai|ok|okay|faz|faca|fazer|faze|manda|mandar|quero|queria|aham|uhum|beleza|blz|vai|"
            + "fechado|yes|positivo|afirmativo|vamos|exatamente|exato|sequencia|prossegue|prossiga|continua|continue|segue|siga|certo)\\b"
            + "|\\b(?:apag|digit|escrev|abr[aei]|abrir|coloc|toc|mand|envi|procur|pesquis|busc|lig|deslig|entr|fech|limp|tir|bot|"
            + "segu|prossig|execut|resolv)\\w*");
    private static final Pattern NEGA = Pattern.compile(
            "\\b(?:nao|nem|nunca|esper\\w*|esquece|cancela|cancele|jamais|talvez)\\b|\\bpode ser\\b|^(?:para|pare|deixa)\\b|\\bdeixa (?:pra la|quieto)\\b|\\bpara de\\b"
            + "|\\bdepois (?:eu|a gente|vemos|ve|voce)\\b|\\b(?:obrigad\\w*|valeu)\\b");
    /** Pergunta dele (e não resposta à oferta): "por que no emulador?", "o que é isso?". Com verbo de ação dentro, vale a ação. */
    private static final Pattern PERGUNTA = Pattern.compile("^(?:por que|porque|pq|como|quando|onde|qual|quais|quem|sera|o que|cade)\\b");
    private static final Pattern MANDA_FAZER = Pattern.compile("\\b(?:faz|faca|fazer|pode|abre|abra|apaga|apague|digita|digite|manda|coloca|toca)\\b");
    /** Máximo de palavras numa resposta à oferta dela. */
    static final int PALAVRAS_RESPOSTA = 30;

    /** A fala aceita a oferta dela (ou manda fazer)? Sem negação, sem agradecimento, sem ser pergunta, e com um sinal de
     *  sim ou de ação; uma palavra ou duas soltas também (ela ofereceu e ele respondeu curto). */
    public static boolean ehConfirmacao(String texto) {
        if (texto == null) return false;
        String bruto = texto.trim();
        String t = Texto.normalizar(bruto).replaceFirst("^(?:" + Cerebro.NOMES + "\\s+)", "");
        if (t.isEmpty() || NEGA.matcher(t).find()) return false;
        int palavras = t.split("\\s+").length;
        if (palavras > PALAVRAS_RESPOSTA) return false;
        boolean manda = MANDA_FAZER.matcher(t).find();
        if ((bruto.endsWith("?") || PERGUNTA.matcher(t).find()) && !manda) return false;
        return ACEITA.matcher(t).find() || palavras <= 2;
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

    /** A última resposta dela, se foi há pouco (até {@link #JANELA_MS}); null se não. */
    static String ultimaResposta(List<Memoria.Troca> recentes, long agora) {
        if (recentes == null) return null;
        for (int i = recentes.size() - 1; i >= 0; i--) {
            Memoria.Troca t = recentes.get(i);
            if (t.rotina()) continue;
            if (t.quando <= 0 || agora - t.quando > JANELA_MS) return null;
            return t.resposta;
        }
        return null;
    }

    /** A resposta dele vem logo depois de uma oferta dela e aceita? {@code recentes} na ordem do histórico. */
    static boolean confirma(String texto, List<Memoria.Troca> recentes, long agora) {
        if (!ehConfirmacao(texto)) return false;
        if (pendente(agora) != null) return true;
        return falaDeAcao(ultimaResposta(recentes, agora));  // só a última resposta dela conta
    }

    private static final Pattern QUER_QUE_EU = Pattern.compile("(?i)\\bquer que eu ([^?.!]{3,240})\\?");

    /** O que ela ofereceu na última resposta ("Quer que eu apague o texto da barra?" -> "apague o texto da barra"), ou null. */
    static String pedidoDaOferta(String resposta) {
        if (resposta == null) return null;
        Matcher m = QUER_QUE_EU.matcher(resposta);
        String achado = null;
        while (m.find()) achado = m.group(1).trim();
        if (achado == null || achado.matches("(?i)fa[cç]a isso(?: agora)?(?: no celular)?")) return null;  // "Quer que eu faça isso?" não diz o quê
        return achado;
    }

    /** A ação a fazer agora porque ele aceitou a oferta: a marca guardada ou o que ela ofereceu na pergunta; null se não aceitou. */
    static String acaoAceita(String texto, List<Memoria.Troca> recentes, long agora) {
        if (!confirma(texto, recentes, agora)) return null;
        String p = pendente(agora);
        return p != null ? p : pedidoDaOferta(ultimaResposta(recentes, agora));
    }

    /** Texto entre aspas (“…”, "…" ou «…»), de pelo menos 12 letras. */
    private static final Pattern ENTRE_ASPAS = Pattern.compile("[\u201c\"\u00ab]([^\u201d\"\u00bb]{12,4000})[\u201d\"\u00bb]");
    private static final Pattern ROTULO = Pattern.compile("(?is)^.*?\\b(?:manda isso|envia isso|escreve isso|digita isso|o texto(?: [eé])?|a mensagem(?: [eé])?|fica assim|segue)\\s*:\\s*(.{12,})$");

    /** O texto que ela escreveu antes para ele mandar ou digitar ("Manda isso: “Claude, analise…”"): o mais recente
     *  entre aspas, ou o que vem depois de "Manda isso:"; null se nas últimas respostas não tem. */
    static String textoParaDigitar(List<String> respostas) {
        if (respostas == null) return null;
        for (int i = respostas.size() - 1; i >= 0; i--) {
            String r = respostas.get(i);
            if (r == null) continue;
            Matcher m = ENTRE_ASPAS.matcher(r);
            String maior = null;
            while (m.find()) if (maior == null || m.group(1).length() > maior.length()) maior = m.group(1);
            if (maior != null) return maior.trim();
            Matcher rot = ROTULO.matcher(r.trim());
            if (rot.find()) return rot.group(1).trim();
        }
        return null;
    }

    /** As últimas respostas dela (até 30 min, sem as rotinas), da mais velha para a mais nova. */
    static List<String> respostasRecentes() {
        List<Memoria.Troca> h = historico();
        List<String> out = new java.util.ArrayList<>();
        if (h == null) return out;
        long agora = System.currentTimeMillis();
        for (Memoria.Troca t : h) if (!t.rotina() && t.quando > 0 && agora - t.quando <= 30 * 60_000L) out.add(t.resposta);
        return out;
    }

    private static List<Memoria.Troca> historico() {
        try { return Memoria.trocas(5); } catch (RuntimeException e) { return null; }
    }

    /** Com o histórico de verdade (no celular). */
    public static boolean confirmaAgora(String texto) { return confirma(texto, historico(), System.currentTimeMillis()); }

    public static String acaoAceitaAgora(String texto) { return acaoAceita(texto, historico(), System.currentTimeMillis()); }

    /** Vai junto da mensagem dele quando ela não vai mexer no celular agora. */
    static final String AVISO_SEM_ACAO = "(Esta mensagem não parece um pedido para mexer no celular: não diga que vai abrir, tocar ou "
            + "fazer algo. Se achar que ele quer uma ação, pergunte uma vez, curto, dizendo o quê; se ele já disse sim antes, faça.)";
    /** Vai junto quando a mensagem dele pede uma ação. */
    static final String AVISO_COM_ACAO = "(Ele está pedindo uma ação: se para isso precisa ver ou fazer algo no celular, "
            + "faça agora com [tela:pedido completo]. Você consegue mexer na tela: não diga que não consegue, não recuse e não pergunte de novo.)";
    /** Vai junto quando ele respondeu sim à oferta dela. */
    static final String AVISO_ACEITOU = "(Ele respondeu sim ao que você ofereceu na sua última mensagem. Faça agora, com [tela:pedido completo], "
            + "o que você ofereceu: não pergunte de novo, não recuse e não diga que não consegue.)";
}
