package com.josias.jarvis;

/** Teste fora do celular do recorte da fala e da gravação em silêncio (microfone tomado por outro app). */
public class TesteGravador {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        int t = Gravador.TAXA;
        short[] pcm = new short[t * 3];  // 1 s de ruído baixo, 1 s de "fala", 1 s de ruído
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (r.nextGaussian() * 60);
        for (int i = t; i < 2 * t; i++) pcm[i] += (short) (4000 * Math.sin(2 * Math.PI * 180 * i / (double) t));
        short[] f = Gravador.recortarFala(pcm);
        confere(f != null && f.length > t * 0.9 && f.length < t * 1.5, "recorta só a fala com folga: " + (f == null ? 0 : f.length));
        confere(Gravador.recortarFala(new short[t * 2]) == null, "sem fala: nada");
        confere(Gravador.silenciada(new short[t]) && Gravador.silenciada(null), "zeros: microfone com outro app");
        confere(!Gravador.silenciada(pcm), "ruído do ambiente não é silêncio do Android");
        System.out.println(falhas == 0 ? "TUDO OK (gravador)" : falhas + " FALHA(S) (gravador)");
        if (falhas > 0) System.exit(1);
    }
}
