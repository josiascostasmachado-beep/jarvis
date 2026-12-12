package com.josias.jarvis.cerebro;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Teste fora do celular dos comandos de tela por voz, com uma tela de mentira.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteTela {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    /** Tela de mentira: tocar em "Configurações" troca a tela. */
    static final class TelaFalsa implements Controle {
        List<Controle.Elemento> tela = new ArrayList<>(Arrays.asList(
                new Controle.Elemento("Configurações", 100, 200, "text"), new Controle.Elemento("Wi-Fi", 100, 300, "text"),
                new Controle.Elemento("Enviar", 600, 1500, "content-desc"), new Controle.Elemento("Mensagem", 300, 1500, "text")));
        List<String> feito = new ArrayList<>();
        public boolean disponivel() { return true; }
        public List<Controle.Elemento> lerTela() { return new ArrayList<>(tela); }
        public String foco() { return "com.app/Principal"; }
        public boolean tocar(int x, int y) {
            feito.add("tocar " + x + "," + y);
            if (x == 100 && y == 200) tela = new ArrayList<>(Arrays.asList(new Controle.Elemento("Rede e internet", 100, 200, "text")));
            return true;
        }
        public boolean deslizar(int x1, int y1, int x2, int y2, int ms) {
            feito.add("deslizar " + (y2 < y1 ? "baixo" : "cima"));
            tela = new ArrayList<>(tela); tela.add(new Controle.Elemento("item " + feito.size(), 1, 1, "text"));
            return true;
        }
        public boolean voltar() { feito.add("voltar"); return true; }
        public boolean home() { feito.add("home"); return true; }
        public boolean digitar(String texto) { feito.add("digitar " + texto); return true; }
        public boolean abrir(String pacote) { return true; }
        public boolean abrirPainelWifi() { return true; }
        public int alternarSwitch(String contem, boolean ligar) { return -1; }
        public int largura() { return 1080; }
        public int altura() { return 2400; }
    }

    static final class AmbFalso implements Ambiente {
        Boolean bloqueado = false;
        public Context contexto() { return null; }
        public Boolean bloqueado() { return bloqueado; }
        public void estado(String nome) { }
        public void falar(String texto) { }
        public void aguardarFala(long limiteMs) { }
        public void executado(String mensagem) { }
        public void pausarEscuta() { }
    }

    static String rota(String frase) {
        Router.Rota r = Router.classificar(frase);
        return r.nome + (r.parametros.isEmpty() ? "" : " " + new java.util.TreeMap<>(r.parametros));
    }

    public static void main(String[] a) {
        String[][] casos = {
                {"toca em Configurações", "acao:tela {alvo=configuracoes, op=tocar}"},
                {"clica no botão Wi-Fi", "acao:tela {alvo=wifi, op=tocar}"},
                {"aperta Enviar por favor", "acao:tela {alvo=enviar, op=tocar}"},
                {"rola pra baixo", "acao:tela {direcao=baixo, op=rolar}"},
                {"sobe a tela", "acao:tela {direcao=cima, op=rolar}"},
                {"volta", "acao:tela {op=voltar}"},
                {"vai pra tela inicial", "acao:tela {op=inicio}"},
                {"lê a tela", "acao:tela {op=ler}"},
                {"o que tem na tela", "acao:tela {op=ler}"},
                {"digita Bom dia, Maria!", "acao:tela {op=digitar, texto=Bom dia, Maria}"},
                // não podem virar comando de tela
                {"toca a música", "acao:controle_midia"},
                {"volta a música", "acao:controle_midia"},
                {"abre o WhatsApp", "acao:abrir_app"},
                {"escreva um poema", "modelo:1_5b"},
        };
        for (String[] c : casos) { String r = rota(c[0]); confere(r.equals(c[1]), "\"" + c[0] + "\" -> " + r); }

        TelaFalsa t = new TelaFalsa(); AmbFalso amb = new AmbFalso();
        Cerebro cb = new Cerebro(amb, t);
        String r = cb.processar("toca em configurações");
        confere(r.equals("Pronto, toquei em Configurações.") && t.feito.contains("tocar 100,200"), "tocar: " + r);
        t.tela = new TelaFalsa().tela; t.feito.clear();
        r = cb.processar("aperta enviar");
        confere(r.startsWith("Não toco em \"Enviar\"") && t.feito.isEmpty(), "botão de enviar recusado: " + r);
        r = cb.processar("clica em Pix");
        confere(r.startsWith("Não achei") || r.startsWith("Não toco"), "alvo que não está na tela: " + r);
        r = cb.processar("lê a tela");
        confere(r.equals("Na tela: Configurações; Wi-Fi; Enviar; Mensagem."), "ler: " + r);
        r = cb.processar("digita Bom dia, Maria!");
        confere(r.startsWith("Pronto, digitei") && t.feito.contains("digitar Bom dia, Maria"), "digitar sem enviar: " + r);
        r = cb.processar("rola pra baixo");
        confere(r.equals("Pronto, rolei para baixo.") && t.feito.contains("deslizar baixo"), "rolar: " + r);
        r = cb.processar("volta");
        confere(r.equals("Pronto, voltei.") && t.feito.contains("voltar"), "voltar: " + r);
        amb.bloqueado = true; t.feito.clear();
        r = cb.processar("toca em configurações");
        confere(r.contains("bloqueado") && t.feito.isEmpty(), "celular bloqueado: nada é tocado: " + r);
        System.out.println(falhas == 0 ? "TUDO OK (tela)" : falhas + " FALHA(S) (tela)");
        if (falhas > 0) System.exit(1);
    }
}
