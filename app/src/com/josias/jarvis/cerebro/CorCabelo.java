package com.josias.jarvis.cerebro;

import java.util.ArrayDeque;

/**
 * A cor do cabelo de uma imagem da Safira (roupa nova da galeria ou pose gerada), trocada no próprio celular: acha o
 * cabelo pela cor (os pixels coloridos ligados ao alto da cabeça) e faz as duas versões, azul e rosa, mudando só a
 * matiz e o brilho (sem modelo). A roupa que tem a mesma cor do cabelo (biquíni azul, pijama azul) acompanha o cabelo,
 * para não destoar; jeans, preto, branco e pele ficam. Sem Android: trabalha nos pixels ARGB.
 */
public final class CorCabelo {
    private CorCabelo() { }

    /** Matiz (0..1) de cada cor do cabelo dela: azul-noite e rosa (as mesmas da ilustração do rosto). */
    static final float AZUL = 0.61f, ROSA = 0.935f, RUIVO = 0.035f;

    /** As cores do cabelo dela que o app sabe fazer (a primeira é a de partida das imagens). */
    public static final String[] CORES = {"azul", "rosa", "ruivo"};

    /** Matiz, multiplicador da saturação e brilho (v' = a + b·v) de cada cor, a partir do azul-noite. */
    static float[] parametros(String cor) {
        if ("rosa".equals(cor)) return new float[]{ROSA, 0.62f, 0.45f, 0.55f};
        if ("ruivo".equals(cor)) return new float[]{RUIVO, 0.88f, 0.20f, 0.72f};
        return new float[]{AZUL, 1f, 0f, 1f};
    }

