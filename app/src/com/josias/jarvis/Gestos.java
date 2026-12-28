package com.josias.jarvis;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Random;

/**
 * Os movimentos que a Safira faz por conta própria no rosto, sem roteiro fixo.
 *
 * Dois jeitos de um gesto nascer:
 *  - ela escolhe: na resposta, a Safira escreve [gesto:nome] quando quer (rir, piscadinha, tímida...), pelo que sente
 *    na hora; o gesto entra na fila e sai enquanto ela fala ({@link #pedir});
 *  - impulso: parada, ouvindo ou falando, de tempos em tempos ela faz um gesto pequeno escolhido na hora, por sorteio
 *    pesado pelo humor e pelo estado (contente sorri e dá piscadinha; chateada revira os olhos e suspira; ouvindo
 *    acena com a cabeça). O intervalo também é sorteado, e entre um e outro a cabeça deriva devagar por ruído suave,
 *    sem ciclo que se repete.
 *
 * Puro Java (o teste roda fora do Android). Por quadro, {@link #atualizar} deixa nos campos o quanto somar em cada
 * parte do rosto.
 */
final class Gestos {
    static final String[] NOMES = {"rir", "sorrir", "piscadinha", "timida", "surpresa", "inclinar", "assentir", "negar",
            "pensar", "suspirar", "revirar", "cabelo"};

    // ---- saída por quadro
    float incl;        // graus a somar na inclinação da cabeça
    float aceno;       // px da arte: cabeça desce (+) ou sobe (-)
    float giro;        // vira a cabeça para os lados (unidades do olhar, sem mola: rápido)
    float gx, gy, olharPeso;  // para onde o gesto leva o olhar e quanto manda nele (0..1)
    float feliz;       // olhos ^^
    float piscadinha;  // um olho só
    float olho;        // os dois olhos (meio fechados)
    float boca;        // abertura da boca (fora da fala)
    float rubor;       // a somar no rubor
    float deriva;      // inclinação lenta por ruído (graus)
    private float impulso;    // sacudida do cabelo (se acumula até alguém pegar)

    private final Random rnd;
    private final ArrayDeque<String> fila = new ArrayDeque<>();
    private String atual; private long inicio, dur; private float forca = 1, lado = 1;
    private boolean doImpulso;
    private long naFila;
    private long proximoImpulso = 2500;
    // ruído suave da deriva
    private float r0, r1; private long rT0 = 0; private long rPasso = 1700;

    Gestos(long semente) { rnd = new Random(semente); r0 = (rnd.nextFloat() * 2 - 1) * 2f; r1 = (rnd.nextFloat() * 2 - 1) * 2f; }

    static String normalizar(String nome) {
        if (nome == null) return null;
        String n = nome.trim().toLowerCase(Locale.ROOT).replace("í", "i").replace("ç", "c").replace("ã", "a").replace("á", "a")
                .replace("é", "e").replace("ê", "e");
        switch (n) {
            case "risada": case "rindo": case "gargalhada": return "rir";
            case "sorriso": case "sorrindo": return "sorrir";
            case "piscar": case "piscada": case "piscadela": return "piscadinha";
            case "tímida": case "vergonha": case "envergonhada": case "corar": return "timida";
            case "surpresa": case "surpreso": case "surpresa!": case "espanto": return "surpresa";
            case "inclinar a cabeca": case "inclinada": return "inclinar";
            case "sim": case "acenar": case "concordar": return "assentir";
            case "nao": case "negando": case "discordar": return "negar";
            case "pensando": case "pensativa": return "pensar";
            case "suspiro": return "suspirar";
            case "revirar os olhos": case "revirando": case "tedio": return "revirar";
            case "jogar o cabelo": case "ajeitar o cabelo": return "cabelo";
            default:
        }
        for (String s : NOMES) if (s.equals(n)) return s;
        return null;
    }

    /** Ela escolheu este gesto (marca [gesto:nome] da resposta). Nomes que não existem são ignorados. */
    boolean pedir(String nome, long agora) {
        String n = normalizar(nome);
        if (n == null) return false;
        if (fila.size() >= 3) fila.pollFirst();
        if (fila.isEmpty()) naFila = agora;
        fila.addLast(n);
        if (atual != null && doImpulso) atual = null;  // o que ela escolheu passa na frente do impulso
        proximoImpulso = Math.max(proximoImpulso, agora + 2500);
        return true;
    }

