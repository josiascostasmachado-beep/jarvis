package com.josias.jarvis;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Path;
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
 * recortes com borda suave), cada camada na mesma malha deformável ({@link Canvas#drawBitmapMesh}): a cabeça inclina em
 * volta do pescoço, o rosto acompanha o olhar (vira um pouco), as mechas do lado balançam e o peito sobe e desce com
 * a respiração. As camadas são texturas fixas: por quadro só mudam a malha e a transparência (60 fps sem custo).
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
    private float esc = 1;             // px da arte reduzida por px da arte
    private final Bitmap[] red = new Bitmap[NOMES.length];
    private final Paint pb = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint pr = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pf = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path circ = new Path(); private float raioCirc = -1;
    private RadialGradient shRubor; private float raioRubor = -1;
    private static final int MW = 16, MH = 16, PW = 10, PH = 6;
    private final float[] verts = new float[(MW + 1) * (MH + 1) * 2];
    private final float[] vp = new float[(PW + 1) * (PH + 1) * 2];
    private final float[] xy = new float[2];

    private long ultimoQuadro = -1;
    private final Mola cabX = new Mola(7f, 1f), cabY = new Mola(7f, 1f), inc = new Mola(5.5f, 0.92f), cabelo = new Mola(4.2f, 0.32f);

    /** Mola amortecida (ômega em rad/s, zeta 1 = sem passar do ponto, menor balança). */
    static final class Mola {
        final float w, z; float x, v; boolean iniciou;
        Mola(float w, float z) { this.w = w; this.z = z; }
        void passo(float alvo, float h) {
            if (!iniciou) { x = alvo; v = 0; iniciou = true; return; }
            v += (w * w * (alvo - x) - 2 * z * w * v) * h;
            x += v * h;
        }
    }

    private static float ss(float a, float b, float x) {
        float t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    /** Reduz em passos de metade (filtrar só uma vez de 600 para 170 serrilha). */
    private static Bitmap reduzir(Bitmap s, int w, int h) {
        w = Math.max(1, w); h = Math.max(1, h);
        Bitmap atual = s;
        while (atual.getWidth() > 2 * w && atual.getHeight() > 2 * h)
            atual = Bitmap.createScaledBitmap(atual, Math.max(w, atual.getWidth() / 2), Math.max(h, atual.getHeight() / 2), true);
        return atual.getWidth() == w && atual.getHeight() == h ? atual : Bitmap.createScaledBitmap(atual, w, h, true);
    }

    private void prepararTamanho(float raioPx) {
        int quer = (int) Math.ceil(LADO * raioPx / VISTO);
        quer = Math.max(48, Math.min(LADO, ((quer + 31) / 32) * 32));  // em degraus: a bolha crescendo não refaz a cada quadro
        if (quer == n && red[0] != null) return;
        n = quer;
        esc = n / (float) LADO;
        for (int i = 0; i < NOMES.length; i++)
            red[i] = esc >= 0.999f ? orig[i] : reduzir(orig[i], Math.round(orig[i].getWidth() * esc), Math.round(orig[i].getHeight() * esc));
    }

    // parâmetros da deformação neste quadro
    private float dCos, dSin, dPx, dPy, dGx, dGy, dBal, dResp, dS;

    /** Onde o ponto (u, v) da arte vai parar na tela neste quadro (em xy). */
    private void deformar(float u, float v) {
        float wH = 1f - ss(400, 505, v);                       // cabeça (o corpo fica)
        float ca = 1 + (dCos - 1) * wH, sa = dSin * wH;        // gira em volta do pescoço
        float rx = u - 300, ry = v - 482;
        float x = 300 + rx * ca - ry * sa, y = 482 + rx * sa + ry * ca;
        float du = (u - 300) / 105f, dv = (v - 282) / 115f;
        float wF = (float) Math.exp(-(du * du + dv * dv) / 2) * wH;  // o rosto vira mais que o contorno
        x += dPx * wF + dGx * 2f * wH;
        y += dPy * wF + dGy * 1.2f * wH;
        float lado = ss(150, 235, Math.abs(u - 300)) * ss(300, 430, v) * (1 - ss(470, 560, v));
        x += dBal * lado * (u < 300 ? 1 : 0.85f);
        y -= dResp * (1.1f * wH + 1.7f * (1 - wH) * ss(460, 600, v));
        xy[0] = (x - CX) * dS; xy[1] = (y - CY) * dS;
    }

    /** Um recorte na mesma malha da base (cada camada se deforma igual, então nada desencaixa). */
    private void camada(Canvas c, int q, float alfa) {
        if (alfa <= 0.004f) return;
        Bitmap b = red[q];
        float u0 = POS[q][0], v0 = POS[q][1], w = b.getWidth() / esc, h = b.getHeight() / esc;
        int i = 0;
        for (int yy = 0; yy <= PH; yy++)
            for (int xx = 0; xx <= PW; xx++) {
                deformar(u0 + w * xx / PW, v0 + h * yy / PH);
                vp[i++] = xy[0]; vp[i++] = xy[1];
            }
        pb.setAlpha(Math.round(255 * Math.min(1, alfa)));
        c.drawBitmapMesh(b, PW, PH, vp, 0, null, 0, pb);
    }

    /**
     * Desenha centrado em (0,0), no raio {@code raio} (unidades do canvas; {@code pxPorUnidade} px cada), recortado no
     * círculo. Entradas, já suavizadas pelo {@link Rosto}: {@code olho} 0 aberto..1 fechado (piscar ou sono),
     * {@code feliz} 0..1 (olhos ^^), boca (abertura e largura 0..1), {@code incl} inclinação da cabeça em graus,
     * {@code gx}/{@code gy} para onde olha (-1..1), {@code resp} -1..1, {@code rubor} 0..1.
     *
     * Tudo vai direto na GPU: as camadas são texturas fixas (sobem uma vez) e por quadro só mudam a malha e a
     * transparência de cada uma. A borda do círculo fica sob o anel que quem chama desenha por cima.
     */
    void desenhar(Canvas c, float raio, float pxPorUnidade, float olho, float feliz, float bocaAb, float bocaLarg, float incl,
                  float gx, float gy, float resp, float rubor, long agora) {
        prepararTamanho(raio * pxPorUnidade);

        // molas: a cabeça vai e volta com aceleração e freio (nada de salto quando o olhar ou o estado muda), e o
        // cabelo vem atrasado, balança e assenta
        float dt = ultimoQuadro < 0 ? 16 : Math.min(120, agora - ultimoQuadro);
        ultimoQuadro = agora;
        for (float t = dt; t > 0; t -= 8) {
            float h = Math.min(8, t) / 1000f;
            cabX.passo(gx, h); cabY.passo(gy, h); inc.passo(incl, h);
            cabelo.passo(inc.x * 0.6f + cabX.x * 4f, h);
        }
        float atraso = Math.max(-6, Math.min(6, (cabelo.x - (inc.x * 0.6f + cabX.x * 4f)) * 1.4f));
        double th = Math.toRadians(inc.x * 0.42f);
        dCos = (float) Math.cos(th); dSin = (float) Math.sin(th);
        dPx = cabX.x * 7f; dPy = cabY.x * 5f; dGx = cabX.x; dGy = cabY.x;
        dBal = 2.0f * (float) Math.sin(agora / 2700.0 * 2 * Math.PI) + inc.x * 0.25f + atraso;
        dResp = resp; dS = raio / VISTO;

        // malha da base
        int i = 0;
        for (int yy = 0; yy <= MH; yy++)
            for (int xx = 0; xx <= MW; xx++) {
                deformar(LADO * xx / (float) MW, LADO * yy / (float) MH);
                verts[i++] = xy[0]; verts[i++] = xy[1];
            }

        if (raio != raioCirc) { raioCirc = raio; circ.reset(); circ.addCircle(0, 0, raio, Path.Direction.CW); }
        c.save();
        c.clipPath(circ);
        pf.setColor(corFundo);
        c.drawCircle(0, 0, raio, pf);
        pb.setAlpha(255);
        c.drawBitmapMesh(red[BASE], MW, MH, verts, 0, null, 0, pb);

        // rubor nas bochechas (acompanha a cabeça)
        float aR = Math.max(0, Math.min(1, (rubor - 0.3f) * 1.4f));
        if (aR > 0.01f) {
            float r = 34 * dS;
            if (r != raioRubor || shRubor == null) {
                raioRubor = r;
                shRubor = new RadialGradient(0, 0, r, 0xFFFF5A78, 0x00FF5A78, Shader.TileMode.CLAMP);
                pr.setShader(shRubor);
            }
            pr.setAlpha(Math.round(90 * aR));
            for (float[] b : BOCHECHA) {
                deformar(b[0], b[1]);
                c.save(); c.translate(xy[0], xy[1]); c.scale(1f, 0.55f); c.drawCircle(0, 0, r, pr); c.restore();
            }
        }

        // olhos e boca em dissolvência curta (sem degrau entre um quadro e outro)
        camada(c, PISCA, ss(0.08f, 0.92f, olho));
        camada(c, FELIZ, ss(0.05f, 0.85f, feliz));
        camada(c, BOCA_O, ss(0.08f, 0.34f, bocaAb));                                    // abrindo: primeiro o "o"
        camada(c, BOCA_A, ss(0.34f, 0.78f, bocaAb) * (bocaLarg < 0.45f ? 0.3f : 1f));   // mais aberta: o "a" por cima
        pb.setAlpha(255);
        c.restore();
    }
}
