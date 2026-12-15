package com.josias.jarvis.cerebro;

import java.util.ArrayList;
import java.util.List;

/**
 * Resume a árvore de acessibilidade da tela em texto curto e numerado, para o agente de tela mandar ao modelo.
 * Cada linha tem um índice [n]; a ação "tocar" do modelo devolve esse índice e {@link #no(int)} acha o nó.
 * Ordem da árvore preservada; se passar do limite, ficam os botões, campos e interruptores primeiro e os textos
 * soltos preenchem o que sobrar. Campos de senha nunca mostram conteúdo.
 */
public final class ResumoTela {
    public static final int MAX_ITENS = 60;
    public static final int MAX_TEXTO = 70;

    public final String texto;
    /** O nó de cada linha: o de índice n está em {@code nos.get(n - 1)}. */
    public final List<Controle.No> nos;
    /** A árvore veio sem nada que dê para ler ou tocar (jogo, canvas, tela de vídeo)? */
    public final boolean vazia;

    private ResumoTela(String texto, List<Controle.No> nos, boolean vazia) { this.texto = texto; this.nos = nos; this.vazia = vazia; }

    /** O nó do índice mostrado ao modelo, ou null se não existe nesta tela. */
    public Controle.No no(int indice) { return indice >= 1 && indice <= nos.size() ? nos.get(indice - 1) : null; }

    static boolean interativo(Controle.No n) { return !n.tipo.equals("texto"); }

    static String cortar(String s) {
        s = s.replaceAll("\\s+", " ").replace("\"", "'").trim();
        return s.length() <= MAX_TEXTO ? s : s.substring(0, MAX_TEXTO - 1) + "…";
    }

    public static ResumoTela de(String foco, List<Controle.No> arvore) {
        // tira repetidos (o mesmo texto no mesmo lugar, como o pai e o filho da árvore) e o que não tem o que mostrar
        List<Controle.No> unicos = new ArrayList<>();
        for (Controle.No n : arvore) {
            if (n.texto.trim().isEmpty() && !n.tipo.equals("campo")) continue;
            boolean repetido = false;
            for (int i = unicos.size() - 1; i >= 0 && i >= unicos.size() - 3; i--) {
                Controle.No u = unicos.get(i);
                if (u.texto.equals(n.texto) && Math.abs(u.x - n.x) <= 12 && Math.abs(u.y - n.y) <= 12) { repetido = true; break; }
            }
            if (!repetido) unicos.add(n);
        }
        // passou do limite: botões e campos ficam, os textos soltos preenchem o resto, tudo na ordem da tela
        boolean[] fica = new boolean[unicos.size()];
        int livres = MAX_ITENS;
        for (int i = 0; i < fica.length && livres > 0; i++) if (interativo(unicos.get(i))) { fica[i] = true; livres--; }
        for (int i = 0; i < fica.length && livres > 0; i++) if (!fica[i]) { fica[i] = true; livres--; }
        List<Controle.No> nos = new ArrayList<>();
        for (int i = 0; i < fica.length; i++) if (fica[i]) nos.add(unicos.get(i));

        boolean algoUtil = false;
        for (Controle.No n : nos) if (interativo(n) || !n.texto.isEmpty()) { algoUtil = true; break; }
        boolean vazia = nos.isEmpty() || (!algoUtil);
        // quase vazia: um único texto solto e nada para tocar (um contador de FPS num jogo, por exemplo)
        boolean algoTocavel = false;
        for (Controle.No n : nos) if (interativo(n)) algoTocavel = true;
        if (!algoTocavel && nos.size() <= 1) vazia = true;

        StringBuilder sb = new StringBuilder();
        sb.append("App em foco: ").append(foco == null || foco.isEmpty() ? "desconhecido" : foco.replaceAll("/.*$", "")).append('\n');
        if (nos.isEmpty()) sb.append("(a árvore da tela veio vazia)\n");
        for (int i = 0; i < nos.size(); i++) {
            Controle.No n = nos.get(i);
            sb.append('[').append(i + 1).append("] ");
            switch (n.tipo) {
                case "botao": sb.append("botão \"").append(cortar(n.texto)).append('"'); break;
                case "interruptor": sb.append("interruptor \"").append(cortar(n.texto)).append("\" (").append(n.ligado ? "ligado" : "desligado").append(')'); break;
                case "campo":
                    if (n.senha) sb.append("campo de senha (oculto)");
                    else if (n.vazio) sb.append("campo vazio \"").append(cortar(n.texto)).append('"');
                    else sb.append("campo com \"").append(cortar(n.texto)).append('"');
                    break;
                default: sb.append("texto \"").append(cortar(n.texto)).append('"');
            }
            sb.append('\n');
        }
        return new ResumoTela(sb.toString(), nos, vazia);
    }
}
