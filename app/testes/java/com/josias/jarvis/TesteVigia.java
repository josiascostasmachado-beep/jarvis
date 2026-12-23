package com.josias.jarvis;

/** Teste fora do celular da decisão do vigia (religar o Jarvis que o sistema matou).
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteVigia {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        confere(VigiaJob.decidir(false, false, true) == VigiaJob.Acao.NADA, "desligado de propósito: não religa");
        confere(VigiaJob.decidir(false, false, false) == VigiaJob.Acao.NADA, "desligado de propósito, sem pareamento: nem avisa");
        confere(VigiaJob.decidir(true, true, true) == VigiaJob.Acao.NADA, "ligado e vivo: nada");
        confere(VigiaJob.decidir(true, false, true) == VigiaJob.Acao.SHELL, "ligado, morto e pareado: religa pelo shell");
        confere(VigiaJob.decidir(true, false, false) == VigiaJob.Acao.AVISAR, "ligado, morto e sem pareamento: avisa para tocar");
        confere(VigiaJob.depoisDeRestaurar(true, false) == VigiaJob.Resultado.RELIGOU && VigiaJob.depoisDeRestaurar(true, true) == VigiaJob.Resultado.RELIGOU,
                "vigia: religou, tira o aviso");
        confere(VigiaJob.depoisDeRestaurar(false, false) == VigiaJob.Resultado.AVISAR, "vigia: não religou, avisa");
        confere(VigiaJob.depoisDeRestaurar(false, true) == VigiaJob.Resultado.TENTAR_DE_NOVO, "vigia: outra restauração em curso, tenta de novo sem aviso falso");
        int ALTA = android.app.NotificationManager.IMPORTANCE_HIGH;
        confere(!Despertador.precisaTocarReserva(true, ALTA, true), "alarme: notificação normal toca sozinha, sem som de reserva");
        confere(Despertador.precisaTocarReserva(false, ALTA, true), "alarme: notificações desligadas, toca o som de reserva");
        confere(Despertador.precisaTocarReserva(true, android.app.NotificationManager.IMPORTANCE_LOW, true), "alarme: canal silenciado, toca o som de reserva");
        confere(Despertador.precisaTocarReserva(true, ALTA, false), "alarme: canal sem som, toca o som de reserva");
        confere(JarvisService.periodoDoCiclo(true) == 1000 && JarvisService.periodoDoCiclo(false) == 5000, "ciclo do serviço: 1 s com a tela acesa, 5 s apagada");
        int base = JarvisAcessibilidade.eventosPara(false), ordens = JarvisAcessibilidade.eventosPara(true);
        confere(base == android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, "acessibilidade sem ordens do Claude: só troca de janela");
        confere((ordens & android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) != 0
                && (ordens & android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SCROLLED) != 0 && (ordens & base) == base,
                "acessibilidade com ordens do Claude: troca de janela, conteúdo e rolagem");
        confere(VigiaJob.A_CADA_MS == 15 * 60 * 1000L, "a cada 15 min (o mínimo do Android)");
        long h = 60 * 60 * 1000L, agora = 100 * h;
        confere(VigiaJob.avisarDeNovo(false, 0, agora), "primeiro aviso: avisa");
        confere(!VigiaJob.avisarDeNovo(true, 0, agora), "aviso ainda na tela: não repete");
        confere(!VigiaJob.avisarDeNovo(false, agora - h, agora), "dispensado há 1 h: espera");
        confere(VigiaJob.avisarDeNovo(false, agora - 2 * h, agora), "dispensado há 2 h: avisa de novo");
        System.out.println(falhas == 0 ? "TesteVigia: tudo certo" : "TesteVigia: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
