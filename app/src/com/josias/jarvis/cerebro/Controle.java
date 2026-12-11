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

    /** Escreve no campo de texto em foco (acrescenta ao que já está lá). */
    boolean digitar(String texto);

    /** Abre o app pelo pacote (intent de lançador). */
    boolean abrir(String pacote);

    /** Abre o painel de Wi-Fi do sistema. */
    boolean abrirPainelWifi();

    /** Procura um interruptor cujo nome (ou o do pai) contém {@code contem} e o deixa em {@code ligar}.
     *  -1 não achou, 0 já estava assim, 1 tocou. */
    int alternarSwitch(String contem, boolean ligar);

    int largura();

    int altura();
}
