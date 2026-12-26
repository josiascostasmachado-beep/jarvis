package com.josias.jarvis.cerebro;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Teste fora do celular das memórias de execução (pedido do Jorge 26/12): o cartão lista padrões e caminhos aprendidos
 *  juntos, edita, cria e apaga; a voz faz o mesmo ("muda o passo 2 da playlist de rock para..."); o que o Jorge edita vale
 *  por cima e a autoanálise não troca nem recria. Rodar: app/testes/teste_caixa.sh. */
public class TesteMemoriaExecucao {
    static int falhas = 0;

    static void confere(boolean ok, String o) {
        System.out.println((ok ? "ok    " : "FALHOU ") + o);
        if (!ok) falhas++;
    }

    static File pad, cam;

    static void limpar() { pad.delete(); cam.delete(); Caminhos.fechar(); }

    public static void main(String[] a) throws Exception {
        pad = File.createTempFile("padroes", ".json"); pad.delete();
        cam = File.createTempFile("caminhos", ".json"); cam.delete();
        Padroes.arquivoTeste = pad; Caminhos.arquivoTeste = cam;
        try {
            linhas(); limpar();
            cartao(); limpar();
            aprendido(); limpar();
            voz(); limpar();
            autoanalise(); limpar();
        } finally {
            limpar();
            Padroes.arquivoTeste = null; Caminhos.arquivoTeste = null;
        }
        System.out.println(falhas == 0 ? "TUDO CERTO" : falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }

    static MemoriaExecucao.Item achar(String chave) { return MemoriaExecucao.item(chave); }

    /** Cada passo vai para uma linha e volta igual; o jeito falado também vira passo. */
    static void linhas() {
        Padroes.Padrao rock = Padroes.embutido("playlist_rock");
        for (Padroes.Passo p : rock.passos) {
            String l = MemoriaExecucao.linha(p);
            Padroes.Passo v = MemoriaExecucao.passo(l);
            confere(v != null && v.acao.equals(p.acao) && v.alvo.equals(p.alvo) && v.valor.equals(p.valor) && v.opcional == p.opcional
                    && v.se.equals(p.se) && v.ms == p.ms, "ida e volta: " + l);
        }
        String[][] falados = {
                {"abre o app Brave", "app", "Brave", ""},
                {"abre o Nubank", "app", "Nubank", ""},
                {"site music.youtube.com no Brave", "url", "Brave", "https://music.youtube.com"},
                {"entra em music.youtube.com/library", "url", "", "https://music.youtube.com/library"},
                {"abre o YouTube Music no Brave", "url", "Brave", "https://music.youtube.com"},
                {"toca em Biblioteca", "tocar", "Biblioteca", ""},
                {"clica no Reproduzir ou Play", "tocar", "Reproduzir|Play", ""},
                {"espera aparecer rock", "esperar", "rock", ""},
                {"digita furadeira", "digitar", "", "furadeira"},
                {"aperta enter", "enter", "", ""},
                {"rola pra baixo", "rolar", "", "baixo"},
                {"sobe a tela", "rolar", "", "cima"},
                {"volta", "voltar", "", ""},
                {"vai pra tela inicial", "inicio", "", ""},
                {"3. tocar Pix", "tocar", "Pix", ""},
        };
        for (String[] f : falados) {
            Padroes.Passo p = MemoriaExecucao.passo(f[0]);
            confere(p != null && p.acao.equals(f[1]) && p.alvo.equals(f[2]) && p.valor.equals(f[3]), "entende \"" + f[0] + "\" -> "
                    + (p == null ? "nada" : p.acao + " / " + p.alvo + " / " + p.valor));
        }
        Padroes.Passo t = MemoriaExecucao.passo("talvez tocar Pular (espera 4s) (só se eu falar: pula, pular)");
        confere(t != null && t.opcional && t.ms == 4000 && t.se.equals("pula|pular") && t.alvo.equals("Pular"), "talvez, espera e só se");
        for (String nao : new String[]{"(o modelo decide olhando a tela)", "(digitar o que o pedido diz)", "faz alguma coisa", "digitar", ""})
            confere(MemoriaExecucao.passo(nao) == null, "não é passo fixo: \"" + nao + "\"");
        List<String> ls = MemoriaExecucao.passosFalados("abre o app Brave, depois toca em Biblioteca e toca em rock");
        confere(ls != null && ls.size() == 3 && ls.get(2).equals("tocar rock"), "três passos numa frase: " + ls);
    }

    /** O cartão: a lista junta tudo; editar o pronto vale por cima; apagar some e não volta; trazer de volta. */
    static void cartao() {
        List<MemoriaExecucao.Item> l = MemoriaExecucao.todos();
        confere(l.size() == 1 && l.get(0).chave.equals("p:playlist_rock") && l.get(0).origemTexto().equals("veio pronto"), "começa com o pronto");
        MemoriaExecucao.Item rock = l.get(0);
        List<String> ps = new ArrayList<>(rock.passos);
        ps.set(2, "tocar Rock Clássico");
        String e = MemoriaExecucao.salvar(rock.chave, rock.nome, rock.gatilhos, String.join("\n", ps));
        confere(e == null, "salva a edição do pronto: " + e);
        MemoriaExecucao.Item ed = achar("p:playlist_rock");
        confere(ed != null && ed.origem.equals(Padroes.ORIGEM_JORGE) && ed.temOriginal && ed.passos.get(2).equals("tocar Rock Clássico"), "editado vale por cima");
        Padroes.Padrao run = Padroes.achar("abre minha playlist de rock");
        confere(run != null && run.passos.get(2).alvo.equals("Rock Clássico"), "o pedido roda o editado");
        confere(MemoriaExecucao.todos().size() == 1, "não fica duplicado");
        confere(MemoriaExecucao.restaurar("p:playlist_rock") && achar("p:playlist_rock").origem.equals(Padroes.ORIGEM_FIXO), "volta ao original");

        e = MemoriaExecucao.salvar(null, "Abrir o banco", "banco, nubank", "abre o app Nubank\ntocar Pix");
        confere(e == null, "cria um novo: " + e);
        Padroes.Padrao banco = Padroes.achar("Safira, abre o nubank");
        confere(banco != null && banco.doJorge() && banco.passos.size() == 2, "o novo roda pelo gatilho de uma palavra");
        confere(Padroes.achar("abre o nubank e me mostra o extrato de ontem") == null, "gatilho de uma palavra não pega pedido maior");
        confere(MemoriaExecucao.salvar(null, "Outro", "nubank", "abre o app Nubank") != null, "gatilho repetido é recusado");
        confere(MemoriaExecucao.salvar(null, "Errado", "teste errado", "abre o app X\nfaz mágica") != null, "passo sem sentido é recusado");

        confere(MemoriaExecucao.apagar("p:playlist_rock") && achar("p:playlist_rock") == null && Padroes.achar("abre minha playlist de rock") == null,
                "apagar o pronto: some e não roda");
        confere(MemoriaExecucao.restaurarProntos() == 1 && achar("p:playlist_rock") != null, "trazer os prontos");
    }

    /** Caminho aprendido pelo agente: aparece no cartão; editar vira padrão do Jorge e o aprendido sai. */
    static void aprendido() {
        Caminhos.Lista l = new Caminhos.Lista();
        List<Caminhos.Passo> ps = new ArrayList<>(Arrays.asList(Caminhos.abrirApp("Mercado Livre"), Caminhos.simples(Acao.VOLTAR, null)));
        Caminhos.Passo t = new Caminhos.Passo(); t.acao = Acao.TOCAR; t.texto = "Minhas compras"; t.tipo = "botao"; ps.add(1, t);
        l.por(Caminhos.novo("abre minhas compras no mercado livre", "", ps, "", 1000));
        Caminhos.Passo livre = new Caminhos.Passo(); livre.acao = "livre";
        l.por(Caminhos.novo("manda oi pro joao no whatsapp", "", new ArrayList<>(Arrays.asList(Caminhos.abrirApp("WhatsApp"), livre)), "", 2000));
        Caminhos.guardar(l);
        MemoriaExecucao.Item comp = achar("c:abre minhas compras no mercado livre");
        confere(comp != null && comp.origemTexto().equals("aprendido") && comp.passos.equals(Arrays.asList("abre o app Mercado Livre", "tocar Minhas compras", "voltar")),
                "aprendido no cartão: " + (comp == null ? null : comp.passos));
        String e = MemoriaExecucao.salvar(comp.chave, comp.nome, comp.gatilhos, "abre o app Mercado Livre\ntocar Minhas compras");
        confere(e == null && achar(comp.chave) == null && Caminhos.quantos() == 1, "editar o aprendido: vira seu e o aprendido sai (" + e + ")");
        Padroes.Padrao p = Padroes.achar("abre minhas compras no mercado livre");
        confere(p != null && p.doJorge() && p.passos.size() == 2, "o pedido roda o seu");
        MemoriaExecucao.Item zap = achar("c:manda oi pro joao no whatsapp");
        confere(zap != null && zap.passos.get(1).startsWith("("), "passo da IA aparece entre parênteses");
        e = MemoriaExecucao.salvar(zap.chave, zap.nome, zap.gatilhos, String.join("\n", zap.passos));
        confere(e != null && e.contains("só a IA") && achar(zap.chave) != null, "não fixa passo da IA: " + e);
        confere(MemoriaExecucao.apagar(zap.chave) && Caminhos.quantos() == 0, "apaga o aprendido");
    }

    /** Pela voz, mexendo na mesma memória do cartão. */
    static void voz() {
        String r = MemoriaExecucao.comando("Safira, muda o passo 3 da playlist de rock para toca em Rock Clássico");
        confere(r != null && r.startsWith("Pronto") && achar("p:playlist_rock").passos.get(2).equals("tocar rock classico"), "muda o passo 3: " + r);
        confere(Padroes.achar("muda o passo 3 da playlist de rock para toca em Rock Clássico") == null, "o pedido de mudar não roda a playlist");
        r = MemoriaExecucao.comando("acrescenta no caminho da playlist de rock toca em Ordem aleatória");
        MemoriaExecucao.Item rock = achar("p:playlist_rock");
        confere(r != null && r.startsWith("Pronto") && rock.passos.get(rock.passos.size() - 1).equals("tocar ordem aleatoria"), "acrescenta no fim: " + r);
        int antes = rock.passos.size();
        r = MemoriaExecucao.comando("tira o último passo da playlist de rock");
        confere(r != null && r.startsWith("Pronto") && achar("p:playlist_rock").passos.size() == antes - 1, "tira o último: " + r);
        r = MemoriaExecucao.comando("Safira, cria um caminho abrir meu banco: abre o app Nubank, depois toca em Pix");
        confere(r != null && r.startsWith("Pronto, guardei") && Padroes.achar("abre meu banco") != null, "cria com dois-pontos: " + r);
        r = MemoriaExecucao.comando("cria um caminho pras minhas compras abre o app mercado livre e toca em minhas compras");
        Padroes.Padrao comp = Padroes.achar("abre minhas compras");
        confere(r != null && r.startsWith("Pronto, guardei") && comp != null && comp.passos.size() == 2, "cria sem dois-pontos: " + r);
        r = MemoriaExecucao.comando("como é o caminho do meu banco");
        confere(r != null && r.contains("1. abre o app nubank") && r.contains("2. tocar pix"), "lê o caminho: " + r);
        r = MemoriaExecucao.comando("quais caminhos você sabe");
        confere(r != null && r.startsWith("Tenho 3 caminhos"), "lista: " + r);
        r = MemoriaExecucao.comando("muda o gatilho do meu banco para nubank");
        confere(r != null && r.startsWith("Pronto") && Padroes.achar("abre o nubank") != null && Padroes.achar("abre meu banco") == null, "muda o gatilho: " + r);
        r = MemoriaExecucao.comando("apaga o caminho do nubank");
        confere(r != null && r.startsWith("Pronto, apaguei") && Padroes.achar("abre o nubank") == null, "apaga: " + r);
        r = MemoriaExecucao.comando("apaga o caminho da netflix");
        confere(r != null && r.startsWith("Não achei"), "não achou: " + r);
        r = MemoriaExecucao.comando("muda o passo 9 da playlist de rock para voltar");
        confere(r != null && r.contains("tem 5 passos"), "passo que não existe: " + r);
        for (String nao : new String[]{"abre minha playlist de rock", "guarda esse caminho", "esquece os caminhos", "qual o caminho mais rápido pro centro", "toca em Pix"})
            confere(MemoriaExecucao.comando(nao) == null, "não é comando da memória: " + nao);
    }

    /** A autoanálise não troca um do Jorge nem recria um que ele apagou. */
    static void autoanalise() {
        Padroes.Padrao auto = new Padroes.Padrao("aprendido_compras_livre_mercado", "abre minhas compras no mercado livre", "", "Pronto.", true);
        auto.gatilhos.add(Padroes.palavras("abre minhas compras no mercado livre"));
        auto.passos.add(new Padroes.Passo("app", "Mercado Livre", "", false, "", 0));
        confere(Padroes.guardar(auto), "autoanálise guarda um padrão novo");
        MemoriaExecucao.Item it = achar("p:" + auto.id);
        confere(it != null && it.origemTexto().equals("autoanálise"), "aparece como autoanálise");
        confere(MemoriaExecucao.salvar(it.chave, it.nome, it.gatilhos, "abre o app Mercado Livre\ntocar Minhas compras") == null, "o Jorge edita");
        confere(!Padroes.guardar(auto) && achar(it.chave).passos.size() == 2, "autoanálise não troca o editado");
        confere(MemoriaExecucao.apagar(it.chave) && !Padroes.guardar(auto) && achar(it.chave) == null, "autoanálise não recria o apagado");
    }
}
