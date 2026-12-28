package com.josias.jarvis;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;

import java.io.InputStream;

/**
 * O rosto da Safira em ilustração de anime (quadros pintados, não formas de código): uma arte base e recortes dos
 * outros quadros da mesma ilustração, como um VTuber 2D em camadas.
 *
 * Os quadros estão em assets/rosto, todos alinhados na base (600 x 600, rosto no centro): olhos fechados (piscar e
 * dormir), olhos felizes (^^, com o sorriso), boca em "o" e boca aberta ("a"). Por quadro o rosto é composto (base +
 * recortes com borda suave) e desenhado numa malha deformável ({@link Canvas#drawBitmapMesh}): a cabeça inclina em
 * volta do pescoço, o rosto acompanha o olhar (vira um pouco), as mechas do lado balançam e o peito sobe e desce com
 * a respiração. A composição só é refeita quando olhos, boca ou rubor mudam; a malha é barata.
 *
 * A arte é original (gerada para o Jarvis); não copia personagem nenhum.
 */
final class RostoArte {
    static final int LADO = 600;            // a arte vem em 600 x 600
    static final float VISTO = 268f;        // raio do círculo que aparece, em px da arte (sobra margem para a malha)
    static final float CX = 300f, CY = 292f; // centro do círculo na arte (o rosto fica no meio)
    private static final String[] NOMES = {"base", "pisca", "feliz", "boca_o", "boca_a"};
    private static final int BASE = 0, PISCA = 1, FELIZ = 2, BOCA_O = 3, BOCA_A = 4;
    /** Onde cada recorte entra na base (px da arte). */
    private static final float[][] POS = {{0, 0}, {124.55f, 195.45f}, {124.55f, 195.45f}, {223.64f, 311.82f}, {223.64f, 311.82f}};
    /** Bochechas (para o rubor), px da arte. */
    private static final float[][] BOCHECHA = {{206, 300}, {392, 300}};

    private static Bitmap[] orig;
    private static int corFundo = 0xFF2A3E5E;
    private static boolean tentou = false;

