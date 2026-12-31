package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Teste fora do celular da memória da conversa da Safira: o que aconteceu há pouco vai inteiro (com a hora e o que ela
 *  fez no celular), o mais antigo vira resumo, e o sistema diz que isso é memória dela. Rodar: app/testes/teste_caixa.sh. */
public class TesteHistorico {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static final long MIN = 60_000L;

    public static void main(String[] a) throws Exception {
        File pasta = Files.createTempDirectory("historico").toFile();
        Memoria.arquivoTeste = new File(pasta, "historico.jsonl");
        Historico.arquivoTeste = new File(pasta, Historico.ARQUIVO_RESUMO);
        Historico.fusoTeste = ZoneId.of("America/Sao_Paulo");
        long agora = ZonedDateTime.of(2026, 12, 17, 18, 30, 0, 0, Historico.fusoTeste).toInstant().toEpochMilli();

        // horas
        confere(Historico.quando(agora - 20_000, agora).equals("agora há pouco"), "menos de 1 min");
        confere(Historico.quando(agora - 7 * MIN, agora).equals("há 7 min"), "há 7 min");
        confere(Historico.quando(agora - 125 * MIN, agora).equals("hoje às 16:25"), "hoje: " + Historico.quando(agora - 125 * MIN, agora));
        confere(Historico.quando(agora - 22 * 60 * MIN, agora).equals("ontem às 20:30"), "ontem: " + Historico.quando(agora - 22 * 60 * MIN, agora));
        confere(Historico.quando(agora - 3 * 24 * 60 * MIN, agora).equals("14/12 às 18:30"), "dias antes");

        // uma conversa de antes (há 2 h) e a pesquisa da furadeira pelo agente há poucos minutos
        String longa = "A Furadeira Bosch GSB 13 RE de 650 W está por R$ 389 no Mercado Livre, com frete grátis; "
                + "a Makita HP1640 sai por R$ 420 e a Black+Decker por R$ 199. " + "x".repeat(300) + " FIM-DA-RESPOSTA";
        for (int i = 0; i < 8; i++)
            Memoria.salvarTroca("conversa velha " + i, "resposta velha " + i, "api:Luna", agora - (130 - i) * MIN);
        Memoria.salvarTroca("abre o Mercado Livre e procura furadeira", longa, "acao:agente", agora - 9 * MIN);
        Memoria.salvarTroca("qual delas você acha melhor?", "A Bosch, pelo preço e pela potência.", "api:Luna", agora - 6 * MIN);
        Memoria.salvarTroca("retoma a pesquisa", "Voltei na busca da furadeira, tá na tela.", "acao:agente", agora - 2 * MIN);

        List<Memoria.Troca> todas = Memoria.trocas(Historico.LER_MAX);
        confere(todas.size() == 11, "lê as trocas: " + todas.size());
        Memoria.Troca furadeira = todas.get(8);
        confere(furadeira.resposta.endsWith("FIM-DA-RESPOSTA") && furadeira.acao() && furadeira.quando == agora - 9 * MIN,
                "resposta inteira, com a hora e marcada como ação");
        confere(!todas.get(9).acao(), "conversa não é ação");

        // tudo cabe no orçamento da API: as recentes vão inteiras
        Historico.Resumo vazio = Historico.resumo();
        confere(vazio.texto.isEmpty() && vazio.ate == 0, "sem resumo ainda");
        List<Memoria.Troca> rec = Historico.recentes(todas, vazio, Historico.ORCAMENTO_API, Historico.FALA_MAX_API);
        confere(rec.size() == 11, "API: cabem as 11");
        List<JSONObject> m = Conversa.mensagens("SISTEMA", "e aí, qual era o preço?", rec, "", agora, Historico.FALA_MAX_API);
        String tudo = juntar(m);
        confere(tudo.contains("[há 9 min · pedido que você fez no celular pelo agente de tela; sua resposta foi o resultado] abre o Mercado Livre e procura furadeira"),
                "pedido do agente com a hora e o que ela fez");
        confere(tudo.contains("R$ 389") && tudo.contains("[há 2 min · pedido que você fez no celular pelo agente de tela; sua resposta foi o resultado] retoma a pesquisa"),
                "o resultado da busca e o \"retoma\" estão na memória");
        confere(tudo.contains("[há 6 min] qual delas você acha melhor?"), "conversa com a hora");
        confere(tudo.contains("[hoje às 16:20] conversa velha 0"), "a de 2 h atrás com a hora do dia");
        JSONObject ultima = m.get(m.size() - 1);
        confere(ultima.getString("role").equals("user") && ultima.getString("content").startsWith("e aí, qual era o preço?")
                && !ultima.getString("content").contains("[há") && !ultima.getString("content").contains("[hoje"), "a pergunta de agora sem colchete de hora");
        confere(Personalidade.pergunta(m).equals("e aí, qual era o preço?"), "pergunta() continua achando a fala de agora");
        confere(m.get(m.size() - 2).getString("role").equals("assistant"), "alterna user/assistant");

        // modelo do celular: orçamento curto, fica o mais novo
        List<Memoria.Troca> loc = Historico.recentes(todas, vazio, Historico.ORCAMENTO_LOCAL, Historico.FALA_MAX_LOCAL);
        confere(!loc.isEmpty() && loc.get(loc.size() - 1).pergunta.equals("retoma a pesquisa"), "local: termina na mais nova (" + loc.size() + ")");
        List<Memoria.Troca> apertado = Historico.recentes(todas, vazio, 400, Historico.FALA_MAX_LOCAL);
        confere(apertado.size() == 2 && apertado.get(0).pergunta.equals("qual delas você acha melhor?"), "orçamento curto: só as mais novas (" + apertado.size() + ")");
        String tudoLocal = juntar(Conversa.mensagens("S", "oi", loc, "", agora, Historico.FALA_MAX_LOCAL));
        confere(!tudoLocal.contains("FIM-DA-RESPOSTA"), "local: resposta longa cortada");

        // instrução: é memória dela, com a hora de agora, e ela não diz que foi coincidência
        String ins = Historico.instrucao(vazio, agora, false);
        confere(ins.startsWith("MEMÓRIA DA CONVERSA (é sua): agora são 18:30 de quinta-feira, 17/12."), "hora de agora: " + ins.substring(0, 80));
        confere(ins.contains("coincidência") && ins.contains("assuma que lembra") && ins.contains("não lembra, sem inventar"), "admite o que lembra e não inventa");
        confere(!ins.contains("lembrança mais vaga"), "sem resumo, sem a parte vaga");

        // o que já pode ir para o resumo: só as velhas (fora dos 30 min e fora das 4 últimas)
        List<Memoria.Troca> velhas = Historico.paraResumir(todas, vazio, agora);
        confere(velhas.size() == 7 && velhas.get(0).pergunta.equals("conversa velha 0") && velhas.get(6).pergunta.equals("conversa velha 6"),
                "para resumir: 7 velhas (a 8ª é uma das 4 últimas): " + velhas.size());

        // compactar: o modelo recebe o anterior e as velhas e o resumo novo entra no sistema
        List<List<JSONObject>> pedidos = new ArrayList<>();
        Conversa.apiTeste = msgs -> { pedidos.add(msgs); return "O Josias conversou comigo à tarde sobre coisas velhas."; };
        confere(Historico.compactar(agora), "compactou");
        confere(pedidos.size() == 1 && pedidos.get(0).get(0).optString("content").equals(Historico.SISTEMA_RESUMO), "um pedido de resumo");
        String pedido = pedidos.get(0).get(1).optString("content");
        confere(pedido.contains("RESUMO ANTERIOR:\n(nenhum)") && pedido.contains("[17/12 16:20] Josias: conversa velha 0") && !pedido.contains("furadeira"),
                "o pedido leva só as velhas, com dia e hora");
        Historico.Resumo r = Historico.resumo();
        confere(r.texto.startsWith("O Josias conversou comigo") && r.ate == agora - 124 * MIN, "resumo guardado até a última velha");
        List<Memoria.Troca> depois = Historico.recentes(Memoria.trocas(Historico.LER_MAX), r, Historico.ORCAMENTO_API, Historico.FALA_MAX_API);
        confere(depois.size() == 4 && depois.get(0).pergunta.equals("conversa velha 7"), "as resumidas saem do prompt: " + depois.size());
        String insR = Historico.instrucao(r, agora, false);
        confere(insR.contains("Antes disso, lembrança mais vaga: O Josias conversou comigo"), "o resumo vai no sistema");

        // pouca coisa nova: não chama o modelo
        confere(!Historico.compactar(agora + MIN) && pedidos.size() == 1, "sem velhas suficientes, não resume");

        // na segunda vez o resumo anterior vai junto
        for (int i = 0; i < 6; i++) Memoria.salvarTroca("mais " + i, "ok " + i, "acao:abrir_app", agora + (i + 1) * MIN);
        confere(Historico.compactar(agora + 60 * MIN) && pedidos.size() == 2, "compacta de novo depois");
        String pedido2 = pedidos.get(1).get(1).optString("content");
        confere(pedido2.contains("RESUMO ANTERIOR:\nO Josias conversou comigo") && pedido2.contains("furadeira") && pedido2.contains(", comando no celular] Josias: abre o Mercado Livre"),
                "junta o resumo anterior com a busca da furadeira (comando no celular)");
        Conversa.apiTeste = null;

        // o agente de tela passa pelo Cérebro e a busca fica no histórico (antes só a conversa ficava)
        Memoria.arquivoTeste = new File(pasta, "historico2.jsonl");
        TesteAgente.Celular cel = TesteAgente.celularML();
        TesteAgente.Roteiro mod = new TesteAgente.Roteiro();
        mod.respostas.addAll(Arrays.asList(
                "{\"acao\":\"abrir_app\",\"app\":\"Mercado Livre\"}",
                "{\"acao\":\"digitar\",\"texto\":\"furadeira\",\"indice\":1}",
                "{\"acao\":\"concluir\",\"resposta\":\"Achei a Furadeira Bosch 500W.\",\"sucesso\":true}"));
        Cerebro cb = new Cerebro(new TesteAgente.Amb(), cel, null, mod);
        cb.agente().ritmoPct = 0;
        String res = cb.processar("abre o Mercado Livre e procura furadeira");
        List<Memoria.Troca> h = Memoria.trocas(10);
        confere(res.equals("Achei a Furadeira Bosch 500W.") && h.size() == 1 && h.get(0).modelo.equals("acao:agente")
                && h.get(0).resposta.equals(res) && h.get(0).pergunta.equals("abre o Mercado Livre e procura furadeira"),
                "a ação do agente vai para o histórico: " + (h.isEmpty() ? "(vazio)" : h.get(0).modelo));
        cb.processar("codigo abacaxi azul");
        h = Memoria.trocas(10);
        confere(h.size() == 2 && !h.get(1).pergunta.contains("abacaxi") && h.get(1).modelo.equals("acao:confirmacao"), "o código falado nunca vai para o histórico");

        // histórico grande (meses de conversa): lê só o fim, certo e rápido
        Memoria.arquivoTeste = new File(pasta, "historico_grande.jsonl");
        long base = 1_700_000_000_000L;
        StringBuilder grande = new StringBuilder();
        for (int i = 0; i < 20000; i++) {
            grande.append(new org.json.JSONObject().put("ts", java.time.Instant.ofEpochMilli(base + i * 1000L).toString())
                    .put("pergunta", "pergunta " + i + " ção ñ 🎵").put("resposta", i % 50 == 0 ? "Erro: caiu" : "resposta " + i + " é ü " + "x".repeat(i % 300))
                    .put("modelo", "api:Luna")).append('\n');
        }
        java.nio.file.Files.write(Memoria.arquivoTeste.toPath(), grande.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        System.out.println("   histórico de teste: " + (Memoria.arquivoTeste.length() / 1024) + " KB");
        long t0 = System.nanoTime();
        List<Memoria.Troca> fim = Memoria.trocas(10);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        confere(fim.size() == 10 && fim.get(9).pergunta.equals("pergunta 19999 ção ñ 🎵") && fim.get(0).pergunta.equals("pergunta 19990 ção ñ 🎵"),
                "histórico grande: as 10 últimas certas, com acento e emoji");
        confere(ms < 500, "histórico grande: lê só o fim (" + ms + " ms)");
        List<Memoria.Troca> muitas = Memoria.trocas(Historico.LER_MAX);
        confere(muitas.size() == Historico.LER_MAX && muitas.get(Historico.LER_MAX - 1).pergunta.startsWith("pergunta 19999"), "200 trocas do fim, pulando os erros");
        boolean semErro = true;
        for (Memoria.Troca t : muitas) if (t.resposta.startsWith("Erro:")) semErro = false;
        confere(semErro, "trocas com erro continuam de fora");
        List<Memoria.Troca> todasG = Memoria.trocas(100000);
        confere(todasG.size() == 20000 - 400 && todasG.get(0).pergunta.startsWith("pergunta 1 "), "pedindo mais que tem: lê o arquivo inteiro (" + todasG.size() + ")");
        Memoria.arquivoTeste = new File(pasta, "historico_vazio.jsonl");
        confere(Memoria.trocas(10).isEmpty(), "sem arquivo: nenhuma troca");

        System.out.println(falhas == 0 ? "TUDO CERTO" : falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }

    static String juntar(List<JSONObject> m) {
        StringBuilder sb = new StringBuilder();
        for (JSONObject o : m) sb.append(o.optString("content")).append('\n');
        return sb.toString();
    }
}
