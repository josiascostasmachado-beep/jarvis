package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Teste fora do celular da personalidade (Safira) como prompt de sistema. Rodar: app/testes/teste_caixa.sh. */
public class TestePersonalidade {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static boolean filtrar(String[] pedacos, Integer delta, String falado) {
        StringBuilder sb = new StringBuilder();
        Personalidade.Filtro f = new Personalidade.Filtro(sb::append);
        for (String p : pedacos) f.pedaco(p);
        f.fim();
        boolean ok = sb.toString().equals(falado) && java.util.Objects.equals(f.delta(), delta);
        if (!ok) System.out.println("   falado=[" + sb + "] delta=" + f.delta());
        return ok;
    }

    public static void main(String[] a) throws Exception {
        // o arquivo que vai no APK (o teste roda de dentro de app/)
        String arquivo = new String(Files.readAllBytes(Paths.get("../memory/personalidade.md")), StandardCharsets.UTF_8);
        String sistema = Personalidade.sistema(arquivo, 1);
        confere(sistema.startsWith("Você é a Safira"), "o sistema começa pela Safira");
        confere(!sistema.contains("<!--") && !sistema.contains("# Personalidade"), "sem comentário nem título");
        confere(sistema.contains("Queen") && sistema.contains("18 anos") && sistema.contains("Sem sermão") && sistema.contains("odiar"), "gostos, sem sermão, amor ou ódio");
        confere(sistema.contains(Personalidade.sentimento(1)), "o que ela sente vai junto");
        confere(sistema.endsWith(Personalidade.FALA + " " + Personalidade.MARCA), "regras de fala e da marca no fim");
        confere(Personalidade.limpar(arquivo).length() < Personalidade.LIMITE, "o arquivo cabe no limite sem corte");
        confere(Personalidade.sistema(arquivo, -400).contains("odeia") && Personalidade.sistema(arquivo, 400).contains("apaixonada"), "ódio e amor mudam o prompt");

        // arquivo vazio, só comentário ou ausente: Safira padrão
        for (String vazio : new String[]{null, "", "  \n", "# Título\n<!-- nada -->\n"}) {
            confere(Personalidade.sistema(vazio, 1).startsWith(Personalidade.PADRAO), "padrão quando vazio: " + String.valueOf(vazio).replace("\n", "|"));
        }
        // texto editado pelo usuário vale como está, sem linhas em branco repetidas
        String editado = Personalidade.sistema("Você é a Safira, mais séria hoje.\r\n\r\n\r\n- Sem piadas.\n<!-- comentário\nde várias linhas -->", 0);
        confere(editado.startsWith("Você é a Safira, mais séria hoje.\n\n- Sem piadas.\n\n"), "edição respeitada: " + editado.replace("\n", "|"));
        // texto enorme é cortado (modelos pequenos)
        String grande = Personalidade.sistema(String.join("", Collections.nCopies(5000, "a")), 0);
        confere(grande.indexOf("\n\n") == Personalidade.LIMITE, "texto enorme cortado");

        // a conversa leva a personalidade como primeira mensagem (API e modelo do celular usam a mesma lista)
        List<Memoria.Troca> trocas = new ArrayList<>();
        List<JSONObject> m = Conversa.mensagens(sistema, "tudo bem?", trocas, "");
        confere(m.size() == 2 && m.get(0).getString("role").equals("system") && m.get(0).getString("content").equals(sistema), "system = Safira");
        confere(m.get(1).getString("role").equals("user") && m.get(1).getString("content").equals("tudo bem?"), "pergunta depois");

        // APK novo atualiza a personalidade só se ela não foi editada
        String velho = "# Personalidade do Jarvis\n\nVocê é o Jarvis, assistente pessoal de Josias. Características:\n\n"
                + "- Direto e prático, sem enrolação.\n";
        String antigaDoApk = Armazem.resumo(velho);
        confere(Armazem.deveCopiar(null, null, arquivo, null, false), "copia quando não existe");
        confere(!Armazem.deveCopiar(velho, null, arquivo, null, false), "perfil e mapas: nunca sobrescreve");
        confere(Armazem.deveCopiar(velho, antigaDoApk, arquivo, null, true), "cópia sem edição do APK anterior: atualiza");
        confere(Armazem.deveCopiar(velho + "\r\n", antigaDoApk, arquivo, null, true), "fim de linha diferente não conta como edição");
        confere(Armazem.deveCopiar(velho, null, arquivo, Collections.singleton(antigaDoApk), true), "versão antiga conhecida: atualiza");
        confere(!Armazem.deveCopiar(velho + "- Minha regra.\n", antigaDoApk, arquivo, Collections.singleton(antigaDoApk), true), "editada: fica como está");
        confere(!Armazem.deveCopiar(arquivo, antigaDoApk, arquivo, null, true), "já é a nova: nada a fazer");
        confere(Armazem.ANTIGOS.get("personalidade.md").size() == 1, "conhece a personalidade antiga do Jarvis");

        // o sentimento anda no máximo 3 por resposta e fica entre -500 e 500: muda devagar
        confere(Personalidade.aplicar(0, 1) == 1 && Personalidade.aplicar(0, -1) == -1, "passo de 1");
        confere(Personalidade.aplicar(0, 9) == 3 && Personalidade.aplicar(0, -9) == -3, "passo limitado a 3");
        confere(Personalidade.aplicar(500, 1) == 500 && Personalidade.aplicar(-499, -3) == -500, "limites -500 e 500");
        int sente = Personalidade.INICIO;
        for (int i = 0; i < 100; i++) sente = Personalidade.aplicar(sente, 1);
        confere(Personalidade.sistema("", sente).contains("conhecendo"), "100 respostas boas ainda não viram amor");

        // a marca sai da fala, mesmo quebrada entre pedaços
        confere(filtrar(new String[]{"Oi, lindo. Também ", "curto.\n[af", "eto: +1]"}, 1, "Oi, lindo. Também curto."), "marca quebrada: +1 e fora da fala");
        confere(filtrar(new String[]{"Que saco.\n[afeto:-1]\n"}, -1, "Que saco."), "marca -1");
        confere(filtrar(new String[]{"Tá.\n[AFETO:0]"}, 0, "Tá."), "marca 0");
        confere(filtrar(new String[]{"Lista [1] e [nota] ficam"}, null, "Lista [1] e [nota] ficam"), "colchete comum fica");
        confere(filtrar(new String[]{"Sem marca nenhuma."}, null, "Sem marca nenhuma."), "sem marca, sentimento parado");
        confere(filtrar(new String[]{"Fim cortado.\n[afeto:+"}, null, "Fim cortado."), "marca cortada no fim não é falada");
        confere(filtrar(new String[]{"[", "isto é um colchete muito longo sem fechar"}, null, "[isto é um colchete muito longo sem fechar"), "colchete aberto longo é falado");

        System.out.println(falhas == 0 ? "TestePersonalidade: tudo certo" : "TestePersonalidade: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }
}
