package com.josias.jarvis.cerebro;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.ByteArrayOutputStream;

/** O lado Android da troca de cor ({@link CorCabelo}): lê a imagem que entra, faz as versões de cabelo azul e rosa e
 *  devolve as duas em PNG. Ligado em {@link Roupas#preparar} pelo {@link Armazem}. */
final class CorAndroid {
    private CorAndroid() { }

    /** {azul, rosa}; rosa null se a imagem não tem cabelo colorido (aí fica uma só). null se não leu a imagem. */
    static byte[][] preparar(byte[] imagem, Boolean roupaJunto) {
        Bitmap b = BitmapFactory.decodeByteArray(imagem, 0, imagem.length);
        if (b == null) return null;
        try {
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            String cor = CorCabelo.corDoCabelo(px, w, h);
            Log.i("Roupas", "imagem nova " + w + "x" + h + ": cabelo " + (cor == null ? "sem cor forte" : cor));
            if (cor == null) return new byte[][]{imagem, null};
            boolean junto = roupaJunto == null || roupaJunto;
            int[] azul = "azul".equals(cor) ? px : CorCabelo.trocar(px, w, h, "azul", junto);
            int[] rosa = CorCabelo.trocar(px, w, h, "rosa", junto);
            return new byte[][]{"azul".equals(cor) ? imagem : png(azul, w, h), png(rosa, w, h)};
        } finally { b.recycle(); }
    }

    static byte[] png(int[] px, int w, int h) {
        Bitmap s = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            s.compress(Bitmap.CompressFormat.PNG, 100, out);
            return out.toByteArray();
        } finally { s.recycle(); }
    }
}