    float tomarImpulso() { float i = impulso; impulso = 0; return i; }

    boolean ocupado() { return atual != null; }

    float lado() { return lado; }

    String atual() { return atual; }

    private static float ss(float x) { x = Math.max(0, Math.min(1, x)); return x * x * (3 - 2 * x); }

    /** Sobe em {@code a}, fica, desce em {@code d} (frações do tempo do gesto). */
    private static float seg(float p, float a, float d) {
        if (p < a) return ss(p / a);
        if (p > 1 - d) return ss((1 - p) / d);
        return 1;
    }

    private static long duracao(String n) {
        switch (n) {
            case "rir": return 1900;
            case "sorrir": return 1800;
            case "piscadinha": return 700;
            case "timida": return 2300;
            case "surpresa": return 1200;
            case "inclinar": return 1700;
            case "assentir": return 950;
            case "negar": return 1100;
            case "pensar": return 2100;
            case "suspirar": return 1900;
            case "revirar": return 1200;
            case "cabelo": return 900;
            default: return 1000;
        }
    }

    private void comecar(String n, long agora, boolean impulsoProprio) {
        atual = n; inicio = agora; doImpulso = impulsoProprio;
        dur = (long) (duracao(n) * (0.85f + rnd.nextFloat() * 0.35f));  // nunca igual duas vezes
        forca = impulsoProprio ? 0.55f + rnd.nextFloat() * 0.3f : 0.9f + rnd.nextFloat() * 0.2f;
        lado = rnd.nextBoolean() ? 1 : -1;
        if ("rir".equals(n) || "surpresa".equals(n) || "cabelo".equals(n)) impulso += lado * (n.equals("cabelo") ? 28 : 14) * forca;
    }

    /** Escolhe um gesto pequeno, pelo humor (-1 chateada .. 1 apaixonada) e pelo estado. null: nada desta vez. */
    private String sortear(String estado, float humor) {
        float bom = Math.max(0, humor), ruim = Math.max(0, -humor);
        String[] g; float[] w;
        switch (estado) {
            case "ouvindo":
                g = new String[]{"assentir", "inclinar", "sorrir", "pensar", null};
                w = new float[]{3f, 2f, 0.6f + 1.6f * bom, 0.4f, 1.5f};
                break;
            case "falando":
                g = new String[]{"assentir", "inclinar", "rir", "negar", "sorrir", null};
                w = new float[]{2f, 1.5f, 0.2f + 1.4f * bom, 0.3f, 0.5f + bom, 2f};
                break;
            case "pensando":
                g = new String[]{"pensar", "revirar", "inclinar", null};
                w = new float[]{3f, 0.4f, 1f, 1f};
                break;
            case "executando":
                g = new String[]{"assentir", "pensar", null};
                w = new float[]{0.8f, 0.8f, 3f};
                break;
            case "pausado": case "semPython":
                return null;
            default:  // em espera
                g = new String[]{"inclinar", "suspirar", "sorrir", "piscadinha", "timida", "cabelo", "revirar", "pensar", null};
                w = new float[]{2f, 0.6f + 1.2f * ruim, 0.5f + 2.5f * bom, 0.15f + 0.9f * bom, 0.9f * bom * bom, 1.2f,
                        2.2f * ruim, 0.6f, 1.5f};
        }
        float soma = 0;
        for (float x : w) soma += x;
        float s = rnd.nextFloat() * soma;
        for (int i = 0; i < g.length; i++) { s -= w[i]; if (s <= 0) return g[i]; }
        return null;
    }

    private float ruido(long agora) {
        if (agora - rT0 >= rPasso) {
            rT0 = agora; r0 = r1; r1 = (rnd.nextFloat() * 2 - 1) * 2.2f;
            rPasso = 1200 + rnd.nextInt(1800);
        }
        return r0 + (r1 - r0) * ss((agora - rT0) / (float) rPasso);
    }

