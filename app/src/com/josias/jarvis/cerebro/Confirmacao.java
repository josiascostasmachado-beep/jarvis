package com.josias.jarvis.cerebro;

import java.security.SecureRandom;
import java.util.function.Supplier;

/**
 * Portão de confirmação: o que manda, paga ou apaga só roda depois que o Jorge toca em "Confirmar"
 * no cartão do Jarvis. "Sim" por voz não confirma (o microfone pode ouvir a TV ou outra pessoa);
 * só o envio de mensagem aceita também o código de voz ({@link CodigoVoz}).
 *
 * Um pedido por vez, com número aleatório e validade curta. Enquanto houver pedido esperando, o
 * Jarvis não mexe na tela (ver {@link #bloqueiaTela()}), para não poder tocar no próprio cartão.
 */
public final class Confirmacao {
    public static final long VALIDADE_MS = 60_000;
    private static final SecureRandom SORTEIO = new SecureRandom();

    public static final class Pedido {
        public final long id;
        public final String descricao;
        /** true só para enviar mensagem: aí o código de voz também confirma. */
        public final boolean porCodigo;
        final long criado;
        final Supplier<String> acao;
        Pedido(long id, String descricao, boolean porCodigo, long criado, Supplier<String> acao) {
            this.id = id; this.descricao = descricao; this.porCodigo = porCodigo; this.criado = criado; this.acao = acao;
        }
    }

    private static Pedido atual;

    private Confirmacao() { }

    // ------------------------------------------------------------------ o último clique (pedido do Jorge 26/12)
    /** Quem está pedindo agora. O que é sensível (pagar, mandar mensagem, irreversível, login) vai sempre até o último
     *  clique e esse clique fica no cartão, para ele revisar (pedido do Jorge 26/12: "deixa tudo pronto, restando apenas o
     *  último clique"); o resto ela faz direto, seja pedido dele ou ordem do Claude por notificação. */
    public enum Modo {
        /** Pedido sem dono conhecido (fora do cérebro): como sempre. */
        CARTAO,
        /** Pedido dele ou ordem do Claude: faz tudo, e só o último clique sensível vai para o cartão. */
        DIRETO,
        /** Autoanálise da madrugada: não faz o passo sensível e não mostra cartão (ninguém para tocar); só anota onde parou. */
        ENSAIO
    }

    /** O pedido em andamento é dele ou do Claude (voz, chat do app, rotina que ele criou, ordem por notificação). */
    private static volatile boolean doDono;
    /** O pedido em andamento é uma ordem do Claude: aí ela não digita senha (só a que o Jorge falou). */
    private static volatile boolean doClaude;
    private static volatile boolean ensaio;

    /** Marca de quem é o pedido que vai rodar; devolve a marca anterior (para restaurar no fim). */
    static boolean marcarDono(boolean dele) { boolean antes = doDono; doDono = dele; return antes; }
    static boolean marcarClaude(boolean sim) { boolean antes = doClaude; doClaude = sim; return antes; }
    /** Liga/desliga o ensaio (autoanálise); devolve o anterior. */
    static boolean marcarEnsaio(boolean sim) { boolean antes = ensaio; ensaio = sim; return antes; }

    public static Modo modo() {
        if (ensaio) return Modo.ENSAIO;
        return doDono ? Modo.DIRETO : Modo.CARTAO;
    }

    /** Pode digitar num campo de senha? Só num pedido dele (o agente só digita a senha que ele falou); o Entrar depois
     *  continua no cartão. */
    public static boolean podeDigitarSenha() { return modo() == Modo.DIRETO && !doClaude; }

    /** O que o cartão diz quando o resto já está feito. */
    static final String PRONTO = "Deixei tudo pronto, falta só o último toque: ";

    /** Roda já a ação no modo direto (sem cartão), protegendo de exceção como o {@link #confirmar}. */
    public static String fazerDireto(Supplier<String> acao) {
        try { return acao.get(); }
        catch (RuntimeException e) { return "Não consegui terminar: " + e.getMessage(); }
    }

    static final String ENSAIO_PAROU = "Na autoanálise eu não faço isso (mandar, pagar, apagar ou senha): parei antes de ";

    /** Guarda a ação (substitui um pedido anterior) e devolve o pedido para o cartão mostrar. */
    public static synchronized Pedido pedir(String descricao, boolean porCodigo, Supplier<String> acao, long agoraMs) {
        long id;
        do { id = SORTEIO.nextLong(); } while (id == 0);
        atual = new Pedido(id, descricao, porCodigo, agoraMs, acao);
        return atual;
    }

    /** O pedido esperando resposta, ou null (vencidos são descartados). */
    public static synchronized Pedido pendente(long agoraMs) {
        if (atual != null && agoraMs - atual.criado > VALIDADE_MS) atual = null;
        return atual;
    }

    /** Enquanto um pedido espera, nenhum toque, rolagem ou digitação do Jarvis é feito. */
    public static boolean bloqueiaTela() { return pendente(System.currentTimeMillis()) != null; }

    /**
     * Chamado pelo botão "Confirmar" do cartão (ou pelo código de voz certo, se o pedido aceita). Roda a ação se o número for o do pedido atual e
     * ainda estiver no prazo; o pedido sai da fila antes, para a ação poder mexer na tela.
     */
    public static String confirmar(long id, long agoraMs) {
        Pedido p;
        synchronized (Confirmacao.class) {
            p = pendente(agoraMs);
            if (p == null || p.id != id) return "Essa confirmação expirou; não fiz nada. Pede de novo.";
            atual = null;
        }
        try { return p.acao.get(); }
        catch (RuntimeException e) { return "Não consegui terminar: " + e.getMessage(); }
    }

    /** Botão "Cancelar", fim do prazo ou "cancela" por voz. true se havia algo esperando. */
    public static synchronized boolean cancelar() {
        boolean havia = atual != null;
        atual = null;
        return havia;
    }
}
