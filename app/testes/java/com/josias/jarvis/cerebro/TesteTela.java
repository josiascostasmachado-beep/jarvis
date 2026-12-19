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

    /** Tela de mentira: tocar em "Configurações" troca a tela; outro toque acrescenta um aviso. */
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
            else { tela = new ArrayList<>(tela); tela.add(new Controle.Elemento("Mensagem enviada", 300, 1400, "text")); }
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
        Boolean desbloqueio = null; int pedidosDesbloqueio = 0;  // null = não configurado
        public Boolean desbloquearPorVoz() { pedidosDesbloqueio++; if (Boolean.TRUE.equals(desbloqueio)) bloqueado = false; return desbloqueio; }
        Confirmacao.Pedido cartao;
        public void pedirConfirmacao(Confirmacao.Pedido p) { cartao = p; }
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
        // botão sensível: vira pedido no cartão, nada é tocado antes do "Confirmar"
        r = cb.processar("aperta enviar");
        confere(r.startsWith("Pra tocar em \"Enviar\" preciso do seu ok") && t.feito.isEmpty() && amb.cartao != null,
                "enviar vira pedido no cartão: " + r);
        confere(amb.cartao != null && amb.cartao.descricao.equals("Tocar em \"Enviar\" no com.app."), "descrição do cartão: " + (amb.cartao == null ? null : amb.cartao.descricao));
        r = cb.processar("sim"); confere(r.equals(Cerebro.SO_NO_CARTAO) && t.feito.isEmpty(), "\"sim\" por voz não confirma: " + r);
        r = cb.processar("pode mandar"); confere(r.equals(Cerebro.SO_NO_CARTAO) && t.feito.isEmpty(), "\"pode mandar\" por voz não confirma: " + r);
        r = cb.processar("toca em wi-fi"); confere(r.equals(Ponte.ESPERANDO_CARTAO) && t.feito.isEmpty(), "com cartão aberto, nada na tela: " + r);
        r = cb.confirmarPeloCartao(amb.cartao.id + 1); confere(r.contains("expirou") && t.feito.isEmpty(), "número errado não confirma: " + r);
        r = cb.confirmarPeloCartao(amb.cartao.id);
        confere(r.equals("Pronto, toquei em Enviar.") && t.feito.contains("tocar 600,1500"), "Confirmar no cartão toca: " + r);
        r = cb.confirmarPeloCartao(amb.cartao.id); confere(r.contains("expirou"), "o mesmo pedido não roda duas vezes: " + r);
        t.feito.clear();
        cb.processar("aperta enviar");
        r = cb.processar("cancela"); confere(r.startsWith("Cancelado") && Confirmacao.pendente(System.currentTimeMillis()) == null, "\"cancela\" por voz cancela: " + r);
        r = cb.confirmarPeloCartao(amb.cartao.id); confere(r.contains("expirou") && t.feito.isEmpty(), "depois de cancelar, Confirmar não faz nada: " + r);
        cb.processar("aperta enviar");
        t.tela.set(2, new Controle.Elemento("Enviar", 600, 900, "content-desc"));  // o botão mudou de lugar
        r = cb.confirmarPeloCartao(amb.cartao.id); confere(r.contains("não está mais no mesmo lugar") && t.feito.isEmpty(), "tela mudou: não toca: " + r);
        t.tela = new TelaFalsa().tela;
        cb.processar("aperta enviar");
        Confirmacao.Pedido velho = amb.cartao;
        confere(Confirmacao.pendente(System.currentTimeMillis() + Confirmacao.VALIDADE_MS + 1) == null, "pedido vence em 1 minuto");
        r = cb.confirmarPeloCartao(velho.id); confere(r.contains("expirou") && t.feito.isEmpty(), "vencido não confirma: " + r);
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
        // código de voz: só para enviar mensagem
        final java.util.Map<String, String> prefs = new java.util.HashMap<>();
        CodigoVoz.usar(new CodigoVoz.Guarda() {
            public String ler(String k) { return prefs.get(k); }
            public void gravar(String k, String v) { if (v == null) prefs.remove(k); else prefs.put(k, v); }
        });
        t.tela = new TelaFalsa().tela; t.feito.clear();
        cb.processar("aperta enviar");
        r = cb.processar("código abacaxi azul");
        confere(r.startsWith("Você ainda não cadastrou") && t.feito.isEmpty(), "sem código cadastrado: " + r);
        confere(CodigoVoz.definir("sim") != null, "código curto ou de palavra comum é recusado");
        confere(CodigoVoz.definir("Abacaxi Azul") == null, "código cadastrado");
        confere(!prefs.toString().toLowerCase().contains("abacaxi"), "o código não fica guardado em texto: " + prefs.keySet());
        r = cb.processar("código abacaxi verde");
        confere(r.equals("Código errado. Restam 2 tentativas.") && t.feito.isEmpty(), "código errado: " + r);
        r = cb.processar("Código: abacaxi, azul!");
        confere(r.equals("Pronto, toquei em Enviar.") && t.feito.contains("tocar 600,1500"), "código certo confirma o envio: " + r);
        r = cb.processar("código abacaxi azul");
        confere(r.equals("Não tem nada esperando confirmação."), "código sem pedido não faz nada: " + r);
        // pagar não aceita código, nem o certo
        t.tela = new TelaFalsa().tela; t.feito.clear();
        t.tela.add(new Controle.Elemento("Pagar com Pix", 500, 1800, "text"));
        r = cb.processar("toca em pagar com pix");
        confere(r.endsWith("toca em Confirmar no cartão do Jarvis.") && !amb.cartao.porCodigo, "pix pede só o toque: " + r);
        r = cb.processar("código abacaxi azul");
        confere(r.startsWith("Esse só com o toque") && t.feito.isEmpty(), "código não paga: " + r);
        Confirmacao.cancelar();
        // 3 erros travam
        cb.processar("aperta enviar");
        cb.processar("código errado um"); cb.processar("código errado dois");
        r = cb.processar("código errado tres");
        confere(r.startsWith("O código de voz travou") && CodigoVoz.travado(), "3 erros travam: " + r);
        r = cb.processar("código abacaxi azul");
        confere(r.startsWith("O código de voz travou") && t.feito.isEmpty(), "travado, nem o certo vale: " + r);
        confere(CodigoVoz.definir("laranja madura") == null && !CodigoVoz.travado(), "cadastrar outro destrava");
        Confirmacao.cancelar();

        amb.bloqueado = true; t.feito.clear();
        r = cb.processar("toca em configurações");
        confere(r.contains("bloqueado") && t.feito.isEmpty() && amb.pedidosDesbloqueio == 0, "celular bloqueado: nada é tocado: " + r);

        // pedido por voz com o celular bloqueado: passa pelo desbloqueio por voz e segue o pedido se abrir
        Cerebro.Resultado rv = cb.atenderPorVoz("Safira, toca em configurações", false);
        confere(Cerebro.BLOQUEADO.equals(rv.resposta) && t.feito.isEmpty() && amb.pedidosDesbloqueio == 1, "bloqueado sem desbloqueio configurado: pede para desbloquear: " + rv.resposta);
        amb.desbloqueio = false;
        rv = cb.atenderPorVoz("toca em configurações", false);
        confere(rv.resposta == null && t.feito.isEmpty() && amb.pedidosDesbloqueio == 2, "voz/código não bateu: não faz o pedido");
        amb.desbloqueio = true;
        rv = cb.atenderPorVoz("toca em configurações", false);
        confere(!t.feito.isEmpty() && !amb.bloqueado && amb.pedidosDesbloqueio == 3, "abriu pela voz: segue o pedido: " + rv.resposta + " " + t.feito);
        t.feito.clear();
        rv = cb.atenderPorVoz("que horas são", false);
        confere(amb.pedidosDesbloqueio == 3, "desbloqueado: não pede desbloqueio de novo");
        amb.bloqueado = true;
        rv = cb.atenderPorVoz("que horas são", false);
        confere(amb.pedidosDesbloqueio == 3 && rv.resposta != null && rv.resposta.startsWith("Agora são"), "hora bloqueado: responde sem desbloquear");
        rv = cb.atenderPorVoz("Safira, desbloqueia o celular", false);
        confere(Cerebro.ABRI.equals(rv.resposta) && amb.pedidosDesbloqueio == 4 && t.feito.isEmpty(), "\"desbloqueia\": abre e para");
        rv = cb.atenderPorVoz("desbloqueia", false);
        confere(Cerebro.JA_ABERTO.equals(rv.resposta) && amb.pedidosDesbloqueio == 4, "\"desbloqueia\" já aberto");
        amb.bloqueado = true; amb.desbloqueio = null;
        rv = cb.atenderPorVoz("destranca o celular", false);
        confere(Cerebro.RECUSA_DESBLOQUEIO.equals(rv.resposta), "\"destranca\" sem configurar: explica");
        confere(Cerebro.soDesbloquear("desbloqueia o celular por favor") && Cerebro.soDesbloquear("abre o celular")
                && !Cerebro.soDesbloquear("desbloqueia e abre o WhatsApp") && !Cerebro.soDesbloquear("libera a tela e lê as mensagens"), "só desbloquear × desbloquear e pedir");
        System.out.println(falhas == 0 ? "TUDO OK (tela)" : falhas + " FALHA(S) (tela)");
        if (falhas > 0) System.exit(1);
    }
}
