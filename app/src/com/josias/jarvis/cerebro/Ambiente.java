package com.josias.jarvis.cerebro;

import android.content.Context;

/** O que o cérebro precisa do app (serviço da bolha) para falar, mostrar estado e saber se o celular está bloqueado. */
public interface Ambiente {
    Context contexto();

    /** true bloqueado (ou tela apagada), false liberado, null se não deu para saber. */
    Boolean bloqueado();

    /** Estado da bolha: "ouvindo", "pensando", "falando" ou "espera". */
    void estado(String nome);

    /** Enfileira a fala (não bloqueia). */
    void falar(String texto);

    /** Espera a fala enfileirada terminar (ou o limite de tempo). */
    void aguardarFala(long limiteMs);

    /** Aviso de ação confirmada na bolha. */
    void executado(String mensagem);

    /** Mostra o cartão com "Confirmar" e "Cancelar"; só o toque do Jorge em "Confirmar" roda a ação. */
    void pedirConfirmacao(Confirmacao.Pedido pedido);

    /** Passo atual do agente de tela, para a bolha (texto curto, por exemplo "3/25 · tocando em Buscar"). */
    default void passo(String texto) { }

    /** O agente de tela terminou (concluiu, parou, esperou confirmação ou desistiu): a bolha volta ao normal. */
    default void agenteTerminou() { }

    /** Desbloqueio por voz (código e/ou voz do Jorge) antes de um pedido dele por voz com o celular bloqueado.
     *  null: não está configurado (nem tentou); true: abriu; false: não abriu (o motivo já foi falado). */
    default Boolean desbloquearPorVoz() { return null; }

    /** Ele cortou a fala desta resposta dizendo o nome: o resto não é falado (a conversa pode parar de esperar). */
    default boolean cortada() { return false; }

    /** Linha no diagnóstico do cartão Chamar a Safira. */
    default void diag(String linha) { }

    /** Pausa a escuta da palavra de ativação (como o toque longo). */
    void pausarEscuta();
}
