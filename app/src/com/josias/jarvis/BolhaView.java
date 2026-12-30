package com.josias.jarvis;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * Orbe do Jarvis desenhado em Canvas, replicando ui/bolha.html (cores, estados, etiqueta).
 * Custo mínimo: brilhos e sombra são Bitmaps pré-renderizados uma vez; por quadro só há
 * círculos/arcos simples + 5 drawBitmap com escala e alpha. Sem BlurMaskFilter por quadro.
 * Todas as medidas abaixo estão em dp, como o CSS original (orbe 64, núcleo 20, anel 2 px...).
 */
public class BolhaView extends View {
    /** Até onde os anéis se expandem, relativo ao orbe (o bolha.html original usa 1.9). */
    public static final float ANEL_MAX = 1.4f;
    public static final float ESCALA_HOME = 2.6f;
    static final int FPS_ATIVO_MS = 100;  // ~10 fps nos estados ativos (teto pedido: 30 fps; ver relatório)
    static final int FPS_ESPERA_MS = 500; // 2 fps na respiração
    static final int FPS_PENSANDO_MS = 83; // ~12 fps no "pensando" (só o arco gira; os outros estados ativos seguem em ~10 fps)

    public interface Toque { boolean aoTocar(MotionEvent e); }

    private static final int CIAN = 0xFF3DD9FF, AMBAR = 0xFFFFB547, VERDE = 0xFF7CF0B0;

    private final float dens;
    private Toque toque;
    private String estado = "espera";
    private long t0 = SystemClock.uptimeMillis();
    private float k = 0f;                 // 0 = modo app, 1 = modo home (escala 2,6)
    private ValueAnimator animK;
    private boolean rodando = false;
    private float fracApp = 0.5f, fracHome = 0.5f;  // posição vertical do centro do orbe na janela

    private final Paint pCorpo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLinha = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBmp = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint pTexto = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pPilula = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Bitmap sombra, glowCian, glowAmbar, glowVerde, glowEspera;
    private final float sombraMeia, glowMeia, glowEsperaMeia;  // meia-largura em dp

    public BolhaView(Context c, float fracApp, float fracHome) {
        super(c);
        dens = c.getResources().getDisplayMetrics().density;
        this.fracApp = fracApp;
        this.fracHome = fracHome;
        // orbe: radial-gradient(circle at 50% 42%, #12263A, #060B14 72%); raio farthest-corner = 49
        pCorpo.setShader(new RadialGradient(0, -5.12f, 49f, new int[]{0xFF12263A, 0xFF060B14},
                new float[]{0f, 0.72f}, Shader.TileMode.CLAMP));
        pTexto.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        pTexto.setColor(0xFFA9BDD1);
        pPilula.setColor(0xD1080D16);  // rgba(8,13,22,.82)
        // pré-renderização única (aqui sim usa BlurMaskFilter)
        sombraMeia = 32 + 18 * 1.5f + 6;
        sombra = glow(Color.BLACK, 32, 0, 18, 0.40f, 6, sombraMeia);
        glowMeia = 10 + 4 + 16 * 1.5f;
        glowCian = glow(CIAN, 10, 4, 16, 0.65f, 0, glowMeia);
        glowAmbar = glow(AMBAR, 10, 4, 16, 0.55f, 0, glowMeia);
        glowVerde = glow(VERDE, 10, 4, 16, 0.55f, 0, glowMeia);
        glowEsperaMeia = 10 + 1 + 8 * 1.5f;
        glowEspera = glow(CIAN, 10, 1, 8, 0.40f, 0, glowEsperaMeia);
    }

