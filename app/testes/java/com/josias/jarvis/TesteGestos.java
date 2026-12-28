package com.josias.jarvis;

/** Teste fora do celular: os gestos da Safira no rosto. O que ela escolhe ([gesto:nome]) entra na fila e sai quando ela
 *  fala; nomes soltos viram o gesto certo; os impulsos sem roteiro acontecem, variam e respeitam o sono; nada estoura.
 *  Rodar: app/testes/teste_caixa.sh. */
public class TesteGestos {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        confere("rir".equals(Gestos.normalizar("Risada")) && "timida".equals(Gestos.normalizar("tímida"))
                && "piscadinha".equals(Gestos.normalizar("piscar")) && Gestos.normalizar("voar") == null, "nomes soltos viram o gesto certo");

        Gestos g = new Gestos(1);
        confere(!g.pedir("dançar", 0), "gesto que não existe é ignorado");
        confere(g.pedir("piscadinha", 0), "piscadinha entra na fila");
        g.atualizar(100, "pensando", 0, 0);
        confere(!"piscadinha".equals(g.atual()), "o gesto dela espera ela começar a falar");
        g.atualizar(500, "falando", 0, 0.5f);
        confere("piscadinha".equals(g.atual()), "falando, a piscadinha sai");
        float max = 0;
        for (long t = 500; t < 1200; t += 16) { g.atualizar(t, "falando", 0, 0); max = Math.max(max, g.piscadinha); }
        confere(max > 0.9f, "um olho fecha de verdade (" + max + ")");

        // impulsos: em 2 minutos parada e contente ela faz vários gestos, não sempre o mesmo
        Gestos h = new Gestos(7);
        java.util.Set<String> vistos = new java.util.HashSet<>();
        int n = 0; String antes = null; boolean finito = true;
        for (long t = 0; t < 120_000; t += 16) {
            h.atualizar(t, "espera", 0.8f, 0);
            String at = h.atual();
            if (at != null && !at.equals(antes)) { vistos.add(at); n++; }
            antes = at;
            finito &= Float.isFinite(h.incl) && Float.isFinite(h.aceno) && Math.abs(h.incl) < 20 && Math.abs(h.aceno) < 12;
        }
        confere(n >= 8 && vistos.size() >= 4, "impulsos espontâneos variados: " + n + " gestos, " + vistos);
        confere(finito, "movimentos dentro do limite");

        Gestos z = new Gestos(3);
        boolean quieta = true;
        for (long t = 0; t < 60_000; t += 16) { z.atualizar(t, "pausado", 0.5f, 0); quieta &= z.atual() == null; }
        confere(quieta, "dormindo, ela não gesticula");

        // a deriva não repete: dois trechos de 10 s diferentes
        Gestos d = new Gestos(11);
        float s1 = 0, s2 = 0;
        for (long t = 0; t < 10_000; t += 50) { d.atualizar(t, "espera", 0, 0); s1 += d.deriva; }
        for (long t = 10_000; t < 20_000; t += 50) { d.atualizar(t, "espera", 0, 0); s2 += d.deriva; }
        confere(Math.abs(s1 - s2) > 0.5f, "a cabeça deriva sem ciclo fixo");

        // a marca na fala: some do que é falado e vai para o rosto, mesmo quebrada entre pedaços
        StringBuilder falado = new StringBuilder();
        java.util.List<String> pedidos = new java.util.ArrayList<>();
        com.josias.jarvis.cerebro.Personalidade.aoGesto = pedidos::add;
        com.josias.jarvis.cerebro.Personalidade.Filtro f = new com.josias.jarvis.cerebro.Personalidade.Filtro(falado::append);
        f.pedaco("Ai, você é bobo [ges"); f.pedaco("to:rir] demais. [gesto: piscadinha]"); f.pedaco("\n[afeto:+1]"); f.fim();
        com.josias.jarvis.cerebro.Personalidade.aoGesto = null;
        confere(!falado.toString().contains("[") && falado.toString().contains("bobo") && falado.toString().contains("demais"),
                "a marca não é falada: " + falado.toString().trim());
        confere(pedidos.equals(java.util.Arrays.asList("rir", "piscadinha")), "os gestos vão para o rosto: " + pedidos);

        // do jeito que o modelo escrever: *ri*, (risos), [piscadinha], emoji
        StringBuilder f2 = new StringBuilder();
        java.util.List<String> p2 = new java.util.ArrayList<>();
        com.josias.jarvis.cerebro.Personalidade.aoGesto = p2::add;
        com.josias.jarvis.cerebro.Personalidade.Filtro ff = new com.josias.jarvis.cerebro.Personalidade.Filtro(f2::append);
        ff.pedaco("*ri baixinho* Para com isso (risos), você é muito *bobo*! [pisca"); ff.pedaco("dinha] Tô aqui \uD83D\uDE09 sempre. (amanhã eu vejo)");
        ff.pedaco(" [gesto: dá uma risada]\n[afeto:+2]"); ff.fim();
        com.josias.jarvis.cerebro.Personalidade.aoGesto = null;
        String fala = f2.toString().trim();
        confere(fala.equals("Para com isso, você é muito bobo! Tô aqui sempre. (amanhã eu vejo)"), "só a fala sobra: " + fala);
        confere(p2.equals(java.util.Arrays.asList("rir", "rir", "piscadinha", "piscadinha", "rir")), "cada ação vira gesto: " + p2);

        System.out.println(falhas == 0 ? "TesteGestos: tudo certo" : "TesteGestos: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
