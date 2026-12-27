package com.josias.jarvis.cerebro;

import java.util.List;

/** As "mãos e olhos" do Jarvis na tela: hoje implementado pelo serviço de acessibilidade (ver ../JarvisAcessibilidade.java).
 *  Substitui o que o rish/Shizuku fazia (uiautomator, input tap/swipe/keyevent, dumpsys window). */
public interface Controle {
    final class Elemento {
        public final String texto;
        public final int x, y;
        public final String origem;  // "text" ou "content-desc"
        public Elemento(String texto, int x, int y, String origem) { this.texto = texto; this.x = x; this.y = y; this.origem = origem; }
        @Override public String toString() { return "{" + texto + " @" + x + "," + y + " " + origem + "}"; }
    }

    /** Um nó da árvore de acessibilidade com o que o agente de tela precisa: texto, tipo e onde tocar. */
    final class No {
        /** "botao", "campo", "interruptor" ou "texto". */
        public final String tipo;
        public final String texto;
        public final int x, y;
        /** Campo: está vazio (só mostra a dica)? Interruptor: está ligado? */
        public final boolean vazio, ligado;
        /** Campo de senha: o agente nunca digita nem lê o conteúdo. */
        public final boolean senha;
        public No(String tipo, String texto, int x, int y, boolean vazio, boolean ligado, boolean senha) {
            this.tipo = tipo; this.texto = texto; this.x = x; this.y = y; this.vazio = vazio; this.ligado = ligado; this.senha = senha;
        }
        @Override public String toString() { return tipo + " \"" + texto + "\" @" + x + "," + y; }
    }

    /** Árvore para o agente de tela. Sem implementação própria, deriva de {@link #lerTela()} (tudo vira "texto"). */
    default List<No> lerNos() {
        List<No> out = new java.util.ArrayList<>();
        for (Elemento e : lerTela()) out.add(new No("texto", e.texto, e.x, e.y, false, false, false));
        return out;
    }

    /** Aperta o "enter"/buscar do teclado no campo em foco. */
    default boolean enter() { return false; }

    /** Toque longo (segurar ~0,7 s) no ponto: abre o menu de um item, seleciona uma mensagem. */
    default boolean segurar(int x, int y) { return false; }

    /** Troca todo o texto do campo em foco por {@code texto} (editar em vez de acrescentar). Nunca em campo de senha. */
    default boolean substituirTexto(String texto) { return false; }

    /** O serviço de acessibilidade está ligado e conectado? */
    boolean disponivel();

    /** Elementos com texto ou descrição na tela, na ordem da árvore. RuntimeException se não deu para ler. */
    List<Elemento> lerTela();

    /** "pacote/Classe" da janela em foco, ou "" se não souber. */
    String foco();

    boolean tocar(int x, int y);

    boolean deslizar(int x1, int y1, int x2, int y2, int ms);

    boolean voltar();

    boolean home();

    /** Escreve no campo de texto em foco (acrescenta ao que já está lá). Nunca em campo de senha. */
    boolean digitar(String texto);

    /** Abre o app pelo pacote (intent de lançador). */
    boolean abrir(String pacote);

    /** Abre o endereço https no navegador {@code pacote} (null = o que o Android escolher). */
    default boolean abrirUrl(String url, String pacote) { return false; }

    /** Pede ao Android (e ao Chrome/Brave) a árvore completa das páginas da web enquanto ela trabalha, e volta ao modo leve
     *  no fim. Caso real 27/12: no Brave a acessibilidade só mostrava a barra do navegador, sem o conteúdo da página, porque o
     *  Chromium só monta o conteúdo para serviços que pedem mais eventos. */
    default void webCompleto(boolean sim) { }

    /** Abre o painel de Wi-Fi do sistema. */
    boolean abrirPainelWifi();

    /** Procura um interruptor cujo nome (ou o do pai) contém {@code contem} e o deixa em {@code ligar}.
     *  -1 não achou, 0 já estava assim, 1 tocou. */
    int alternarSwitch(String contem, boolean ligar);

    /** Abre a aba de configurações rápidas (a que desce no canto superior direito), toca no botão com um dos {@code nomes}
     *  para deixá-lo em {@code ligar} e fecha a aba. -1 não achou, 0 já estava assim, 1 tocou. Último recurso dos
     *  {@link Ajustes}: a API e o shell vêm antes. */
    default int blocoRapido(String[] nomes, boolean ligar) { return -1; }

    int largura();

    int altura();
}
