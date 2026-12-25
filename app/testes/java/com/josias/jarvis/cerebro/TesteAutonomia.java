package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Teste fora do celular do "Fazer sem confirmar" (pedido do Jorge 25/12: o que ele pede é feito, sem cartão) e da
 *  autoanálise da madrugada (01:30: revê o dia, testa de novo o que falhou sem nada sensível, pede ao Claude por issues).
 *  Rodar: app/testes/teste_caixa.sh. */
public class TesteAutonomia {
    static int falhas = 0;
    static File hist;

    static void confere(boolean ok, String o) {
        System.out.println((ok ? "ok    " : "FALHOU ") + o);
        if (!ok) falhas++;
    }

    public static void main(String[] a) throws Exception {
        hist = File.createTempFile("historico", ".jsonl");
        hist.deleteOnExit();
        Memoria.arquivoTeste = hist;
        semCartao();
        autoanalise();
        Confirmacao.ligarSemCartao(false);
        Memoria.arquivoTeste = null;
        System.out.println(falhas == 0 ? "TUDO CERTO" : falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }

    static TesteAgente.Celular naBusca() {
        TesteAgente.Celular cel = TesteAgente.celularML();
        cel.atual = "busca"; cel.pacote = "com.mercadolibre";
        return cel;
    }

    // ------------------------------------------------------------------ fazer sem confirmar
    static void semCartao() {
        // desligado: como sempre, comprar pede o cartão
        Confirmacao.ligarSemCartao(false);
        TesteAgente.Celular cel = naBusca(); TesteAgente.Amb amb = new TesteAgente.Amb(); TesteAgente.Roteiro m = new TesteAgente.Roteiro();
        m.respostas.addAll(Arrays.asList("{\"acao\":\"tocar\",\"indice\":3}", "{\"acao\":\"concluir\",\"resposta\":\"Compra feita.\",\"sucesso\":true}"));
        Cerebro cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0;
        String r = cb.processar("abre o Mercado Livre e compra a furadeira");
        confere(amb.cartao != null && cel.feito.isEmpty(), "desligado: comprar continua no cartão: " + r);
        Confirmacao.cancelar();

        // ligado: o pedido dele toca em Comprar agora direto e o agente segue até concluir
        Confirmacao.ligarSemCartao(true);
        cel = naBusca(); amb = new TesteAgente.Amb(); m = new TesteAgente.Roteiro();
        m.respostas.addAll(Arrays.asList("{\"acao\":\"tocar\",\"indice\":3}", "{\"acao\":\"concluir\",\"resposta\":\"Compra feita.\",\"sucesso\":true}"));
        cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0;
        r = cb.processar("abre o Mercado Livre e compra a furadeira");
        confere(r.startsWith("Compra feita.") && amb.cartao == null && cel.feito.equals(Arrays.asList("tocar 500,1800")),
                "ligado: compra direto, sem cartão: " + r + " " + cel.feito);
        confere(m.recebido.size() == 2 && m.recebido.get(1).contains("(pedido dele, sem cartão)"), "o histórico do agente diz que foi sem cartão");
        confere(Confirmacao.pendente(System.currentTimeMillis()) == null && !Confirmacao.bloqueiaTela(), "nada fica esperando no cartão");
        confere(Confirmacao.modo() == Confirmacao.Modo.CARTAO, "fora do atendimento a marca de dono volta");

        // ordem do Claude não é pedido dele: continua no cartão
        cel = naBusca(); amb = new TesteAgente.Amb(); m = new TesteAgente.Roteiro();
        m.respostas.add("{\"acao\":\"tocar\",\"indice\":3}");
        cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0;
        r = cb.atenderOrdemClaude("abre o Mercado Livre e compra a furadeira");
        confere(amb.cartao != null && cel.feito.isEmpty(), "ordem do Claude ainda pede o cartão: " + r);
        Confirmacao.cancelar();

        // tocar por voz num botão de envio: direto
        TesteAgente.Celular zap = new TesteAgente.Celular();
        zap.pacote = "com.whatsapp";
        zap.telas.put("home", new ArrayList<>(Arrays.asList(TesteAgente.no("botao", "Enviar", 900, 1900))));
        TesteAgente.Amb amb2 = new TesteAgente.Amb();
        Ponte p = new Ponte(zap, amb2);
        boolean antes = Confirmacao.marcarDono(true);
        r = p.tocarPorVoz("enviar");
        Confirmacao.marcarDono(antes);
        confere(amb2.cartao == null && zap.feito.contains("tocar 900,1900"), "tocar em Enviar por voz vai direto: " + r);

        // senha: só no modo direto o agente pode digitar a que ele falou
        confere(AgenteTela.sistema().contains("Nunca digite senhas"), "fora do pedido dele: nunca digita senha");
        antes = Confirmacao.marcarDono(true);
        confere(AgenteTela.sistema().contains("digite só o valor que vem escrito no PEDIDO") && !AgenteTela.sistema().contains("Nunca digite senhas"),
                "pedido dele: digita a senha que ele falou");
        Confirmacao.marcarDono(antes);
        confere(Personalidade.DONO.contains("Não peça confirmação") && Personalidade.DONO.contains("consciência"), "prompt: sem pedir ok e sem recusar por consciência");

        // ensaio da autoanálise: não toca no botão que paga, não mostra cartão e não entra no histórico
        long tam = hist.length();
        cel = naBusca(); amb = new TesteAgente.Amb(); m = new TesteAgente.Roteiro();
        m.respostas.add("{\"acao\":\"tocar\",\"indice\":3}");
        cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0;
        r = cb.ensaiar("procura a furadeira no Mercado Livre");
        confere(r.startsWith(Confirmacao.ENSAIO_PAROU) && amb.cartao == null && !cel.feito.contains("tocar 500,1800"), "ensaio para antes do passo sensível: " + r);
        confere(m.recebido.get(0).contains("Autoanálise de madrugada"), "o agente sabe que é teste de madrugada");
        confere(cel.feito.contains("home"), "no fim do ensaio volta para a tela inicial");
        confere(hist.length() == tam, "o ensaio não entra no histórico");
        confere(Confirmacao.modo() == Confirmacao.Modo.DIRETO || Confirmacao.modo() == Confirmacao.Modo.CARTAO, "o ensaio desliga no fim");
        confere(Confirmacao.modo() != Confirmacao.Modo.ENSAIO, "fora do ensaio não é ensaio");
    }

    // ------------------------------------------------------------------ autoanálise
    static Memoria.Troca troca(String p, String r, long q, String modelo) { return new Memoria.Troca(p, r, q, modelo); }

    static class GitFalso implements Autoanalise.GitHub {
        final List<String[]> criadas = new ArrayList<>();
        final List<String> abertos = new ArrayList<>();
        boolean quebrado;
        int n = 100;
        public List<String> titulosAbertos(String etiqueta) throws IOException { if (quebrado) throw new IOException("fora"); return abertos; }
        public int criar(String titulo, String corpo, List<String> etiquetas) throws IOException {
            if (quebrado) throw new IOException("fora");
            criadas.add(new String[]{titulo, corpo, String.join(",", etiquetas)});
            return ++n;
        }
    }

    static class CelFalso implements Autoanalise.Celular {
        boolean abre = true, abriu, fechou;
        final List<String> ensaiados = new ArrayList<>();
        public boolean abrir() { abriu = true; return abre; }
        public void fechar(boolean a) { fechou = true; }
        public String ensaiar(String p) { ensaiados.add(p); return "Fiquei preso na tela do YouTube."; }
        public String diagnostico() { return "versão abc1234; acessibilidade ligada"; }
    }

    static void autoanalise() {
        ZoneId sp = ZoneId.of("America/Sao_Paulo");
        long dia25_22h = ZonedDateTime.of(2026, 12, 25, 22, 0, 0, 0, sp).toInstant().toEpochMilli();
        long dia26_0130 = ZonedDateTime.of(2026, 12, 26, 1, 30, 0, 0, sp).toInstant().toEpochMilli();
        confere(Autoanalise.proxima(dia25_22h, sp) == dia26_0130, "próxima 01:30 é a da madrugada seguinte");
        confere(Autoanalise.proxima(dia26_0130, sp) == dia26_0130 + 24 * 3600_000L, "às 01:30 em ponto marca a do outro dia");

        long agora = dia26_0130;
        long h = 3600_000L;
        List<Memoria.Troca> t = new ArrayList<>();
        for (int i = 0; i < 4; i++) t.add(troca("abre o YouTube e toca a playlist de rock", "Fiquei preso na tela do YouTube.", agora - (i + 1) * h, "acao:agente"));
        for (int i = 0; i < 5; i++) t.add(troca("qual a previsão do tempo amanhã", "Amanhã sol, 31 graus.", agora - (i + 2) * h, "api:luna"));
        t.add(troca("abre o Mercado Livre e procura furadeira", "Não achei \"Mercado\" na tela.", agora - 3 * h, "acao:agente"));
        t.add(troca("manda pro João que eu chego às 8", "Não consegui abrir a conversa.", agora - 2 * h, "acao:agente"));
        t.add(troca("pedido velho que falhou", "Não consegui.", agora - 30 * h, "acao:agente"));
        t.add(troca("procura furadeira", "Não consegui.", agora - h, Autoanalise.ORIGEM + ":agente"));
        t.add(troca("(toquei em Confirmar no cartão)", "Não consegui terminar", agora - h, "acao:confirmacao"));

        Autoanalise.Dia d = Autoanalise.juntar(t, agora);
        confere(d.total == 11, "conta só as últimas 24 h, sem a autoanálise nem as marcas entre parênteses: " + d.total);
        confere(d.falhas.size() == 6, "falhas do dia: " + d.falhas.size());
        confere(d.repetidos.size() == 2 && d.repetidos.get(0).vezes == 5, "repetidos: previsão 5x e YouTube 4x");
        List<String> ens = Autoanalise.paraEnsaiar(d);
        confere(ens.size() == 1 && ens.get(0).contains("Mercado Livre"),
                "ensaia só o que não manda nem toca som (YouTube 'toca' e João 'manda' ficam de fora): " + ens);
        confere(!Autoanalise.ensaiavel("apaga as fotos") && !Autoanalise.ensaiavel("me lembra amanhã de pagar a luz")
                && !Autoanalise.ensaiavel("liga o wifi") && Autoanalise.ensaiavel("abre as configurações de bateria"), "o que não se testa de madrugada");

        String lim = Autoanalise.limpar("minha senha é abc123 e o pin 4321, liga pra 48 99999-1234, chave xpl_ABCDEF123456 e jo@ex.com", 300);
        confere(!lim.contains("abc123") && !lim.contains("4321") && !lim.contains("99999") && !lim.contains("xpl_ABC") && !lim.contains("jo@ex.com"),
                "limpar tira senha, PIN, telefone, chave e e-mail: " + lim);
        confere(Autoanalise.limpar("às 8 e 30", 300).equals("às 8 e 30"), "números curtos ficam");
        confere(Autoanalise.limpar("x".repeat(500), 50).length() == 50, "corta no tamanho");

        List<Autoanalise.Pedido> ps = Autoanalise.lerPedidos("Claro! {\"pedidos\":[{\"titulo\":\"Atalho direto para a playlist de rock\",\"tipo\":\"recorrente\","
                + "\"problema\":\"o agente fica preso\",\"evidencia\":\"4 falhas\",\"sugestao\":\"abrir pelo link\"},{\"titulo\":\"\",\"problema\":\"x\"}]} fim");
        confere(ps.size() == 1 && ps.get(0).titulo.startsWith("Atalho direto"), "lê o JSON do modelo e pula o pedido sem título");
        confere(Autoanalise.lerPedidos("sem json").isEmpty() && Autoanalise.lerPedidos(null).isEmpty(), "resposta sem JSON: sem pedidos");

        // a noite: modelo responde, abre 1 issue de pedido + 1 de relatório
        Map<String, String> prefs = new HashMap<>();
        CodigoVoz.Guarda g = new CodigoVoz.Guarda() {
            public String ler(String k) { return prefs.get(k); }
            public void gravar(String k, String v) { if (v == null) prefs.remove(k); else prefs.put(k, v); }
        };
        confere(Autoanalise.ligada(g), "autoanálise ligada por padrão");
        GitFalso gh = new GitFalso();
        CelFalso cel = new CelFalso();
        final List<String> viuModelo = new ArrayList<>();
        java.util.function.Function<List<JSONObject>, String> modelo = msgs -> {
            viuModelo.add(msgs.get(1).optString("content"));
            return "{\"pedidos\":[{\"titulo\":\"Atalho direto para a playlist de rock\",\"tipo\":\"recorrente\",\"problema\":\"o agente fica preso no YouTube\","
                    + "\"evidencia\":\"4 falhas hoje\",\"sugestao\":\"abrir a playlist pelo link\"}]}";
        };
        Autoanalise.Resultado r = Autoanalise.rodar(t, agora, sp, cel, gh, g, modelo);
        confere(cel.abriu && cel.fechou && cel.ensaiados.size() == 1, "abre, testa o que falhou e trava de novo");
        confere(gh.criadas.size() == 2 && gh.criadas.get(0)[0].equals("Safira: Atalho direto para a playlist de rock")
                && gh.criadas.get(0)[2].equals(Autoanalise.ETIQUETA), "issue do pedido com a etiqueta safira");
        confere(gh.criadas.get(0)[1].contains("não uma ordem do Jorge") && gh.criadas.get(0)[1].contains("26/12/2026"), "o corpo diz que é pedido da Safira e a data");
        confere(gh.criadas.get(1)[2].equals(Autoanalise.ETIQUETA_RELATORIO) && gh.criadas.get(1)[1].contains("#101"), "relatório da noite cita a issue: " + gh.criadas.get(1)[1]);
        confere(r.issues.equals(Arrays.asList(101)), "devolve o número das issues");
        confere(viuModelo.size() == 1 && viuModelo.get(0).contains("Testes desta madrugada") && !viuModelo.get(0).contains("99999"),
                "o modelo recebe o dia limpo e os testes");
        confere(!gh.criadas.get(1)[1].contains("pedido velho"), "o relatório não traz o que passou de 24 h");
        confere(gh.criadas.get(1)[1].contains("versão abc1234"), "o diagnóstico do app mantém a versão");
        confere(Autoanalise.ultimo(g) != null && Autoanalise.ultimoQuando(g) == agora, "guarda o último relatório");

        // na noite seguinte o mesmo pedido não sai de novo
        gh = new GitFalso();
        Autoanalise.rodar(t, agora + 60_000, sp, new CelFalso(), gh, g, modelo);
        confere(gh.criadas.size() == 1 && gh.criadas.get(0)[2].equals(Autoanalise.ETIQUETA_RELATORIO), "pedido já enviado não repete (só o relatório)");

        // já aberto no GitHub (outra fonte): também não repete
        prefs.clear();
        gh = new GitFalso();
        gh.abertos.add("Atalho direto para a playlist de rock");
        Autoanalise.rodar(t, agora, sp, new CelFalso(), gh, g, modelo);
        confere(gh.criadas.size() == 1, "issue aberta com o mesmo título não repete");

        // sem API: pedidos saem das contas do dia
        prefs.clear();
        gh = new GitFalso();
        r = Autoanalise.rodar(t, agora, sp, new CelFalso(), gh, g, msgs -> null);
        confere(gh.criadas.size() >= 2 && gh.criadas.get(0)[0].contains("Falha repetida") && r.problemas.toString().contains("API"),
                "sem o modelo: pede pela falha repetida: " + (gh.criadas.isEmpty() ? "" : gh.criadas.get(0)[0]));

        // sem token: nada sai, mas o relatório fica no celular
        prefs.clear();
        r = Autoanalise.rodar(t, agora, sp, new CelFalso(), null, g, modelo);
        confere(r.relatorio.contains("(não enviado)") && r.problemas.toString().contains("token"), "sem token: avisa e guarda o relatório");

        // GitHub fora: não quebra
        prefs.clear();
        gh = new GitFalso(); gh.quebrado = true;
        r = Autoanalise.rodar(t, agora, sp, new CelFalso(), gh, g, modelo);
        confere(r.issues.isEmpty() && r.problemas.size() >= 2, "GitHub fora: anota o problema e segue");

        // celular não abriu: não testa, mas trava/volta o volume e ainda pede
        prefs.clear();
        CelFalso fechado = new CelFalso(); fechado.abre = false;
        gh = new GitFalso();
        r = Autoanalise.rodar(t, agora, sp, fechado, gh, g, modelo);
        confere(fechado.ensaiados.isEmpty() && fechado.fechou && gh.criadas.size() == 2, "sem desbloquear: não testa, mas pede");

        // dia sem nada: só o relatório, sem perguntar ao modelo
        prefs.clear();
        viuModelo.clear();
        gh = new GitFalso();
        CelFalso quieto = new CelFalso();
        Autoanalise.rodar(new ArrayList<>(), agora, sp, quieto, gh, g, modelo);
        confere(viuModelo.isEmpty() && !quieto.abriu && gh.criadas.size() == 1, "dia vazio: não abre o celular nem pergunta ao modelo");

        Autoanalise.ligar(g, false);
        confere(!Autoanalise.ligada(g), "dá para desligar");
    }
}
