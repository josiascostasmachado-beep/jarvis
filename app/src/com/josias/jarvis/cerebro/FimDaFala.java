package com.josias.jarvis.cerebro;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Quando o Jorge terminou de falar. O reconhecedor do Google fecha a frase na primeira pausa (às vezes no meio dela, e
 *  muitas vezes ignora o pedido de esperar mais); por isso, depois de cada trecho, o app reabre o microfone por um tempo
 *  curto ({@link #janela}) e, se ele voltar a falar, junta o novo trecho ao anterior ({@link #juntar}). Frase que termina
 *  em "e", "que", "porque", vírgula... ganha mais tempo, porque ainda vem coisa.
 *  Sem Android: testado em TesteFimDaFala. */
public final class FimDaFala {
    private FimDaFala() { }

    /** Espera padrão depois que o reconhecedor fecha a frase (ms). 0 desliga (volta ao jeito antigo). */
    public static final long JANELA_PADRAO_MS = 700;
    /** Tempo a mais quando a frase parece cortada no meio. */
    public static final long EXTRA_INCOMPLETA_MS = 1200;
    /** Limites do valor que ele escreve no cartão. */
    public static final long JANELA_MAX_MS = 5000;
    /** Quantas vezes seguidas o microfone reabre numa mesma fala (trava para não ficar ouvindo para sempre). */
    public static final int MAX_CONTINUACOES = 6;

    /** Palavras que quase nunca terminam uma frase: quem para nelas ainda vai continuar. */
    private static final Set<String> LIGACAO = new HashSet<>(Arrays.asList(
            "e", "ou", "mas", "que", "porque", "pq", "pra", "para", "pro", "pros", "pras",
            "de", "do", "da", "dos", "das", "no", "na", "nos", "nas", "num", "numa", "em", "com", "sem",
            "o", "os", "as", "um", "uma", "uns", "umas", "se", "tipo", "tipo assim",
            "por", "pelo", "pela", "pelos", "pelas", "ate", "sobre", "cujo", "cuja",
            "nem", "embora", "enquanto", "hum", "humm", "ahn"));

    /** A frase parece cortada no meio (ou é só o nome dela, esperando o pedido)? */
    public static boolean pareceIncompleta(String texto) {
        if (texto == null) return false;
        String t = texto.trim();
        if (t.isEmpty()) return false;
        char ult = t.charAt(t.length() - 1);
        if (ult == '?' || ult == '!') return false;
        if (t.endsWith("...") || ult == '…' || ult == ',' || ult == ';' || ult == ':' || ult == '-') return true;
        String s = Texto.semAcento(t).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]+", " ").trim();
        if (s.isEmpty()) return false;
        if (s.matches("(?:ei |oi |e ai )?(?:safira|jarvis)")) return true;  // só chamou: o pedido ainda vem
        String[] p = s.split("\\s+");
        String ultima = p[p.length - 1];
        if (p.length >= 2 && LIGACAO.contains(p[p.length - 2] + " " + ultima)) return true;
        return LIGACAO.contains(ultima);
    }

    /** Quanto esperar ele voltar a falar depois deste trecho (ms); 0 se a espera está desligada. */
    public static long janela(String texto, long base) {
        if (base <= 0) return 0;
        long b = Math.min(base, JANELA_MAX_MS);
        return pareceIncompleta(texto) ? b + EXTRA_INCOMPLETA_MS : b;
    }

    /** Valor do cartão: número de 0 a 5000 (ms); null se não é um valor aceito. */
    public static Long lerEspera(String digitado) {
        if (digitado == null) return null;
        String t = digitado.trim().replace(".", "").replace(" ", "");
        if (t.toLowerCase(Locale.ROOT).endsWith("ms")) t = t.substring(0, t.length() - 2);
        try {
            long v = Long.parseLong(t);
            return v < 0 || v > JANELA_MAX_MS ? null : v;
        } catch (NumberFormatException e) { return null; }
    }

    /** Mede, pelo volume que o reconhecedor informa (onRmsChanged, em dB), se ele está falando e há quanto tempo
     *  calou. Serve para fechar o pedido assim que ele para (o reconhecedor do Google online às vezes segura vários
     *  segundos) e para não contar barulho curto como "voltou a falar". Sem eventos de volume, não decide nada. */
    public static final class Medidor {
        /** Silêncio depois da fala que fecha o pedido; mais se a frase parece cortada no meio. */
        public static final long SILENCIO_FIM_MS = 1300, SILENCIO_FIM_INCOMPLETA_MS = 2300;  // 0,9 s cortava pausa de pensar
        /** Voz contínua mínima para contar como fala (e não estalo ou barulho). */
        public static final long VOZ_MIN_MS = 250;
        private float piso = Float.NaN;
        private int n = 0;
        private long ultimaVoz = -1, inicioVoz = -1;
        private boolean falou = false;

        public void rms(float db, long agora) {
            n++;
            if (Float.isNaN(piso) || db < piso) piso = db;
            else piso = Math.min(piso + 0.02f, db);  // sobe devagar: barulho de fundo constante vira o novo piso
            boolean voz = db >= Math.max(piso + 3f, 1.5f);
            if (voz) {
                if (inicioVoz < 0) inicioVoz = agora;
                ultimaVoz = agora;
                if (agora - inicioVoz >= VOZ_MIN_MS) falou = true;
            } else if (ultimaVoz < 0 || agora - ultimaVoz > 300) inicioVoz = -1;
        }

        /** Houve voz contínua (não só um estalo). */
        public boolean falou() { return falou; }

        /** Já chegaram eventos de volume suficientes para decidir. */
        public boolean temMedida() { return n >= 5; }

        /** Ele falou, já tem texto e está calado há tempo bastante: pode fechar o pedido. */
        public boolean acabou(long agora, String parcial) {
            if (!falou || !temMedida() || ultimaVoz < 0 || parcial == null || parcial.trim().isEmpty()) return false;
            return agora - ultimaVoz >= (pareceIncompleta(parcial) ? SILENCIO_FIM_INCOMPLETA_MS : SILENCIO_FIM_MS);
        }
    }

    /** A fala dela tem o nome de chamada (o dela, "Safira" ou "Jarvis")? Aí o detector ouviria ela mesma. */
    public static boolean temNome(String fala, String nome) {
        if (fala == null) return false;
        String t = " " + norm(fala) + " ";
        if (t.contains(" safira ") || t.contains(" jarvis ")) return true;
        String n = nome == null ? "" : norm(nome);
        return !n.isEmpty() && t.contains(" " + n + " ");
    }

    /** Junta o trecho novo ao que ele já tinha falado, sem repetir o que o reconhecedor devolveu de novo. */
    public static String juntar(String antes, String novo) {
        String a = antes == null ? "" : antes.trim(), b = novo == null ? "" : novo.trim();
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        String na = norm(a), nb = norm(b);
        if (nb.startsWith(na)) return b;   // devolveu tudo de novo, mais o resto
        if (na.endsWith(nb)) return a;     // repetiu só o fim
        String[] pa = na.split(" "), pb = nb.split(" ");
        String[] wb = b.split("\\s+");
        int max = Math.min(Math.min(pa.length, pb.length), 6);
        for (int k = max; k >= 2; k--) {   // fim de um = começo do outro (2 palavras ou mais)
            boolean igual = true;
            for (int i = 0; i < k && igual; i++) igual = pa[pa.length - k + i].equals(pb[i]);
            if (igual && wb.length == pb.length) {
                StringBuilder r = new StringBuilder(a);
                for (int i = k; i < wb.length; i++) r.append(' ').append(wb[i]);
                return r.toString();
            }
        }
        return a + " " + b;
    }

    private static String norm(String s) {
        return Texto.semAcento(s).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]+", " ").trim().replaceAll("\\s+", " ");
    }
}
