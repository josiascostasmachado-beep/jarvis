package com.josias.jarvis.cerebro;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * O que a tela de chat (ChatActivity) mostra: as conversas do histórico (por voz e por texto) e as mensagens escritas
 * agora que ainda não chegaram ao histórico (esperando resposta, ou respostas que não são guardadas, como "Demorei
 * demais"). Só monta a lista; quem desenha é a tela. Sem Android aqui, para testar fora do celular.
 */
public final class Chat {
    private Chat() { }

    /** Quantas trocas do histórico a tela mostra. */
    public static final int MOSTRAR = 80;
    /** O que aparece no lugar do código de voz (nunca mostrado nem guardado). */
    public static final String CODIGO_ESCONDIDO = "(código de voz)";
    static final String CODIGO_NO_HISTORICO = "(falei o código de voz)";

    public enum Tipo { DIA, ELE, ELA, PENSANDO }

    public static final class Item {
        public final Tipo tipo;
        public final String texto, rotulo;
        Item(Tipo tipo, String texto, String rotulo) { this.tipo = tipo; this.texto = texto; this.rotulo = rotulo; }
        @Override public String toString() { return tipo + "|" + texto + "|" + rotulo; }
    }

    /** Uma mensagem escrita nesta tela: {@code resposta} null enquanto a Safira pensa. */
    public static final class Enviada {
        public final String texto;
        public final long quando;
        public volatile String resposta;
        public volatile long respondidaEm;
        public Enviada(String texto, long quando) { this.texto = texto; this.quando = quando; }
    }

    /** Já está no histórico? A pergunta guardada vem sem "Safira," do começo; o código vira o aviso fixo. */
    static boolean noHistorico(Enviada e, List<Memoria.Troca> trocas) {
        boolean codigo = Cerebro.ehCodigo(e.texto);
        String escrito = Texto.normalizar(e.texto);
        for (Memoria.Troca t : trocas) {
            if (t.quando < e.quando - 2000) continue;
            if (codigo ? t.pergunta.startsWith(CODIGO_NO_HISTORICO) : !t.pergunta.isEmpty() && escrito.endsWith(Texto.normalizar(t.pergunta)))
                return true;
        }
        return false;
    }

    /** Monta a conversa em ordem: separador do dia, balões dele (com a hora e "por voz" quando foi falado) e dela.
     *  As trocas que a Safira fez sozinha (rotinas das tarefas) ficam de fora: ele não pediu nada ali. */
    public static List<Item> montar(List<Memoria.Troca> trocas, List<Enviada> enviadas, long agora, ZoneId fuso) {
        List<long[]> ordem = new ArrayList<>();   // {quando, índice; negativo = enviada}
        List<Memoria.Troca> visiveis = new ArrayList<>();
        for (Memoria.Troca t : trocas) if (!t.rotina()) visiveis.add(t);
        for (int i = 0; i < visiveis.size(); i++) ordem.add(new long[]{visiveis.get(i).quando, i});
        for (int i = 0; i < enviadas.size(); i++)
            if (!noHistorico(enviadas.get(i), trocas)) ordem.add(new long[]{enviadas.get(i).quando, -1 - i});
        ordem.sort((a, b) -> Long.compare(a[0], b[0]));   // estável: o histórico (já em ordem) mantém a ordem dele

        List<Item> itens = new ArrayList<>();
        LocalDate ultimoDia = null;
        for (long[] o : ordem) {
            long quando = o[0];
            if (quando > 0) {
                LocalDate d = Instant.ofEpochMilli(quando).atZone(fuso).toLocalDate();
                if (!d.equals(ultimoDia)) { itens.add(new Item(Tipo.DIA, dia(quando, agora, fuso), "")); ultimoDia = d; }
            }
            String h = quando > 0 ? hora(quando, fuso) : "";
            if (o[1] >= 0) {
                Memoria.Troca t = visiveis.get((int) o[1]);
                boolean porTexto = Cerebro.CANAL_TEXTO.equals(t.via), claude = Cerebro.CANAL_CLAUDE.equals(t.via);
                String pergunta = t.pergunta.startsWith(CODIGO_NO_HISTORICO) ? CODIGO_ESCONDIDO : t.pergunta;
                itens.add(new Item(Tipo.ELE, pergunta, porTexto || h.isEmpty() ? h : h + (claude ? " · ordem do Claude" : " · por voz")));
                itens.add(new Item(Tipo.ELA, t.resposta, t.acao() ? "fez no celular" : ""));
            } else {
                Enviada e = enviadas.get((int) (-1 - o[1]));
                itens.add(new Item(Tipo.ELE, Cerebro.ehCodigo(e.texto) ? CODIGO_ESCONDIDO : e.texto, h));
                String r = e.resposta;
                itens.add(r == null ? new Item(Tipo.PENSANDO, Identidade.nome() + " está pensando…", "") : new Item(Tipo.ELA, r, ""));
            }
        }
        return itens;
    }

    /** "Hoje", "Ontem" ou "14/12" (com o ano se for de outro ano). */
    public static String dia(long quando, long agora, ZoneId fuso) {
        LocalDate d = Instant.ofEpochMilli(quando).atZone(fuso).toLocalDate();
        LocalDate hoje = Instant.ofEpochMilli(agora).atZone(fuso).toLocalDate();
        if (d.equals(hoje)) return "Hoje";
        if (d.equals(hoje.minusDays(1))) return "Ontem";
        return d.getYear() == hoje.getYear() ? String.format(Locale.ROOT, "%02d/%02d", d.getDayOfMonth(), d.getMonthValue())
                : String.format(Locale.ROOT, "%02d/%02d/%d", d.getDayOfMonth(), d.getMonthValue(), d.getYear());
    }

    public static String hora(long quando, ZoneId fuso) {
        ZonedDateTime z = Instant.ofEpochMilli(quando).atZone(fuso);
        return String.format(Locale.ROOT, "%02d:%02d", z.getHour(), z.getMinute());
    }
}