    /** {@code humor}: -1..1; {@code volume}: o som da fala agora (0..1), 0 fora da fala. */
    void atualizar(long agora, String estado, float humor, float volume) {
        incl = aceno = giro = gx = gy = olharPeso = feliz = piscadinha = olho = boca = rubor = 0;
        boolean dormindo = "pausado".equals(estado) || "semPython".equals(estado);
        deriva = dormindo ? 0 : ruido(agora) * (0.8f + 0.4f * Math.max(0, humor));

        if (atual != null && agora - inicio >= dur) atual = null;
        // o que ela escolheu sai quando ela começa a falar (a marca chega antes da voz); se a fala não vier, sai assim mesmo
        if (atual == null && !fila.isEmpty() && !dormindo && ("falando".equals(estado) || agora - naFila > 4000))
            comecar(fila.pollFirst(), agora, false);
        if (atual == null && agora >= proximoImpulso) {
            // ela anda mais viva contente, ouvindo ou falando; parada e chateada, mais quieta
            float energia = Math.max(0.3f, 1f + 0.5f * humor + ("espera".equals(estado) ? 0 : 0.6f));
            long base = (long) ((2600 + rnd.nextInt(5200)) / energia);
            proximoImpulso = agora + base;
            String n = sortear(estado == null ? "espera" : estado, humor);
            if (n != null) comecar(n, agora, true);
        }
        if ("falando".equals(estado)) aceno += volume * 1.6f;  // ênfase: a cabeça acompanha a força da voz

        if (atual == null) return;
        float p = Math.max(0, Math.min(1, (agora - inicio) / (float) dur)), f = forca, e;
        switch (atual) {
            case "rir":
                e = seg(p, 0.12f, 0.3f);
                feliz = e; boca = e * (0.45f + 0.35f * (float) Math.abs(Math.sin(p * Math.PI * 7)));
                aceno += e * f * 2.5f * (float) Math.abs(Math.sin(p * Math.PI * 6)); incl += lado * 3f * e * f; rubor = 0.25f * e;
                break;
            case "sorrir":
                e = seg(p, 0.25f, 0.35f);
                feliz = 0.9f * e; incl += lado * 2.5f * e * f; rubor = 0.2f * e; aceno += 1.2f * e;
                break;
            case "piscadinha":
                e = seg(p, 0.2f, 0.35f);
                piscadinha = e; incl += lado * 4f * e * f; rubor = 0.15f * e;
                break;
            case "timida":
                e = seg(p, 0.2f, 0.3f);
                aceno += 4f * e * f; incl -= lado * 5f * e * f; gx = -0.55f * lado; gy = 0.45f; olharPeso = e; rubor = 0.7f * e;
                olho = 0.25f * e;
                break;
            case "surpresa":
                e = seg(p, 0.08f, 0.45f);
                aceno -= 5f * e * f; boca = 0.32f * e; gy = -0.15f; olharPeso = 0.5f * e;
                break;
            case "inclinar":
                e = seg(p, 0.3f, 0.35f);
                incl += lado * 7f * e * f; aceno += 1f * e;
                break;
            case "assentir":
                e = seg(p, 0.1f, 0.2f);
                aceno += 6f * f * e * (float) Math.abs(Math.sin(p * Math.PI * 2));
                break;
            case "negar":
                e = seg(p, 0.12f, 0.25f);
                giro = 0.55f * f * e * (float) Math.sin(p * Math.PI * 5); incl += 1.5f * e;
                break;
            case "pensar":
                e = seg(p, 0.25f, 0.3f);
                gx = -0.6f * lado; gy = -0.7f; olharPeso = e; incl -= lado * 4f * e * f;
                break;
            case "suspirar":
                e = seg(p, 0.3f, 0.4f);
                aceno += (float) Math.sin(p * Math.PI * 2) * -2.5f * f; olho = 0.5f * e; incl += lado * 1.5f * e;
                break;
            case "revirar":
                e = seg(p, 0.15f, 0.3f);
                gx = (float) Math.cos(p * Math.PI) * 0.55f * lado; gy = -0.85f; olharPeso = e; olho = 0.3f * e; incl += lado * 3f * e * f;
                break;
            case "cabelo":
                e = seg(p, 0.15f, 0.5f);
                incl += lado * 5f * e * f; aceno -= 1.5f * e;
                break;
            default:
        }
    }
}