    static float[] hsv(int p) {
        float r = ((p >> 16) & 255) / 255f, g = ((p >> 8) & 255) / 255f, b = (p & 255) / 255f;
        float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b)), d = mx - mn;
        float h = 0;
        if (d > 1e-6f) {
            if (mx == r) h = ((g - b) / d) / 6f;
            else if (mx == g) h = ((b - r) / d + 2) / 6f;
            else h = ((r - g) / d + 4) / 6f;
            if (h < 0) h += 1;
        }
        return new float[]{h, mx <= 0 ? 0 : d / mx, mx};
    }

    static int rgb(int alfa, float h, float s, float v) {
        h = ((h % 1) + 1) % 1; s = Math.max(0, Math.min(1, s)); v = Math.max(0, Math.min(1, v));
        int i = (int) Math.floor(h * 6) % 6; float f = h * 6 - (float) Math.floor(h * 6);
        float p = v * (1 - s), q = v * (1 - f * s), t = v * (1 - (1 - f) * s);
        float r, g, b;
        switch (i) {
            case 0: r = v; g = t; b = p; break;
            case 1: r = q; g = v; b = p; break;
            case 2: r = p; g = v; b = t; break;
            case 3: r = p; g = q; b = v; break;
            case 4: r = t; g = p; b = v; break;
            default: r = v; g = p; b = q;
        }
        return (alfa << 24) | (Math.round(r * 255) << 16) | (Math.round(g * 255) << 8) | Math.round(b * 255);
    }

    static float dif(float a, float b) { float d = Math.abs(a - b) % 1; return Math.min(d, 1 - d); }

    /** Pele (matiz laranja, saturação média): nunca é cabelo nem roupa a trocar. */
    static boolean pele(float[] c) { return (c[0] < 0.12f || c[0] > 0.97f) && c[1] > 0.12f && c[1] < 0.62f && c[2] > 0.45f; }

    /** O que achou: a matiz do cabelo e quais pixels são cabelo (null se não achou cabelo colorido). */
    static final class Achado { float matiz; boolean[] cabelo; int pescoco; }

    /** Acha o cabelo: a cor mais comum entre os pixels coloridos do alto da figura (6% de cima), e tudo dessa cor que
     *  se liga a ele. Cabelo preto, castanho ou loiro (sem cor forte) não conta: devolve null. */
    static Achado achar(int[] px, int w, int h) {
        int y0 = -1, y1 = -1;
        for (int y = 0; y < h && y0 < 0; y++) for (int x = 0; x < w; x++) if ((px[y * w + x] >>> 24) > 128) { y0 = y; break; }
        for (int y = h - 1; y >= 0 && y1 < 0; y--) for (int x = 0; x < w; x++) if ((px[y * w + x] >>> 24) > 128) { y1 = y; break; }
        if (y0 < 0 || y1 <= y0) return null;
        int topo = y0 + Math.max(4, (y1 - y0) * 6 / 100);
        int[] contagem = new int[36];
        for (int y = y0; y < topo; y++) for (int x = 0; x < w; x++) {
            int p = px[y * w + x];
            if ((p >>> 24) <= 128) continue;
            float[] c = hsv(p);
            if (c[1] < 0.35f || c[2] < 0.12f || pele(c)) continue;
            contagem[Math.min(35, (int) (c[0] * 36))]++;
        }
        int melhor = 0;
        for (int i = 1; i < 36; i++) if (contagem[i] > contagem[melhor]) melhor = i;
        int total = 0;
        for (int i = -2; i <= 2; i++) total += contagem[(melhor + i + 36) % 36];
        if (total < 20) return null;
        // matiz média da faixa mais comum
        double sx = 0, sy = 0;
        for (int i = -2; i <= 2; i++) {
            int k = (melhor + i + 36) % 36; double ang = (k + 0.5) / 36.0 * 2 * Math.PI;
            sx += contagem[k] * Math.cos(ang); sy += contagem[k] * Math.sin(ang);
        }
        float matiz = (float) (((Math.atan2(sy, sx) / (2 * Math.PI)) % 1 + 1) % 1);
        // o cabelo é mais saturado que roupa clara da mesma cor (pijama azul-claro): o limite vem do próprio cabelo
        java.util.List<Float> sats = new java.util.ArrayList<>();
        for (int y = y0; y < topo; y++) for (int x = 0; x < w; x++) {
            int p = px[y * w + x];
            if ((p >>> 24) <= 128) continue;
            float[] c = hsv(p);
            if (c[1] >= 0.35f && c[2] >= 0.12f && !pele(c) && dif(c[0], matiz) < 0.08f) sats.add(c[1]);
        }
        java.util.Collections.sort(sats);
        float limite = Math.max(0.3f, 0.7f * sats.get(sats.size() / 2));
        boolean[] cor = new boolean[w * h];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            if ((p >>> 24) <= 40) continue;
            float[] c = hsv(p);
            cor[i] = c[1] > limite && c[2] > 0.08f && dif(c[0], matiz) < 0.08f && !pele(c);
        }
        boolean[] cabelo = new boolean[w * h];
        ArrayDeque<Integer> fila = new ArrayDeque<>();
        for (int y = y0; y < topo; y++) for (int x = 0; x < w; x++) { int i = y * w + x; if (cor[i] && !cabelo[i]) { cabelo[i] = true; fila.add(i); } }
        while (!fila.isEmpty()) {
            int i = fila.poll(), x = i % w, y = i / w;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx, ny = y + dy;
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int j = ny * w + nx;
                if (cor[j] && !cabelo[j]) { cabelo[j] = true; fila.add(j); }
            }
        }
        Achado a = new Achado(); a.matiz = matiz; a.cabelo = cabelo;
        a.pescoco = y0 + (y1 - y0) * 15 / 100;  // acima disso é a cabeça: olhos azuis não são roupa
        return a;
    }

    /** "azul", "rosa" ou outra ("roxo", "verde"...) pela matiz; null sem cabelo colorido. */
    public static String corDoCabelo(int[] px, int w, int h) {
        Achado a = achar(px, w, h);
        return a == null ? null : nomeDaMatiz(a.matiz);
    }

    static String nomeDaMatiz(float m) {
        if (dif(m, AZUL) < 0.07f) return "azul";
        if (dif(m, ROSA) < 0.05f) return "rosa";
        if (dif(m, RUIVO) < 0.05f) return "ruivo";
        return "outra";
    }

    /** Roupa da mesma cor do cabelo, que acompanha a troca? Jeans (azul escuro e apagado) fica como está. */
    static boolean roupaDaCor(float[] c, float matiz) {
        if (c[1] < 0.3f || c[2] < 0.12f || pele(c) || dif(c[0], matiz) >= 0.08f) return false;
        return !(c[2] < 0.55f && c[1] < 0.6f);
    }

    /**
     * A imagem com o cabelo da cor pedida ("azul" ou "rosa"); com roupaJunto, a roupa da cor do cabelo também troca.
     * Devolve os mesmos pixels (cópia) se não achou cabelo colorido ou se o cabelo já é dessa cor.
     */
    public static int[] trocar(int[] px, int w, int h, String alvo, boolean roupaJunto) {
        int[] out = px.clone();
        Achado a = achar(px, w, h);
        if (a == null) return out;
        String de = nomeDaMatiz(a.matiz);
        if (de.equals(alvo)) return out;
        float[] pd = parametros("outra".equals(de) ? "azul" : de), pa = parametros(alvo);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int alfa = p >>> 24;
            if (alfa == 0) continue;
            float[] c = hsv(p);
            boolean troca = a.cabelo[i] || (roupaJunto && i / w > a.pescoco && roupaDaCor(c, a.matiz));
            if (!troca) continue;
            // volta ao azul-noite (desfaz a saturação e o brilho da cor de origem) e aplica os da cor pedida
            float s = Math.min(1f, c[1] / pd[1]) * pa[1];
            float v = pa[2] + pa[3] * Math.max(0f, Math.min(1f, (c[2] - pd[2]) / pd[3]));
            // matiz: desloca pela diferença (mantém o degradê do cabelo); no ruivo o degradê fica mais curto
            float d = c[0] - a.matiz;
            if (d > 0.5f) d -= 1; else if (d < -0.5f) d += 1;
            float h2 = pa[0] + d * ("ruivo".equals(alvo) ? 0.5f : 1f);
            out[i] = rgb(alfa, h2, s, v);
        }
        return out;
    }

    /** As cores da roupa (abaixo da cabeça, sem cabelo nem pele), as mais presentes primeiro: "preto, branco e azul".
     *  É o que dá para dizer da roupa sem um modelo que enxergue. null se não sobrou roupa. */
    public static String coresDaRoupa(int[] px, int w, int h) {
        Achado a = achar(px, w, h);
        int y0 = -1, y1 = -1;
        for (int i = 0; i < px.length && y0 < 0; i++) if ((px[i] >>> 24) > 128) y0 = i / w;
        for (int i = px.length - 1; i >= 0 && y1 < 0; i--) if ((px[i] >>> 24) > 128) y1 = i / w;
        if (y0 < 0) return null;
        int inicio = y0 + (y1 - y0) * 15 / 100;
        String[] nomes = {"preto", "branco", "cinza", "vermelho", "laranja", "amarelo", "verde", "azul", "roxo", "rosa", "marrom"};
        int[] n = new int[nomes.length]; int total = 0;
        for (int y = inicio; y <= y1; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x, p = px[i];
            if ((p >>> 24) <= 128 || (a != null && a.cabelo[i])) continue;
            float[] c = hsv(p);
            if (pele(c)) continue;
            int k;
            if (c[2] < 0.2f) k = 0;
            else if (c[1] < 0.13f) k = c[2] > 0.82f ? 1 : 2;
            else {
                float hh = c[0];
                if (hh < 0.04f || hh >= 0.96f) k = 3;
                else if (hh < 0.11f) k = c[2] < 0.55f ? 10 : 4;
                else if (hh < 0.18f) k = 5;
                else if (hh < 0.45f) k = 6;
                else if (hh < 0.71f) k = 7;
                else if (hh < 0.83f) k = 8;
                else k = 9;
            }
            n[k]++; total++;
        }
        if (total < 50) return null;
        java.util.List<Integer> ordem = new java.util.ArrayList<>();
        for (int k = 0; k < n.length; k++) if (n[k] * 100 >= total * 8) ordem.add(k);
        ordem.sort((x, y) -> n[y] - n[x]);
        java.util.List<String> cores = new java.util.ArrayList<>();
        for (int k : ordem.subList(0, Math.min(3, ordem.size()))) cores.add(nomes[k]);
        if (cores.isEmpty()) return null;
        return cores.size() == 1 ? cores.get(0) : String.join(", ", cores.subList(0, cores.size() - 1)) + " e " + cores.get(cores.size() - 1);
    }
}