    /** box-shadow equivalente: círculo (raio+spread) borrado com sigma = blur/2. */
    private Bitmap glow(int cor, float raio, float spread, float blur, float alfa, float dy, float meia) {
        float q = dens * 0.5f;  // meia resolução: o brilho é um desfoque
        int px = Math.round(meia * 2 * q);
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(cor);
        p.setAlpha(Math.round(255 * alfa));
        float sigmaPx = blur / 2f * q;
        p.setMaskFilter(new BlurMaskFilter(Math.max(1f, (sigmaPx - 0.5f) / 0.57735f), BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(px / 2f, px / 2f + dy * q, (raio + spread) * q, p);
        return b;
    }

    public void setToque(Toque t) { toque = t; }

    @Override public boolean onTouchEvent(MotionEvent e) { return toque != null ? toque.aoTocar(e) : false; }

    private volatile String detalhe;

    /** Texto do passo atual do agente de tela, no lugar de "executando" (null volta ao normal). */
    public void setDetalhe(String texto) { detalhe = texto; invalidate(); }

    public void setEstado(String nome) {
        estado = nome;
        t0 = SystemClock.uptimeMillis();
        if (rosto != null) rosto.setEstado(nome, t0);
        invalidate();
        reiniciarLoop();
    }

    // ---- rosto anime da Safira no lugar do orbe (cartão "Rosto da Safira"; desligado: o orbe de sempre)
    private Rosto rosto;
    private final RostoQuadro quadro = new RostoQuadro();

    /** null volta ao orbe. */
    public void setRosto(com.josias.jarvis.cerebro.Aparencia a) {
        if (a == null) { rosto = null; quadro.liberar(); }
        else {
            if (rosto == null) { rosto = new Rosto(); rosto.usarArte(getContext(), com.josias.jarvis.cerebro.RostoSafira.variante()); rosto.setEstado(estado, SystemClock.uptimeMillis()); }
            rosto.setAparencia(a);
            rosto.usarArte(getContext(), com.josias.jarvis.cerebro.RostoSafira.variante());  // troca azul/rosa na hora
        }
        invalidate();
        reiniciarLoop();
    }

    public boolean temRosto() { return rosto != null; }

    public void setAfeto(int afeto) { if (rosto != null) rosto.setAfeto(afeto); }

    /** A reação da última resposta dela ([afeto:N]). */
    public void reagir(int marca) { if (rosto != null) { rosto.reagir(marca, SystemClock.uptimeMillis()); reiniciarLoop(); } }

    /** A palavra que o TTS está falando agora: a boca do rosto acompanha. */
    /** Ela escolheu um gesto na resposta ([gesto:nome]). */
    public void gesto(String nome) { if (rosto != null) { rosto.gesto(nome, SystemClock.uptimeMillis()); reiniciarLoop(); } }

    /** O volume da fala agora (0..1): a boca do rosto abre pelo som. */
    public void volumeFala(float nivel) { if (rosto != null) rosto.volumeFala(nivel, SystemClock.uptimeMillis()); }

    public void falarPalavra(String palavra) { if (rosto != null) rosto.falarPalavra(palavra, SystemClock.uptimeMillis()); }

    /** Modo grande (home) ou pequeno (app), com a mesma transição curta da janela. */
    public void setModo(boolean home, boolean animar) {
        if (animK != null) animK.cancel();
        float alvo = home ? 1f : 0f;
        if (!animar) { k = alvo; invalidate(); return; }
        animK = ValueAnimator.ofFloat(k, alvo);
        animK.setDuration(300);
        animK.addUpdateListener(a -> { k = (float) a.getAnimatedValue(); invalidate(); });
        animK.start();
    }

    // ---- laço de quadros: só roda com a view na janela; para sozinho ao sair (bolha escondida/tela apagada)
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!rodando) return;
            invalidate();
            if (!estatico()) { int ms = intervaloQuadro(); if (ms <= 17) postOnAnimation(this); else postDelayed(this, ms); }  // 60 fps no ritmo da tela
            else rodando = false;  // estático: nada a animar
        }
    };

    private int intervaloQuadro() {
        if (rosto != null) {
            int r = rosto.proximoQuadroMs(SystemClock.uptimeMillis());
            if ("ouvindo".equals(estado) || "falando".equals(estado)) r = Math.min(r, FPS_ATIVO_MS);  // os anéis em volta
            if ("pensando".equals(estado)) r = Math.min(r, FPS_PENSANDO_MS);
            return r;
        }
        return "espera".equals(estado) ? FPS_ESPERA_MS : "pensando".equals(estado) ? FPS_PENSANDO_MS : FPS_ATIVO_MS;
    }

    private void reiniciarLoop() {
        removeCallbacks(tick);
        if (isAttachedToWindow() && !estatico()) { rodando = true; post(tick); }
        else rodando = false;
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); reiniciarLoop(); }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        rodando = false;
        removeCallbacks(tick);
        if (animK != null) animK.cancel();
    }

    private boolean estatico() { return rosto == null && ("executando".equals(estado) || "pausado".equals(estado) || "semPython".equals(estado)); }

    private static float easeInOut(float p) { return 0.5f - 0.5f * (float) Math.cos(Math.PI * p); }
    private static float easeOut(float p) { float q = 1 - p; return 1 - q * q; }

    private void bmp(Canvas c, Bitmap b, float meia, float alfa, float escala) {
        pBmp.setAlpha(Math.round(255 * alfa));
        c.save();
        c.scale(escala, escala);
        rf.set(-meia, -meia, meia, meia);
        c.drawBitmap(b, null, rf, pBmp);
        c.restore();
    }

    /** Anel "ping": escala 1 -> ANEL_MAX, opacidade .8 -> 0. fase em [0,1). */
    private void anel(Canvas c, float fase) {
        if (fase < 0) return;
        float p = easeOut(fase);
        pLinha.setStyle(Paint.Style.STROKE);
        pLinha.setStrokeWidth(2f);
        pLinha.setColor(CIAN);
        pLinha.setAlpha(Math.round(255 * 0.8f * (1 - p)));
        c.drawCircle(0, 0, 31f * (1 + (ANEL_MAX - 1) * p), pLinha);
    }

    // ---- corpo inteiro (roupas do cartão "Rosto da Safira"): aparece na bolha grande, no lugar do rosto
    private CorpoArte corpo;

    /** Liga o corpo inteiro na bolha grande (só com o rosto; sem roupa nenhuma continua o rosto grande). */
    public void setCorpo(boolean sim) {
        if (sim && corpo == null) corpo = new CorpoArte(getResources().getDisplayMetrics().heightPixels);
        else if (!sim) corpo = null;
        if (corpo != null) corpo.recarregar();
        invalidate();
    }

    /** Há corpo para mostrar na bolha grande agora? */
    public boolean temCorpo() { return corpo != null && rosto != null && corpo.pronto(SystemClock.uptimeMillis()); }

    @Override protected void onDraw(Canvas c) {
        boolean comCorpo = k > 0.01f && temCorpo();
        if (!comCorpo) { desenharBolha(c); return; }
        long agora = SystemClock.uptimeMillis();
        if (k < 0.99f) {  // a transição: o rosto some enquanto o corpo aparece
            int l = c.saveLayerAlpha(0, 0, getWidth(), getHeight(), Math.round(255 * (1 - k)));
            desenharBolha(c);
            c.restoreToCount(l);
        }
        float m = 6 * dens, base = getHeight() - 34 * dens;
        corpo.desenhar(c, m, m, getWidth() - m, base, agora, k);
        if (k >= 0.99f) {  // o estado embaixo dos pés: um traço colorido e a etiqueta de sempre
            int cor = "pensando".equals(estado) ? AMBAR : "executando".equals(estado) ? VERDE
                    : "pausado".equals(estado) || "semPython".equals(estado) ? 0xFF7A8794 : CIAN;
            float pulso = "ouvindo".equals(estado) || "falando".equals(estado)
                    ? 0.55f + 0.45f * (float) Math.abs(Math.sin((agora - t0) / 380.0)) : 0.45f;
            pLinha.setStyle(Paint.Style.FILL); pLinha.setColor(cor); pLinha.setAlpha(Math.round(255 * pulso));
            float cx = getWidth() / 2f;
            rf.set(cx - 40 * dens, base + 2 * dens, cx + 40 * dens, base + 5 * dens);
            c.drawRoundRect(rf, 2 * dens, 2 * dens, pLinha);
            etiquetaEm(c, cx, base + 9 * dens, 12 * dens);
        }
    }

    private void desenharBolha(Canvas c) {
        long dt = SystemClock.uptimeMillis() - t0;
        float s = 1 + (ESCALA_HOME - 1) * k;
        float cx = getWidth() / 2f;
        float cy = getHeight() * (fracApp + (fracHome - fracApp) * k);

        c.save();
        c.translate(cx, cy);
        c.scale(dens * s, dens * s);   // a partir daqui tudo em dp, escalado como o .scale do CSS

        bmp(c, sombra, sombraMeia, 1f, 1f);
        if (rosto != null) { desenharRosto(c, dt); c.restore(); etiqueta(c, cx, cy); return; }
        c.drawCircle(0, 0, 32f, pCorpo);
        pLinha.setStyle(Paint.Style.STROKE);
        pLinha.setStrokeWidth(1f);
        pLinha.setColor(CIAN);
        pLinha.setAlpha(Math.round(255 * 0.35f));
        c.drawCircle(0, 0, 31.5f, pLinha);

        int corNucleo = CIAN;
        Bitmap g = glowCian; float gm = glowMeia; float opac = 1f, esc = 1f;
        switch (estado) {
            case "ouvindo":
                anel(c, (dt % 1600) / 1600f);
                if (dt >= 800) anel(c, ((dt - 800) % 1600) / 1600f);
                break;
            case "pensando": {
                corNucleo = AMBAR; g = glowAmbar;
                pLinha.setStyle(Paint.Style.STROKE);
                pLinha.setStrokeWidth(2f);
                pLinha.setColor(AMBAR);
                rf.set(-24, -24, 24, 24);
                c.drawArc(rf, 225 + 360f * (dt % 1000) / 1000f, 180, false, pLinha);
                break;
            }
            case "falando": {
                anel(c, (dt % 1200) / 1200f);
                float p = (dt % 900) / 900f;
                esc = 0.78f + 0.40f * easeInOut(p < 0.5f ? p * 2 : (1 - p) * 2);
                break;
            }
            case "executando":
                corNucleo = VERDE; g = glowVerde;
                break;
            case "pausado":  // escuta pausada: núcleo cinza, sem brilho
                corNucleo = 0xFF7A8794; g = null; opac = 0.8f;
                break;
            case "semPython":  // Python fora: núcleo cinza mais escuro, contorno tracejado
                corNucleo = 0xFF4A5560; g = null; opac = 0.8f;
                pLinha.setStyle(Paint.Style.STROKE);
                pLinha.setStrokeWidth(1.5f);
                pLinha.setColor(0xFF7A8794);
                pLinha.setAlpha(200);
                pLinha.setPathEffect(new android.graphics.DashPathEffect(new float[]{3f, 3f}, 0));
                c.drawCircle(0, 0, 14f, pLinha);
                pLinha.setPathEffect(null);
                break;
            default: { // espera: respira (escala 1 -> .82 -> 1 em 4 s), opacidade .45
                float p = (dt % 4000) / 4000f;
                esc = 1 - 0.18f * easeInOut(p < 0.5f ? p * 2 : (1 - p) * 2);
                opac = 0.45f; g = glowEspera; gm = glowEsperaMeia;
            }
        }
        if (g != null) bmp(c, g, gm, opac, esc);
        pLinha.setStyle(Paint.Style.FILL);
        pLinha.setColor(corNucleo);
        pLinha.setAlpha(Math.round(255 * opac));
        c.drawCircle(0, 0, 10f * esc, pLinha);
        c.restore();
        etiqueta(c, cx, cy);
    }

    /** O rosto no lugar do orbe (mesmo tamanho, 64 dp), com os sinais do estado em volta: anéis ouvindo e falando,
     *  arco âmbar pensando, contorno verde executando, cinza pausado. */
    private void desenharRosto(Canvas c, long dt) {
        int cor = CIAN; float alfa = 0.55f;
        switch (estado) {
            case "ouvindo":
                anel(c, (dt % 1600) / 1600f);
                if (dt >= 800) anel(c, ((dt - 800) % 1600) / 1600f);
                alfa = 0.9f;
                break;
            case "falando": anel(c, (dt % 1200) / 1200f); alfa = 0.8f; break;
            case "pensando": cor = AMBAR; alfa = 0.35f; break;
            case "executando": cor = VERDE; alfa = 0.85f; break;
            case "pausado": case "semPython": cor = 0xFF7A8794; alfa = 0.6f; break;
            default:
        }
        quadro.desenhar(c, rosto, 31.2f, dens * (1 + (ESCALA_HOME - 1) * k), SystemClock.uptimeMillis());
        pLinha.setStyle(Paint.Style.STROKE);
        if (rosto.temArte()) {  // anel escuro por baixo: cobre a borda do recorte (a GPU recorta sem suavizar)
            pLinha.setStrokeWidth(1.5f); pLinha.setColor(0xFF0E1624); pLinha.setAlpha(255);
            c.drawCircle(0, 0, 31.3f, pLinha);
        }
        pLinha.setStrokeWidth(1.6f);
        pLinha.setColor(cor);
        pLinha.setAlpha(Math.round(255 * alfa));
        c.drawCircle(0, 0, 31.6f, pLinha);
        if ("pensando".equals(estado)) {
            pLinha.setStrokeWidth(2.2f);
            pLinha.setColor(AMBAR);
            rf.set(-31.6f, -31.6f, 31.6f, 31.6f);
            c.drawArc(rf, 225 + 360f * (dt % 1200) / 1200f, 110, false, pLinha);
        }
    }

    private void etiqueta(Canvas c, float cx, float cy) {
        // etiqueta (fora da escala do orbe): 11 -> 13 px, 40 -> 98 dp abaixo do centro
        etiquetaEm(c, cx, cy + (40 + 58 * k) * dens, (11 + 2 * k) * dens);
    }

    private void etiquetaEm(Canvas c, float cx, float topo, float tam) {
        String t = rotulo();
        pTexto.setTextSize(tam);
        float tw = pTexto.measureText(t);
        Paint.FontMetrics fm = pTexto.getFontMetrics();
        float ph = (fm.descent - fm.ascent) + 6 * dens, pw = tw + 18 * dens;
        rf.set(cx - pw / 2, topo, cx + pw / 2, topo + ph);
        c.drawRoundRect(rf, ph / 2, ph / 2, pPilula);
        c.drawText(t, cx - tw / 2, topo + 3 * dens - fm.ascent, pTexto);
    }

    private String rotulo() {
        switch (estado) {
            case "ouvindo": return "ouvindo…";
            case "pensando": return "pensando…";
            case "falando": return "falando";
            case "executando": { String d = detalhe; return d == null || d.isEmpty() ? "executando" : d; }
            case "pausado": return "pausado";
            case "semPython": return "pausado";
            default: return "em espera";
        }
    }
}
