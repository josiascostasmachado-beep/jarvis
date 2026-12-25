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

    // ------------------------------------------------------------------ sem cartão (pedido do Jorge 25/12)
    /** Como tratar agora um passo que mandaria, pagaria, apagaria ou mexeria em senha. */
    public enum Modo {
        /** Mostra o cartão e espera o Confirmar (como sempre foi). */
        CARTAO,
        /** Faz na hora: o pedido é dele e "Fazer sem confirmar" está ligado. */
        DIRETO,
        /** Autoanálise da madrugada: não faz e não mostra cartão (ninguém para tocar); só anota onde parou. */
        ENSAIO
    }

    /** "Fazer sem confirmar" (cartão Autonomia). No celular começa ligado (pedido do Jorge 25/12: "o que eu peço seja feito,
     *  sem pedir permissão"); fora do celular (testes) começa desligado. */
    private static volatile boolean semCartao;
    /** O pedido em andamento é dele: voz, chat do app ou rotina que ele criou. Ordem do Claude e autoanálise não são. */
    private static volatile boolean doDono;
    private static volatile boolean ensaio;

    public static void ligarSemCartao(boolean sim) { semCartao = sim; }
    public static boolean semCartaoLigado() { return semCartao; }

    /** Marca de quem é o pedido que vai rodar; devolve a marca anterior (para restaurar no fim). */
    static boolean marcarDono(boolean dele) { boolean antes = doDono; doDono = dele; return antes; }
    /** Liga/desliga o ensaio (autoanálise); devolve o anterior. */
    static boolean marcarEnsaio(boolean sim) { boolean antes = ensaio; ensaio = sim; return antes; }

    public static Modo modo() {
        if (ensaio) return Modo.ENSAIO;
        return semCartao && doDono ? Modo.DIRETO : Modo.CARTAO;
    }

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
