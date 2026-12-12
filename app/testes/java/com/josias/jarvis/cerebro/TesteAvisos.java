package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Teste fora do celular dos avisos sozinhos: o filtro local, o que espera (bloqueado, chamada, silêncio, limite),
 *  a decisão pela API num lote só, a frase falada e os comandos de voz. Rodar: app/testes/teste_caixa.sh. */
public class TesteAvisos {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static JSONObject zap(String conversa, boolean grupo, String remetente, String texto, long quando) throws Exception {
        return new JSONObject().put("fonte", "whatsapp").put("app", "com.whatsapp").put("app_nome", "WhatsApp").put("key", "k|" + conversa)
                .put("conversa", conversa).put("grupo", grupo).put("remetente", remetente).put("texto", texto).put("quando", quando);
    }

    static JSONObject email(String de, String assunto, long quando) throws Exception {
        return new JSONObject().put("fonte", "email").put("app", "com.google.android.gm").put("app_nome", "Gmail").put("key", "g")
                .put("conversa", "caixa de entrada").put("grupo", false).put("remetente", de).put("texto", assunto + " corpo").put("assunto", assunto)
                .put("quando", quando);
    }

    static JSONObject outro(String app, String titulo, String texto, long quando) throws Exception {
        return new JSONObject().put("fonte", "outros").put("app", "x." + app).put("app_nome", app).put("key", "o")
                .put("conversa", titulo).put("grupo", false).put("remetente", "").put("texto", texto).put("quando", quando);
    }

    static final class SaidaFalsa implements Avisos.Saida {
        Boolean bloqueado = false; boolean chamada = false, ocupado = false; String frente = "";
        List<String> falas = new ArrayList<>();
        public Boolean bloqueado() { return bloqueado; }
        public boolean emChamada() { return chamada; }
        public String appEmFrente() { return frente; }
        public boolean ocupado() { return ocupado; }
        public void avisar(String frase) { falas.add(frase); }
    }

    static Avisos.Nivel nivel(JSONObject i, long agora) { return Avisos.classificar(i, agora).nivel; }

    static void por(JSONObject i, long agora) { Avisos.enfileirar(Avisos.classificar(i, agora)); }

