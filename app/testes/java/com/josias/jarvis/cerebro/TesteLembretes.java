package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.io.File;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/** Teste fora do celular dos lembretes e alarmes por voz: entender a frase, calcular a hora, listar, apagar só depois do
 *  "sim", repetir, tocar, soneca e religar depois de reiniciar. Rodar: app/testes/teste_caixa.sh. */
public class TesteLembretes {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }
    static void igual(String obtido, String esperado, String o) {
        confere(esperado.equals(obtido), o + (esperado.equals(obtido) ? "" : "\n         esperado: " + esperado + "\n         veio:     " + obtido));
    }

    static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    static long em(int ano, int mes, int dia, int h, int m) { return LocalDateTime.of(ano, mes, dia, h, m).atZone(SP).toInstant().toEpochMilli(); }
    static String hora(long ms) { ZonedDateTime z = java.time.Instant.ofEpochMilli(ms).atZone(SP); return z.toLocalDateTime().toString(); }

    static final class AgendaFalsa implements Lembretes.Agenda {
        final java.util.Map<Integer, Long> marcados = new java.util.HashMap<>();
        boolean exato = true;
        public boolean agendar(int id, boolean alarme, long q) { marcados.put(id, q); return exato; }
        public void cancelar(int id) { marcados.remove(id); }
    }

    static String rota(String t) { Router.Rota r = Lembretes.rota(t); return r == null ? null : r.parametros.get("op"); }

    // quarta-feira, 16/12/2026, 14:00
    static final long AGORA = em(2026, 12, 16, 14, 0);

    static long quando(String frase, long agora) {
        Lembretes.limparTudo();
        Lembretes.responder(frase, agora);
        List<JSONObject> l = Lembretes.todos();
        return l.isEmpty() ? -1 : l.get(0).optLong("quando");
    }

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(SP));
        Lembretes.zonaTeste = SP;
        File tmp = File.createTempFile("lembretes", ".json"); tmp.delete(); tmp.deleteOnExit();
        Lembretes.arquivoTeste = tmp;
        AgendaFalsa ag = new AgendaFalsa();
        Lembretes.usar(ag);

        System.out.println("== quem é lembrete/alarme");
        String[] sim = {"me lembra de ligar pro fornecedor às 18h", "Safira, me acorda às 7", "me lembra daqui 10 minutos de tirar o bolo",
                "cria um alarme pras 6 e meia", "coloca um lembrete amanhã às 9 de pagar a conta de luz", "timer de 5 minutos",
                "me avisa às 15h que eu tenho dentista", "quais são meus alarmes", "cancela o alarme das 7", "apaga meus lembretes",
                "me lembra de comprar pão", "não me deixa esquecer de tomar água às 16h", "me acorda amanhã às 6:30",
                "me lembra todo dia às 8 de tomar o remédio", "tenho algum alarme marcado?", "não precisa mais me acordar amanhã",
                "desperta eu às 5", "lembrete pra sexta às 10 reunião com o João", "me cobra daqui a uma hora de responder o email"};
        for (String s : sim) confere(rota(s) != null, "rota: " + s + " -> " + rota(s));
        String[] nao = {"você lembra de mim?", "me lembra o nome daquela música", "lembra que eu gosto de café", "que horas são",
                "me avisa quando o João mandar mensagem", "sempre me avisa da Maria", "silencia os avisos", "abre o relógio",
                "toca uma música", "tira uma foto", "manda às 3 fotos pro João", "a cada 10 minutos fala oi", "liga o wifi",
                "quanto tempo falta pro natal", "me lembra", "lembra de mim", "eu acordei às 7 hoje", "o despertador do vizinho tocou",
                "todo dia às 7 abre o spotify", "para de me avisar até amanhã", "não me lembra disso amanhã"};
        for (String s : nao) confere(rota(s) == null, "não é: " + s + " -> " + rota(s));

        System.out.println("== roteador: lembrete antes das outras ações, sem roubar as delas");
        String[][] rotas = {{"me avisa às 15h que eu tenho dentista", "acao:lembrete"}, {"Safira, me acorda às 7", "acao:lembrete"},
                {"cancela o alarme das 7", "acao:lembrete"}, {"todo dia às 7 abre o spotify", "acao:tarefa"},
                {"silencia os avisos por 1 hora", "acao:avisos"}, {"sempre me avisa da Maria", "acao:avisos"},
                {"que horas são", "acao:hora_atual"}, {"cancela a rotina da manhã", "acao:tarefa"}};
        for (String[] r : rotas) { String n = Router.classificar(r[0]).nome; confere(r[1].equals(n), "roteador: " + r[0] + " -> " + n); }

        System.out.println("== criar e calcular a hora (agora: quarta 16/12 14:00)");
        Lembretes.limparTudo();
        igual(Lembretes.responder("me lembra de ligar pro fornecedor às 18h", AGORA),
                "Pode deixar! Hoje às 18h eu te lembro de ligar pro fornecedor.", "fala do lembrete");
        igual(hora(Lembretes.todos().get(0).optLong("quando")), "2026-12-16T18:00", "18h hoje");
        confere(ag.marcados.size() == 1, "marcou no Android");
        Lembretes.limparTudo();
        igual(Lembretes.responder("Safira, me acorda às 7", AGORA), "Pode deixar, te acordo amanhã às 7h.", "fala do alarme");
        confere(Lembretes.todos().get(0).optBoolean("alarme"), "é alarme");
        igual(hora(Lembretes.todos().get(0).optLong("quando")), "2026-12-17T07:00", "acordar às 7 é amanhã de manhã");
        igual(hora(quando("me lembra às 3 de buscar o Pedro", AGORA)), "2026-12-16T15:00", "lembrete às 3 = 15h");
        igual(hora(quando("me lembra às 8 de jantar", AGORA)), "2026-12-16T20:00", "lembrete às 8 já passou de manhã: 20h");
        igual(hora(quando("me lembra às 8 da manhã de correr", AGORA)), "2026-12-17T08:00", "8 da manhã: amanhã");
        igual(hora(quando("me lembra às sete e meia da noite de ligar pra mãe", AGORA)), "2026-12-16T19:30", "sete e meia da noite");
        igual(hora(quando("me lembra ao meio-dia de almoçar", AGORA)), "2026-12-17T12:00", "meio-dia amanhã");
        igual(hora(quando("me lembra daqui 10 minutos de tirar o bolo", AGORA)), "2026-12-16T14:10", "daqui 10 minutos");
        igual(hora(quando("me lembra daqui a uma hora e meia de sair", AGORA)), "2026-12-16T15:30", "uma hora e meia");
        igual(hora(quando("me lembra em meia hora de ver o forno", AGORA)), "2026-12-16T14:30", "meia hora");
        igual(hora(quando("cria um alarme pras 6 e meia", AGORA)), "2026-12-16T18:30", "alarme 6 e meia, ainda dá hoje 18:30");
        igual(hora(quando("me acorda amanhã às 6:30", AGORA)), "2026-12-17T06:30", "amanhã 6:30");
        igual(hora(quando("me acorda às 18h30", AGORA)), "2026-12-16T18:30", "18h30");
        igual(hora(quando("coloca um lembrete amanhã às 9 de pagar a conta de luz", AGORA)), "2026-12-17T09:00", "amanhã às 9");
        igual(hora(quando("lembrete pra sexta às 10 reunião com o João", AGORA)), "2026-12-18T10:00", "sexta às 10");
        igual(hora(quando("me lembra na quarta às 10 de levar o carro", AGORA)), "2026-12-23T10:00", "quarta já passou das 10: próxima");
        igual(hora(quando("me lembra dia 20 às 9 da manhã de pagar o aluguel", AGORA)), "2026-12-20T09:00", "dia 20");
        igual(hora(quando("me lembra dia 5 às 9 da manhã de pagar o cartão", AGORA)), "2027-01-05T09:00", "dia 5: mês que vem");
        igual(hora(quando("me lembra depois de amanhã às 14h de ir no banco", AGORA)), "2026-12-18T14:00", "depois de amanhã");
        igual(hora(quando("me acorda às vinte e três horas", AGORA)), "2026-12-16T23:00", "vinte e três horas");
        igual(hora(quando("me lembra hoje à noite às 9 de ver o jogo", AGORA)), "2026-12-16T21:00", "hoje à noite às 9");
        igual(hora(quando("me acorda à meia-noite", AGORA)), "2026-12-17T00:00", "meia-noite");
        igual(hora(quando("timer de 5 minutos", AGORA)), "2026-12-16T14:05", "timer 5 min");
        Lembretes.limparTudo();
        igual(Lembretes.responder("timer de 5 minutos", AGORA), "Timer de 5 minutos valendo.", "fala do timer");

        System.out.println("== títulos e falas");
        Lembretes.limparTudo();
        igual(Lembretes.responder("me avisa às 15h que eu tenho dentista", AGORA), "Pode deixar! Hoje às 15h eu te lembro que você tem dentista.", "que eu tenho -> que você tem");
        Lembretes.limparTudo();
        igual(Lembretes.responder("me lembra daqui 10 minutos de tirar o bolo", AGORA), "Pode deixar! Daqui a 10 minutos eu te lembro de tirar o bolo.", "daqui a 10 min");
        Lembretes.limparTudo();
        igual(Lembretes.responder("lembrete pra sexta às 10 reunião com o João", AGORA), "Pode deixar! Depois de amanhã às 10h eu te lembro: reunião com o João.", "sem conector");
        Lembretes.limparTudo();
        igual(Lembretes.responder("me lembra às 18h", AGORA), "Pode deixar! Hoje às 18h eu te chamo.", "sem título");
        JSONObject it = Lembretes.todos().get(0);
        igual(Lembretes.fraseDisparo(it), "Ei, Josias! Deu a hora que você me pediu pra te chamar.", "disparo sem título");
        Lembretes.limparTudo();
        Lembretes.responder("me lembra de ligar pro fornecedor às 18h", AGORA);
        igual(Lembretes.fraseDisparo(Lembretes.todos().get(0)), "Ei, Josias! Tá na hora de ligar pro fornecedor.", "disparo com título");
        confere(Lembretes.feito("Pode deixar! Hoje às 18h eu te lembro de ligar pro fornecedor."), "feito()");
        igual(Lembretes.responder("me lembra de ligar pro fornecedor às 18h", AGORA), "Esse já tava marcado: lembrete de hoje às 18h, ligar pro fornecedor.", "duplicado");
        ag.exato = false;
        Lembretes.limparTudo();
        confere(Lembretes.responder("me acorda às 7", AGORA).endsWith("pode atrasar uns minutinhos."), "avisa quando não é exato");
        ag.exato = true;

        System.out.println("== falta a hora: pergunta e entende a resposta");
        Lembretes.limparTudo();
        igual(Lembretes.responder("me lembra de comprar pão", AGORA), "Que horas eu te lembro de comprar pão?", "pergunta a hora");
        confere(Lembretes.respondeHora("às 7 da noite", AGORA + 5000), "reconhece a resposta de hora");
        igual(Lembretes.atenderPendente("às 7 da noite", AGORA + 5000), "Pode deixar! Hoje às 19h eu te lembro de comprar pão.", "criou com a hora respondida");
        igual(Lembretes.responder("me acorda amanhã", AGORA), "Te acordo que horas amanhã?", "acordar sem hora");
        igual(Lembretes.atenderPendente("seis e meia", AGORA + 3000), "Pode deixar, te acordo amanhã às 6:30.", "resposta só com o número");
        Lembretes.responder("me lembra de comprar pão", AGORA);
        confere(Lembretes.atenderPendente("qual a previsão do tempo", AGORA + 2000) == null, "outra conversa solta a pergunta");
        confere(Lembretes.atenderPendente("às 7", AGORA + 3000) == null, "e não fica pendurada");
        Lembretes.responder("me lembra de comprar pão", AGORA);
        confere(Lembretes.atenderPendente("às 7", AGORA + 120_000) == null, "pergunta vence em 1 minuto");

        System.out.println("== listar");
        Lembretes.limparTudo();
        igual(Lembretes.responder("quais são meus alarmes", AGORA), "Não tem nenhum alarme marcado.", "nada marcado");
        Lembretes.responder("me acorda às 7", AGORA);
        Lembretes.responder("me lembra de ligar pro fornecedor às 18h", AGORA);
        igual(Lembretes.responder("o que eu tenho marcado?", AGORA), "Tem 2: lembrete hoje às 18h, ligar pro fornecedor; alarme amanhã às 7h.", "lista tudo");
        igual(Lembretes.responder("quais alarmes eu tenho", AGORA), "Só um: alarme amanhã às 7h.", "lista só alarmes");

        System.out.println("== apagar sempre pergunta antes");
        int antes = Lembretes.todos().size();
        igual(Lembretes.responder("cancela o alarme das 7", AGORA), "Apago o alarme de amanhã às 7h? Fala sim ou não.", "pergunta antes");
        confere(Lembretes.todos().size() == antes, "ainda não apagou");
        igual(Lembretes.atenderPendente("não", AGORA + 2000), "Beleza, deixei como estava.", "não: fica");
        confere(Lembretes.todos().size() == antes, "continua lá");
        Lembretes.responder("cancela o alarme das 7", AGORA);
        igual(Lembretes.atenderPendente("sim", AGORA + 2000), "Pronto, apaguei o alarme de amanhã às 7h.", "sim: apaga");
        confere(Lembretes.todos().size() == antes - 1 && !ag.marcados.containsValue(em(2026, 12, 17, 7, 0)), "tirou da lista e do Android");
        Lembretes.responder("cancela o alarme das 7", AGORA);
        confere(Lembretes.atenderPendente("sim", AGORA + 120_000) == null, "sim depois de 1 minuto não apaga");
        igual(Lembretes.responder("apaga o lembrete do fornecedor", AGORA), "Apago o lembrete de hoje às 18h, ligar pro fornecedor? Fala sim ou não.", "acha pelo título");
        Lembretes.atenderPendente("pode apagar", AGORA + 1000);
        confere(Lembretes.todos().isEmpty(), "apagou pelo título");
        igual(Lembretes.responder("cancela o alarme das 7", AGORA), "Não tem nenhum alarme marcado pra apagar.", "nada pra apagar");

        Lembretes.limparTudo();
        Lembretes.responder("me acorda às 6", AGORA);
        Lembretes.responder("me acorda às 7", AGORA);
        igual(Lembretes.responder("cancela o alarme", AGORA),
                "Tem 2 alarmes: o primeiro, alarme de amanhã às 6h; o segundo, alarme de amanhã às 7h. Qual eu apago?", "vários: pergunta qual");
        igual(Lembretes.atenderPendente("o das 7", AGORA + 2000), "Pronto, apaguei o alarme de amanhã às 7h.", "escolhe pela hora");
        Lembretes.responder("me acorda às 7", AGORA);
        Lembretes.responder("cancela o alarme", AGORA);
        igual(Lembretes.atenderPendente("o primeiro", AGORA + 2000), "Pronto, apaguei o alarme de amanhã às 6h.", "escolhe pela ordem");
        Lembretes.responder("me acorda às 6", AGORA);
        igual(Lembretes.responder("apaga todos os alarmes", AGORA), "Apago os 2 alarmes? Fala sim ou não.", "todos: pergunta");
        Lembretes.atenderPendente("isso", AGORA + 1000);
        confere(Lembretes.todos().isEmpty() && ag.marcados.isEmpty(), "apagou todos");
        Lembretes.responder("me acorda às 7", AGORA);
        igual(Lembretes.responder("não precisa mais me acordar amanhã", AGORA), "Apago o alarme de amanhã às 7h? Fala sim ou não.", "não precisa mais me acordar");
        Lembretes.atenderPendente("sim", AGORA + 1000);

        System.out.println("== repetir");
        Lembretes.limparTudo();
        igual(Lembretes.responder("me lembra todo dia às 8 de tomar o remédio", AGORA), "Pode deixar! Todo dia às 8h eu te lembro de tomar o remédio.", "todo dia");
        igual(hora(Lembretes.todos().get(0).optLong("quando")), "2026-12-17T08:00", "próximo: amanhã 8h");
        Lembretes.limparTudo();
        igual(Lembretes.responder("me acorda de segunda a sexta às 6", AGORA), "Pode deixar, te acordo de segunda a sexta às 6h.", "dias úteis");
        Lembretes.limparTudo();
        Lembretes.responder("me acorda toda segunda e quarta às 6", AGORA);
        igual(hora(Lembretes.todos().get(0).optLong("quando")), "2026-12-21T06:00", "segunda e quarta: próxima segunda");
        Lembretes.limparTudo();
        igual(Lembretes.responder("me lembra a cada 2 horas de beber água", AGORA), "Pode deixar! A cada 2 horas eu te lembro de beber água.", "a cada 2 horas");
        igual(hora(Lembretes.todos().get(0).optLong("quando")), "2026-12-16T16:00", "primeiro em 2 h");

        System.out.println("== tocar, soneca e reiniciar");
        Lembretes.limparTudo();
        Lembretes.responder("me lembra todo dia às 8 de tomar o remédio", AGORA);
        int id = Lembretes.todos().get(0).optInt("id");
        JSONObject tocou = Lembretes.disparar(id, em(2026, 12, 17, 8, 0));
        confere(tocou != null && tocou.optString("titulo").equals("tomar o remédio"), "disparou o certo");
        igual(hora(Lembretes.todos().get(0).optLong("quando")), "2026-12-18T08:00", "repetido passa pro dia seguinte");
        Lembretes.limparTudo();
        Lembretes.responder("me lembra de ligar pro fornecedor às 18h", AGORA);
        id = Lembretes.todos().get(0).optInt("id");
        Lembretes.disparar(id, em(2026, 12, 16, 18, 0));
        confere(Lembretes.todos().isEmpty(), "de uma vez some depois de tocar");
        igual(Lembretes.responder("me lembra de novo daqui 10 minutos", em(2026, 12, 16, 18, 1)),
                "Combinado! Daqui a 10 minutos eu te lembro de ligar pro fornecedor.", "de novo usa o último");
        Lembretes.limparTudo();
        JSONObject son = Lembretes.adiar(true, "", "", Lembretes.SONECA_MIN, em(2026, 12, 17, 7, 0));
        igual(hora(son.optLong("quando")), "2026-12-17T07:10", "soneca de 10 minutos");
        Lembretes.limparTudo();
        Lembretes.responder("me acorda às 7", AGORA);
        Lembretes.responder("me lembra de ligar pro fornecedor às 18h", AGORA);
        Lembretes.responder("me lembra todo dia às 8 de tomar o remédio", AGORA);
        ag.marcados.clear();
        List<JSONObject> perdidos = Lembretes.reagendar(em(2026, 12, 16, 20, 0));
        confere(perdidos.size() == 1 && perdidos.get(0).optString("titulo").contains("fornecedor"), "reiniciou: avisa o que passou");
        confere(Lembretes.todos().size() == 2 && ag.marcados.size() == 2, "remarcou o resto no Android");
        Lembretes.limparTudo();
        igual(Lembretes.fraseAlarmeDesligado("", em(2026, 12, 17, 7, 0)), "Bom dia, Josias!", "bom dia ao desligar");

        System.out.println(falhas == 0 ? "TUDO OK (lembretes)" : falhas + " FALHA(S) (lembretes)");
        if (falhas > 0) System.exit(1);
    }
}