    /** Lê os quadros de assets/rosto uma vez (todos os desenhos usam os mesmos). false se faltou algum. */
    static synchronized boolean carregar(Context ctx) {
        if (orig != null) return true;
        if (tentou || ctx == null) return false;
        tentou = true;
        Bitmap[] b = new Bitmap[NOMES.length];
        try {
            for (int i = 0; i < NOMES.length; i++) {
                try (InputStream in = ctx.getAssets().open("rosto/" + NOMES[i] + ".webp")) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    o.inScaled = false;
                    b[i] = BitmapFactory.decodeStream(in, null, o);
                }
                if (b[i] == null) return false;
            }
        } catch (java.io.IOException | RuntimeException e) {
            android.util.Log.w("Jarvis", "rosto: sem a arte (" + e + "), fica o desenho");
            return false;
        } catch (OutOfMemoryError e) {
            return false;
        }
        corFundo = b[BASE].getPixel(300, 6) | 0xFF000000;
        orig = b;
        return true;
    }

    // ------------------------------------------------------------------ por desenho (cada view tem o seu)
    private int n = 0;                 // lado da arte reduzida (px de tela)
    private float esc = 1;             // px de tela por px da arte, na arte reduzida
    private final Bitmap[] red = new Bitmap[NOMES.length];
    private Bitmap comp; private Canvas cc;
    private int chave = -1;
    private final Paint pb = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint pr = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pf = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final int MW = 16, MH = 16;
    private final float[] verts = new float[(MW + 1) * (MH + 1) * 2];

    private static float ss(float a, float b, float x) {
        float t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    /** Reduz em passos de metade (filtrar só uma vez de 600 para 170 serrilha). */
    private static Bitmap reduzir(Bitmap s, int w, int h) {
        w = Math.max(1, w); h = Math.max(1, h);
        Bitmap atual = s;
        while (atual.getWidth() > 2 * w && atual.getHeight() > 2 * h) {
            Bitmap m = Bitmap.createScaledBitmap(atual, Math.max(w, atual.getWidth() / 2), Math.max(h, atual.getHeight() / 2), true);
            atual = m;
        }
        return atual.getWidth() == w && atual.getHeight() == h ? atual : Bitmap.createScaledBitmap(atual, w, h, true);
    }

    private void prepararTamanho(float raio) {
        int quer = (int) Math.ceil(LADO * raio / VISTO);
        quer = Math.max(48, ((quer + 15) / 16) * 16);  // em degraus: a bolha crescendo não refaz a cada quadro
        if (quer == n && comp != null) return;
        n = quer;
        esc = n / (float) LADO;
        for (int i = 0; i < NOMES.length; i++) red[i] = reduzir(orig[i], Math.round(orig[i].getWidth() * esc), Math.round(orig[i].getHeight() * esc));
        comp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        cc = new Canvas(comp);
        chave = -1;
    }

    /**
     * Desenha centrado em (0,0), no raio {@code raio} (px do canvas). Entradas, todas já suavizadas pelo {@link Rosto}:
     * {@code olho} 0 aberto..1 fechado (piscar ou sono), {@code feliz} 0..1 (olhos ^^), boca (abertura e largura 0..1),
     * {@code incl} inclinação da cabeça em graus, {@code gx}/{@code gy} para onde olha (-1..1), {@code resp} -1..1,
     * {@code rubor} 0..1.
     */
    void desenhar(Canvas c, float raio, float olho, float feliz, float bocaAb, float bocaLarg, float incl,
                  float gx, float gy, float resp, float rubor, long agora) {
        prepararTamanho(raio);

        // ---- quadro composto: olhos, boca e rubor (só refaz quando muda)
        int olhos = feliz > 0.6f ? 4 : feliz > 0.2f ? 3 : olho > 0.72f ? 2 : olho > 0.28f ? 1 : 0;
        int boca = bocaAb < 0.18f ? 0 : bocaLarg < 0.45f || bocaAb < 0.5f ? 1 : 2;
        int rub = Math.max(0, Math.min(6, Math.round((rubor - 0.3f) * 9)));
        int k = olhos * 100 + boca * 10 + rub;
        if (k != chave) {
            chave = k;
            comp.eraseColor(0);
            pb.setAlpha(255);
            cc.drawBitmap(red[BASE], 0, 0, pb);
            if (rub > 0) {
                for (float[] b : BOCHECHA) {
                    float bx = b[0] * esc, by = b[1] * esc, r = 34 * esc;
                    pr.setShader(new RadialGradient(bx, by, r, (Math.round(rub * 14f) << 24) | 0xFF5A78,
                            0x00FF5A78, Shader.TileMode.CLAMP));
                    cc.save(); cc.scale(1f, 0.55f, bx, by); cc.drawCircle(bx, by, r, pr); cc.restore();
                }
            }
            if (olhos > 0) {
                int q = olhos >= 3 ? FELIZ : PISCA;
                pb.setAlpha(olhos == 1 || olhos == 3 ? 150 : 255);
                cc.drawBitmap(red[q], POS[q][0] * esc, POS[q][1] * esc, pb);
                pb.setAlpha(255);
            }
            if (boca > 0) {
                int q = boca == 1 ? BOCA_O : BOCA_A;
                cc.drawBitmap(red[q], POS[q][0] * esc, POS[q][1] * esc, pb);
            }
        }

        // ---- malha: cabeça inclina no pescoço, rosto vira para o olhar, mechas balançam, respira
        float s = raio / VISTO;  // px de tela por px da arte, no destino
        double th = Math.toRadians(incl * 0.42f);
        float cos = (float) Math.cos(th), sin = (float) Math.sin(th);
        float px = gx * 7f, py = gy * 5f;
        float balanco = 2.2f * (float) Math.sin(agora / 2700.0 * 2 * Math.PI) + incl * 0.25f;
        int i = 0;
        for (int yy = 0; yy <= MH; yy++) {
            float v = LADO * yy / (float) MH;
            for (int xx = 0; xx <= MW; xx++) {
                float u = LADO * xx / (float) MW;
                float wH = 1f - ss(400, 505, v);                       // cabeça (o corpo fica)
                float a = wH;                                          // gira em volta do pescoço
                float ca = 1 + (cos - 1) * a, sa = sin * a;
                float rx = u - 300, ry = v - 482;
                float x = 300 + rx * ca - ry * sa, y = 482 + rx * sa + ry * ca;
                float du = (u - 300) / 105f, dv = (v - 282) / 115f;
                float wF = (float) Math.exp(-(du * du + dv * dv) / 2) * wH;  // o rosto vira mais que o contorno
                x += px * wF + gx * 2f * wH;
                y += py * wF + gy * 1.2f * wH;
                float lado = ss(150, 235, Math.abs(u - 300)) * ss(300, 430, v) * (1 - ss(470, 560, v));
                x += balanco * lado * (u < 300 ? 1 : 0.85f);
                y -= resp * (1.1f * wH + 1.7f * (1 - wH) * ss(460, 600, v));
                verts[i++] = (x - CX) * s;
                verts[i++] = (y - CY) * s;
            }
        }
        pf.setColor(corFundo);
        c.drawCircle(0, 0, raio, pf);
        pb.setAlpha(255);
        c.drawBitmapMesh(comp, MW, MH, verts, 0, null, 0, pb);  // a textura cobre o bitmap todo; os vértices já estão na tela
    }
}
