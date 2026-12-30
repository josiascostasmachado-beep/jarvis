package com.josias.jarvis;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import com.josias.jarvis.cerebro.Roupas;

import java.io.File;

/**
 * O corpo inteiro da Safira na roupa atual ({@link Roupas}): a imagem cabendo no espaço, em pé sobre a base, com uma
 * respiração leve (o peito sobe um pouco) e um balanço lento, no mesmo jeito fluido do rosto. Usado na bolha grande,
 * no chat e no cartão "Rosto da Safira". Confere a roupa a cada 30 s (o pijama entra sozinho à noite).
 */
final class CorpoArte {
    private Bitmap bmp;
    private String carregado = "";
    private long conferidoEm = -1;
    private final Paint pinta = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint sombra = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final int maxLado;

    CorpoArte(int maxLado) { this.maxLado = maxLado; sombra.setColor(0x55000000); }

    /** Força ler de novo a roupa (mudou pela voz ou no cartão). */
    void recarregar() { conferidoEm = -1; }

    /** Tem uma roupa para mostrar? (lê o arquivo se mudou). Rodar na tela: a leitura é pequena (PNG de até ~1600 px). */
    boolean pronto(long agora) {
        if (conferidoEm < 0 || agora - conferidoEm > 30_000) {
            conferidoEm = agora;
            Roupas.Roupa ro = null;
            try { ro = Roupas.atual(); } catch (RuntimeException e) { /* sem armazém ainda */ }
            File f = Roupas.imagem(ro);
            String chave = f == null ? "" : f.getPath() + ":" + f.lastModified();
            if (!chave.equals(carregado)) {
                carregado = chave;
                Bitmap velho = bmp;
                bmp = f == null || !f.exists() ? null : ler(f, maxLado);
                if (velho != null && velho != bmp) velho.recycle();
            }
        }
        return bmp != null;
    }

    static Bitmap ler(File f, int maxLado) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= maxLado) s *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = s;
            return BitmapFactory.decodeFile(f.getPath(), d);
        } catch (RuntimeException | OutOfMemoryError e) { return null; }
    }

    /** Desenha cabendo em (l,t,rr,b), em pé na base, com a respiração e o balanço do tempo t (ms). alfa 0..1. */
    void desenhar(Canvas c, float l, float t, float rr, float b, long ms, float alfa) {
        if (bmp == null || alfa <= 0.01f) return;
        float w = rr - l, h = b - t;
        float esc = Math.min(w / bmp.getWidth(), h / bmp.getHeight());
        float bw = bmp.getWidth() * esc, bh = bmp.getHeight() * esc;
        float cx = (l + rr) / 2f, pe = t + (h + bh) / 2f;
        double seg = ms / 1000.0;
        float resp = (float) Math.sin(seg * 2 * Math.PI / 4.2);           // respira a cada ~4 s
        float balanco = (float) (Math.sin(seg * 2 * Math.PI / 7.3) * 0.7 + Math.sin(seg * 2 * Math.PI / 3.1) * 0.2);  // graus
        // sombra no chão
        sombra.setAlpha(Math.round(70 * alfa));
        r.set(cx - bw * 0.28f, pe - bh * 0.018f, cx + bw * 0.28f, pe + bh * 0.018f);
        c.drawOval(r, sombra);
        c.save();
        c.rotate(balanco, cx, pe);                                         // balança a partir dos pés
        c.scale(1f + 0.004f * resp, 1f + 0.008f * resp, cx, pe);           // respira: sobe um pouco, alarga quase nada
        pinta.setAlpha(Math.round(255 * alfa));
        r.set(cx - bw / 2f, pe - bh, cx + bw / 2f, pe);
        c.drawBitmap(bmp, null, r, pinta);
        c.restore();
    }
}
