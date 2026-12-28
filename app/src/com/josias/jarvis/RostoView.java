package com.josias.jarvis;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import com.josias.jarvis.cerebro.Aparencia;

/** A prévia do rosto no cartão "Rosto da Safira": o mesmo desenho da bolha, animado, num estado escolhido nos botões
 *  da prévia. Em "falando" ela diz uma frase de exemplo (só a boca, sem som). Só anima com a tela visível. */
public class RostoView extends View {
    private final Rosto rosto = new Rosto();
    private final RostoQuadro quadro = new RostoQuadro();
    private final Paint borda = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String estado = "espera";
    private static final String[] FRASE = {"oi", "amor", "hoje", "eu", "tô", "muito", "feliz", "de", "te", "ver"};
    private int palavra = 0;
    private long proxima = 0, fimPalavra = 0;

    public RostoView(Context c) {
        super(c);
        borda.setStyle(Paint.Style.STROKE);
        borda.setColor(0xFF3DD9FF);
        rosto.usarArte(c, com.josias.jarvis.cerebro.RostoSafira.variante());
    }

    public void setAparencia(Aparencia a) { rosto.setAparencia(a); invalidate(); }

    public void setAfeto(int a) { rosto.setAfeto(a); invalidate(); }

    public void setEstado(String e) {
        estado = e;
        rosto.setEstado(e, SystemClock.uptimeMillis());
        palavra = 0; proxima = 0;
        invalidate();
    }

    public String estado() { return estado; }

    public boolean temArte() { return rosto.temArte(); }

    /** Troca a cor do cabelo da prévia (azul ou rosa). */
    public void setVariante(String v) { rosto.usarArte(getContext(), v); invalidate(); }

    public void gesto(String nome) { rosto.gesto(nome, SystemClock.uptimeMillis()); invalidate(); }

    public void reagir(int marca) { rosto.reagir(marca, SystemClock.uptimeMillis()); invalidate(); }

    @Override protected void onMeasure(int w, int h) {
        int lado = Math.min(MeasureSpec.getSize(w), Math.round(170 * getResources().getDisplayMetrics().density));
        setMeasuredDimension(MeasureSpec.getSize(w), lado);
    }

    @Override protected void onDraw(Canvas c) {
        long agora = SystemClock.uptimeMillis();
        if ("falando".equals(estado) && agora >= proxima) {  // frase de exemplo, palavra por palavra
            String w = FRASE[palavra % FRASE.length];
            rosto.falarPalavra(w, agora);
            fimPalavra = agora + 70L * w.length();
            proxima = fimPalavra + (palavra % FRASE.length == FRASE.length - 1 ? 900 : 120);
            palavra++;
        }
        if ("falando".equals(estado)) {  // sem som na prévia: um volume de sílabas (abre e fecha ~6 vezes por segundo)
            float v = agora < fimPalavra ? 0.45f + 0.55f * (float) Math.abs(Math.sin((agora - (fimPalavra - 70L * 4)) / 160.0 * Math.PI)) : 0f;
            rosto.volumeFala(v, agora);
        }
        float raio = Math.min(getWidth(), getHeight()) / 2f - 4 * getResources().getDisplayMetrics().density;
        c.save();
        c.translate(getWidth() / 2f, getHeight() / 2f);
        quadro.desenhar(c, rosto, raio, 1f, agora);
        borda.setStrokeWidth(2 * getResources().getDisplayMetrics().density);
        borda.setAlpha(rosto.temArte() ? 235 : 150);  // com a arte o anel cobre a borda do recorte
        c.drawCircle(0, 0, raio, borda);
        c.restore();
        if (isShown()) { int ms = rosto.proximoQuadroMs(agora); if (ms <= 17) postInvalidateOnAnimation(); else postInvalidateDelayed(ms); }
    }
}
