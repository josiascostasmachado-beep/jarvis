package com.josias.jarvis.cerebro;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Tira o fundo liso de uma imagem de roupa (a que o Josias põe pela galeria, gerada com fundo cinza ou branco): pinta de
 * transparente tudo o que encosta na borda e tem a cor do fundo, com a beirada suave. Sem Android: trabalha nos pixels
 * ARGB (o cartão lê e grava o Bitmap). Se a imagem já tem transparência ou o fundo não é liso, não mexe.
 */
public final class RecorteFundo {
    private RecorteFundo() { }

    /** Já tem transparência de verdade (pelo menos 2% dos pixels quase invisíveis)? */
    public static boolean temTransparencia(int[] px) {
        int n = 0;
        for (int p : px) if ((p >>> 24) < 16) n++;
        return n > px.length / 50;
    }

    static int dist(int a, int b) {
        int dr = ((a >> 16) & 255) - ((b >> 16) & 255), dg = ((a >> 8) & 255) - ((b >> 8) & 255), db = (a & 255) - (b & 255);
        return (int) Math.sqrt(dr * dr + dg * dg + db * db);
    }

    /** A cor do fundo: a mediana de cada canal na borda; null se a borda não é lisa (menos de 70% perto dela). */
    static Integer corDaBorda(int[] px, int w, int h) {
        int n = 2 * w + 2 * h;
        int[] r = new int[n], g = new int[n], b = new int[n], borda = new int[n];
        int k = 0;
        for (int x = 0; x < w; x++) { borda[k++] = px[x]; borda[k++] = px[(h - 1) * w + x]; }
        for (int y = 0; y < h; y++) { borda[k++] = px[y * w]; borda[k++] = px[y * w + w - 1]; }
        for (int i = 0; i < n; i++) { r[i] = (borda[i] >> 16) & 255; g[i] = (borda[i] >> 8) & 255; b[i] = borda[i] & 255; }
        Arrays.sort(r); Arrays.sort(g); Arrays.sort(b);
        int cor = 0xFF000000 | (r[n / 2] << 16) | (g[n / 2] << 8) | b[n / 2];
        int perto = 0;
        for (int p : borda) if (dist(p, cor) <= TOL) perto++;
        return perto * 10 >= n * 7 ? cor : null;
    }

    static final int TOL = 38, BEIRA = 70;

    /** Recorta o fundo no lugar. Devolve quantos pixels ficaram transparentes (0 se não mexeu). */
    public static int recortar(int[] px, int w, int h) {
        if (w < 8 || h < 8 || px.length != w * h || temTransparencia(px)) return 0;
        Integer fundo = corDaBorda(px, w, h);
        if (fundo == null) return 0;
        boolean[] fora = new boolean[w * h];
        ArrayDeque<Integer> fila = new ArrayDeque<>();
        for (int x = 0; x < w; x++) { semear(px, fora, fila, x, fundo); semear(px, fora, fila, (h - 1) * w + x, fundo); }
        for (int y = 0; y < h; y++) { semear(px, fora, fila, y * w, fundo); semear(px, fora, fila, y * w + w - 1, fundo); }
        int n = 0;
        while (!fila.isEmpty()) {
            int i = fila.poll(); n++;
            int x = i % w, y = i / w;
            if (x > 0) semear(px, fora, fila, i - 1, fundo);
            if (x < w - 1) semear(px, fora, fila, i + 1, fundo);
            if (y > 0) semear(px, fora, fila, i - w, fundo);
            if (y < h - 1) semear(px, fora, fila, i + w, fundo);
        }
        if (n > px.length * 97 / 100) return 0;  // levou quase tudo: a imagem não tinha figura separada do fundo
        // a beirada: vizinhos do fundo que ainda puxam para a cor dele ficam meio transparentes
        int[] alfa = new int[w * h];
        for (int i = 0; i < px.length; i++) alfa[i] = fora[i] ? 0 : 255;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            if (fora[i]) continue;
            boolean vizinho = (x > 0 && fora[i - 1]) || (x < w - 1 && fora[i + 1]) || (y > 0 && fora[i - w]) || (y < h - 1 && fora[i + w]);
            if (!vizinho) continue;
            int d = dist(px[i], fundo);
            if (d < BEIRA) alfa[i] = Math.max(60, Math.min(255, 255 * (d - TOL / 2) / (BEIRA - TOL / 2)));
        }
        for (int i = 0; i < px.length; i++) px[i] = (alfa[i] << 24) | (px[i] & 0xFFFFFF);
        return n;
    }

    private static void semear(int[] px, boolean[] fora, ArrayDeque<Integer> fila, int i, int fundo) {
        if (fora[i] || dist(px[i], fundo) > TOL) return;
        fora[i] = true;
        fila.add(i);
    }

    /** A caixa da figura (pixels com alfa > 10), com uma folga de 2%: {x0, y0, x1, y1} (x1 e y1 de fora). Sem figura,
     *  a imagem toda. */
    public static int[] caixa(int[] px, int w, int h) {
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if ((px[y * w + x] >>> 24) <= 10) continue;
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
        }
        if (x1 < 0) return new int[]{0, 0, w, h};
        int fx = Math.max(2, w / 50), fy = Math.max(2, h / 50);
        return new int[]{Math.max(0, x0 - fx), Math.max(0, y0 - fy), Math.min(w, x1 + 1 + fx), Math.min(h, y1 + 1 + fy)};
    }
}