    /** Meio-dia de hoje (fora do silêncio padrão). */
    static long meioDia() { return LocalDateTime.now().withHour(12).withMinute(0).withSecond(0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(); }

    public static void main(String[] a) throws Exception {
        File dir = java.nio.file.Files.createTempDirectory("avisos").toFile();
        Field d = Caixa.class.getDeclaredField("dirTeste"); d.setAccessible(true); d.set(null, new File(dir, "coletas"));
        Avisos.arquivoTeste = new File(dir, "avisos.json");
        long agora = meioDia();

        // histórico: Maria fala sempre (contato frequente); o Banco manda e-mail sempre (remetente conhecido)
        for (int k = 0; k < 6; k++) Caixa.registrar(zap("Maria", false, "Maria", "oi " + k, agora - (k + 1) * 3600_000L));
        Caixa.registrar(zap("Pedro", false, Caixa.VOCE, "fala Pedro", agora - 7200_000L));  // você já falou com o Pedro
        for (int k = 0; k < 3; k++) Caixa.registrar(email("Contabilidade Silva", "Guia " + k, agora - (k + 1) * 86400_000L));
        Avisos.zerar();

        // ---- filtro local
        confere(nivel(zap("Maria", false, "Maria", "chego às 18h", agora), agora) == Avisos.Nivel.MEDIA, "contato frequente = média");
        confere(nivel(zap("Pedro", false, "Pedro", "beleza", agora), agora) == Avisos.Nivel.MEDIA, "conversa que você já respondeu = frequente");
        confere(nivel(zap("Desconhecido", false, "Desconhecido", "oi tudo bem", agora), agora) == Avisos.Nivel.BAIXA, "particular de pouco contato = baixa (API decide)");
        confere(nivel(zap("Desconhecido", false, "Desconhecido", "URGENTE me liga", agora), agora) == Avisos.Nivel.ALTA, "urgência = alta");
        confere(nivel(zap("Família", true, "Ana", "bom dia grupo", agora), agora) == Avisos.Nivel.NADA, "grupo sem menção = nada");
        confere(nivel(zap("Família", true, "Ana", "@Josias você vem no domingo?", agora), agora) == Avisos.Nivel.ALTA, "menção no grupo = alta");
        confere(nivel(zap("Trabalho", true, "Rui", "Jorge, manda o orçamento", agora), agora) == Avisos.Nivel.ALTA, "nome no grupo = alta");
        confere(nivel(zap("Maria", false, Caixa.VOCE, "ok", agora), agora) == Avisos.Nivel.NADA, "mensagem sua = nada");
        confere(nivel(zap("Banco", false, "Banco", "Seu código de verificação é 482913", agora), agora) == Avisos.Nivel.NADA, "código nunca vira aviso");
        confere(nivel(email("Contabilidade Silva", "Guia do DAS", agora), agora) == Avisos.Nivel.MEDIA, "e-mail de remetente conhecido = média");
        confere(nivel(email("Loja X", "Ofertas da semana", agora), agora) == Avisos.Nivel.NADA, "e-mail desconhecido = nada");
        confere(nivel(email("no-reply@loja.com", "Seu pedido urgente", agora), agora) == Avisos.Nivel.BAIXA
                || nivel(email("no-reply@loja.com", "Seu pedido urgente", agora), agora) == Avisos.Nivel.NADA, "e-mail automático não sobe para alta");
        confere(nivel(outro("Telefone", "Chamada perdida", "Maria", agora), agora) == Avisos.Nivel.MEDIA, "chamada perdida = média");
        confere(nivel(outro("Shopee", "Promoção", "50% off hoje", agora), agora) == Avisos.Nivel.NADA, "propaganda de app = nada");

        // ---- sem API: média e alta avisam, baixa não; frase por regras
        Conversa.apiTeste = m -> null;
        SaidaFalsa s = new SaidaFalsa();
        Avisos.saida = s;
        por(zap("Maria", false, "Maria", "chego às 18h", agora), agora);
        por(zap("Maria", false, "Maria", "leva o pão", agora), agora);
        por(zap("Desconhecido", false, "Desconhecido", "oi", agora), agora);
        String f = Avisos.despachar(agora);
        confere(f != null && f.startsWith("Mensagem de Maria (2 mensagens): leva o pão"), "frase junta a rajada da Maria: " + f);
        confere(f != null && !f.contains("Desconhecido"), "baixa sem API fica de fora");

        // a mesma conversa não repete em 10 min
        por(zap("Maria", false, "Maria", "e o leite", agora + 60_000), agora + 60_000);
        confere(Avisos.despachar(agora + 70_000) == null, "Maria de novo em 1 min: não avisa");

        // ---- espera: bloqueado, chamada, silêncio, ocupado
        Avisos.zerar();
        s.bloqueado = true;
        por(zap("Desconhecido", false, "Desconhecido", "socorro, me liga", agora), agora);
        confere(Avisos.despachar(agora + 1000) == null && Avisos.esperando() == 1, "bloqueado: guarda");
        s.bloqueado = false; s.chamada = true;
        confere(Avisos.despachar(agora + 2000) == null && Avisos.esperando() == 1, "em chamada: guarda");
        s.chamada = false; s.ocupado = true;
        confere(Avisos.despachar(agora + 3000) == null && Avisos.esperando() == 1, "Jarvis ocupado: guarda");
        s.ocupado = false;
        f = Avisos.despachar(agora + 5 * 60_000);
        confere(f != null && f.startsWith("Enquanto você estava fora:"), "desbloqueou: conta o que esperou: " + f);

        Avisos.zerar();
        long noite = LocalDateTime.now().withHour(23).withMinute(30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        por(zap("Desconhecido", false, "Desconhecido", "urgente", noite), noite);
        confere(Avisos.despachar(noite) == null && Avisos.esperando() == 1, "23:30 (silêncio 22h às 7h): guarda");

        // ---- limite por hora (urgência passa)
        Avisos.zerar();
        JSONObject c = Avisos.config(); c.put("max_por_hora", 2); Avisos.salvarConfig(c);
        int avisou = 0;
        for (int k = 0; k < 4; k++) {
            por(outro("Telefone", "Chamada perdida de Contato " + k, "toque para ligar", agora + k), agora + k);
            if (Avisos.despachar(agora + k * 1000) != null) avisou++;
        }
        confere(avisou == 2, "máximo 2 por hora: avisou " + avisou);
        por(zap("Mãe", false, "Mãe", "estou no hospital", agora + 9000), agora + 9000);
        confere(Avisos.despachar(agora + 9000) != null, "urgência passa do limite");
        c = Avisos.config(); c.put("max_por_hora", 6); Avisos.salvarConfig(c);

        // ---- com API: um lote só, ela escolhe e escreve a frase; [obrigatório] entra sempre
        Avisos.zerar();
        List<String> pedidos = new ArrayList<>();
        Conversa.apiTeste = m -> { pedidos.add(m.get(1).optString("content")); return "{\"avisar\":[2],\"frase\":\"O cliente Rui pergunta se o orçamento sai hoje.\"}"; };
        por(zap("Desconhecido", false, "Desconhecido", "bom dia!", agora), agora);
        por(zap("Rui", false, "Rui", "o orçamento sai hoje?", agora), agora);
        f = Avisos.despachar(agora);
        confere(pedidos.size() == 1, "uma chamada de API para o lote");
        confere("O cliente Rui pergunta se o orçamento sai hoje.".equals(f), "frase da API: " + f);
        Avisos.zerar();
        Conversa.apiTeste = m -> "{\"avisar\":[],\"frase\":\"\"}";
        por(zap("Desconhecido", false, "Desconhecido", "bom dia!", agora), agora);
        confere(Avisos.despachar(agora) == null, "API disse que nada importa: silêncio");
        Avisos.zerar();
        por(zap("Desconhecido", false, "Desconhecido", "bom dia!", agora), agora);
        por(zap("Família", true, "Ana", "Josias, a mãe caiu", agora), agora);
        f = Avisos.despachar(agora);
        confere(f != null && f.contains("Ana no grupo Família"), "menção entra mesmo se a API não escolher: " + f);
        Avisos.zerar();
        Conversa.apiTeste = m -> "não sei";
        por(zap("Maria", false, "Maria", "comprei", agora), agora);
        confere(Avisos.despachar(agora) != null, "resposta quebrada da API: vale a regra local");
        Avisos.zerar();
        Conversa.apiTeste = m -> null;

        // ---- app na frente: ele já está vendo
        s.frente = "com.whatsapp";
        por(zap("Maria", false, "Maria", "oi", agora), agora);
        confere(Avisos.despachar(agora) == null, "WhatsApp aberto: não avisa do WhatsApp");
        s.frente = "";

        // ---- comandos de voz
        confere(rota("silencia os avisos por 2 horas").equals("acao:avisos {minutos=120, op=pausar}"), "silencia por 2 horas");
        confere(rota("Jarvis, não me avisa por meia hora").equals("acao:avisos {minutos=30, op=pausar}"), "não me avisa por meia hora");
        confere(rota("para de me avisar até amanhã").equals("acao:avisos {ate=amanha, op=pausar}"), "até amanhã");
        confere(rota("volta a me avisar").equals("acao:avisos {op=retomar}"), "volta a me avisar");
        confere(rota("liga os avisos").equals("acao:avisos {op=retomar}"), "liga os avisos");
        confere(rota("desliga os avisos").equals("acao:avisos {op=desligar}"), "desliga os avisos");
        confere(rota("sempre me avisa da Maria").equals("acao:avisos {nome=maria, op=vip}"), "sempre me avisa da Maria");
        confere(!rota("me avisa quando chover").startsWith("acao:avisos"), "\"me avisa quando chover\" não é disso");
        confere(!rota("abre o WhatsApp").startsWith("acao:avisos"), "abre o WhatsApp continua abrir app");

        java.util.Map<String, String> p = new java.util.HashMap<>();
        p.put("op", "pausar"); p.put("minutos", "60");
        String r = Avisos.responder(p, agora);
        confere(r.startsWith("Tá, sem avisos até 13:00"), r);
        por(zap("Desconhecido", false, "Desconhecido", "socorro", agora + 1000), agora + 1000);
        confere(Avisos.despachar(agora + 2000) == null, "pausado: não avisa nem urgência");
        p.clear(); p.put("op", "retomar");
        Avisos.responder(p, agora);
        p.clear(); p.put("op", "vip"); p.put("nome", "maria");
        Avisos.responder(p, agora);
        confere(nivel(zap("Família", true, "Maria", "kkk", agora), agora) == Avisos.Nivel.ALTA, "contato da lista avisa até no grupo");

        System.out.println(falhas == 0 ? "\nTODOS OS TESTES DE AVISOS PASSARAM" : "\n" + falhas + " FALHA(S) NOS AVISOS");
        System.exit(falhas == 0 ? 0 : 1);
    }

    static String rota(String frase) {
        Router.Rota r = Router.classificar(frase);
        return r.nome + (r.parametros.isEmpty() ? "" : " " + new java.util.TreeMap<>(r.parametros));
    }
}
