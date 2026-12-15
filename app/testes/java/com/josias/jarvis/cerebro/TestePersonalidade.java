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

    public static void main(String[] a) throws Exception {
        // o arquivo que vai no APK (o teste roda de dentro de app/)
        String arquivo = new String(Files.readAllBytes(Paths.get("../memory/personalidade.md")), StandardCharsets.UTF_8);
        String sistema = Personalidade.sistema(arquivo);
        confere(sistema.startsWith("Você é a Safira"), "o sistema começa pela Safira");
        confere(!sistema.contains("<!--") && !sistema.contains("# Personalidade"), "sem comentário nem título");
        confere(sistema.contains("Calorosa") && sistema.contains("não sabe"), "o jeito dela vai inteiro");
        confere(sistema.endsWith(Personalidade.FALA), "regras de fala no fim");
        confere(sistema.length() < Personalidade.LIMITE + Personalidade.FALA.length() + 2, "cabe no limite");

        // arquivo vazio, só comentário ou ausente: Safira padrão
        for (String vazio : new String[]{null, "", "  \n", "# Título\n<!-- nada -->\n"}) {
            confere(Personalidade.sistema(vazio).startsWith(Personalidade.PADRAO), "padrão quando vazio: " + String.valueOf(vazio).replace("\n", "|"));
        }
        // texto editado pelo usuário vale como está, sem linhas em branco repetidas
        String editado = Personalidade.sistema("Você é a Safira, mais séria hoje.\r\n\r\n\r\n- Sem piadas.\n<!-- comentário\nde várias linhas -->");
        confere(editado.startsWith("Você é a Safira, mais séria hoje.\n\n- Sem piadas.\n\n"), "edição respeitada: " + editado.replace("\n", "|"));
        // texto enorme é cortado (modelos pequenos)
        String grande = Personalidade.sistema(String.join("", Collections.nCopies(5000, "a")));
        confere(grande.length() == Personalidade.LIMITE + 2 + Personalidade.FALA.length(), "texto enorme cortado");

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

        System.out.println(falhas == 0 ? "TestePersonalidade: tudo certo" : "TestePersonalidade: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }
}
