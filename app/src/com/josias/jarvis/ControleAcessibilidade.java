package com.josias.jarvis;

import android.accessibilityservice.AccessibilityService;

import com.josias.jarvis.cerebro.Confirmacao;
import com.josias.jarvis.cerebro.Controle;

import java.util.List;

/** {@link Controle} sobre o serviço de acessibilidade; sem o serviço ligado, nada funciona e {@link #disponivel()} diz isso.
 *  Com uma confirmação esperando no cartão, tocar, deslizar e digitar não fazem nada (o Jarvis não toca no próprio cartão). */
public final class ControleAcessibilidade implements Controle {
    private JarvisAcessibilidade s() { return JarvisAcessibilidade.instancia; }

    @Override public boolean disponivel() { return s() != null; }

    @Override public List<Elemento> lerTela() {
        JarvisAcessibilidade a = s();
        if (a == null) throw new RuntimeException("acessibilidade desligada");
        return a.lerTela();
    }

    @Override public List<No> lerNos() {
        JarvisAcessibilidade a = s();
        if (a == null) throw new RuntimeException("acessibilidade desligada");
        return a.lerNos();
    }

    @Override public boolean enter() {
        JarvisAcessibilidade a = s();
        if (a == null || Confirmacao.bloqueiaTela()) return false;
        if (a.enter()) return true;
        JarvisService j = JarvisService.instancia;  // reserva: a tecla pelo shell (depuração sem fio ou Shizuku)
        if (j == null) return false;
        com.josias.jarvis.adb.ConexaoAdb.Resultado r = com.josias.jarvis.adb.DepuracaoSemFio.shell(j, "input keyevent 66", 5000);
        return r != null && r.ok();
    }

    @Override public String foco() { JarvisAcessibilidade a = s(); return a == null ? "" : a.foco(); }

    @Override public boolean tocar(int x, int y) { JarvisAcessibilidade a = s(); return a != null && !Confirmacao.bloqueiaTela() && a.tocar(x, y); }

    @Override public boolean deslizar(int x1, int y1, int x2, int y2, int ms) { JarvisAcessibilidade a = s(); return a != null && !Confirmacao.bloqueiaTela() && a.deslizar(x1, y1, x2, y2, ms); }

    @Override public boolean voltar() { JarvisAcessibilidade a = s(); return a != null && a.global(AccessibilityService.GLOBAL_ACTION_BACK); }

    @Override public boolean home() { JarvisAcessibilidade a = s(); return a != null && a.global(AccessibilityService.GLOBAL_ACTION_HOME); }

    @Override public boolean segurar(int x, int y) { JarvisAcessibilidade a = s(); return a != null && !Confirmacao.bloqueiaTela() && a.segurar(x, y); }

    @Override public boolean substituirTexto(String texto) { JarvisAcessibilidade a = s(); return a != null && !Confirmacao.bloqueiaTela() && a.escreverCampo(texto, true); }

    @Override public boolean digitar(String texto) { JarvisAcessibilidade a = s(); return a != null && !Confirmacao.bloqueiaTela() && a.digitar(texto); }

    @Override public boolean abrir(String pacote) {
        JarvisAcessibilidade a = s();
        if (a != null && a.abrir(pacote)) return true;
        JarvisService j = JarvisService.instancia;  // reserva: o serviço da bolha (tem a permissão de sobreposição)
        return j != null && j.abrirApp(pacote);
    }

    @Override public void webCompleto(boolean sim) { JarvisAcessibilidade.modoWeb(sim); }

    @Override public boolean abrirUrl(String url, String pacote) {
        JarvisAcessibilidade a = s();
        if (a != null && a.abrirUrl(url, pacote)) return true;
        JarvisService j = JarvisService.instancia;  // reserva: o serviço da bolha (tem a permissão de sobreposição)
        return j != null && j.abrirUrl(url, pacote);
    }

    @Override public boolean abrirPainelWifi() { JarvisAcessibilidade a = s(); return a != null && a.abrirPainelWifi(); }

    @Override public int alternarSwitch(String contem, boolean ligar) { JarvisAcessibilidade a = s(); return a == null ? -1 : a.alternarSwitch(contem, ligar); }

    @Override public int blocoRapido(String[] nomes, boolean ligar) {
        JarvisAcessibilidade a = s();
        return a == null || Confirmacao.bloqueiaTela() ? -1 : a.blocoRapido(nomes, ligar);
    }

    @Override public int largura() { JarvisAcessibilidade a = s(); return a == null ? 1080 : a.tamanho()[0]; }

    @Override public int altura() { JarvisAcessibilidade a = s(); return a == null ? 2400 : a.tamanho()[1]; }
}
