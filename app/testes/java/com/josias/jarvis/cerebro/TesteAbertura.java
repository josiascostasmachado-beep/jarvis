package com.josias.jarvis.cerebro;

import java.util.Arrays;
import java.util.List;

/** Teste fora do celular da {@link Abertura}: app × site × navegador e achar o app instalado pelo nome falado.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteAbertura {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static void site(String falado, String url, String navegador) {
        Abertura.Pedido p = Abertura.interpretar(falado);
        confere(p.site && url.equals(p.url) && navegador.equals(p.navegador), "\"" + falado + "\" -> " + p);
    }

    static void app(String falado, String nome) {
        Abertura.Pedido p = Abertura.interpretar(falado);
        confere(!p.site && nome.equals(p.nome), "\"" + falado + "\" -> " + p);
    }

    static final List<Abertura.App> CELULAR = Arrays.asList(
            new Abertura.App("YouTube", "com.google.android.youtube"),
            new Abertura.App("YouTube Music", "com.google.android.apps.youtube.music"),
            new Abertura.App("Brave", "com.brave.browser"),
            new Abertura.App("Chrome", "com.android.chrome"),
            new Abertura.App("WhatsApp", "com.whatsapp"),
            new Abertura.App("Instagram", "com.instagram.android"),
            new Abertura.App("Mercado Livre", "com.mercadolibre"),
            new Abertura.App("Câmera", "com.android.camera"),
            new Abertura.App("Calculadora", "com.miui.calculator"),
            new Abertura.App("Xiaomi Home", "com.xiaomi.smarthome"),
            new Abertura.App("Spotify", "com.spotify.music"),
            new Abertura.App("Bling", "br.com.bling.app"),
            new Abertura.App("Termux", "com.termux"),
            new Abertura.App("Gerenciador de arquivos", "com.mi.android.globalFileexplorer"));

    static void acha(String falado, String pacote) {
        Abertura.App a = Abertura.melhorApp(falado, CELULAR);
        String got = a == null ? null : a.pacote;
        confere(pacote == null ? got == null : pacote.equals(got), "app \"" + falado + "\" -> " + a);
    }

    public static void main(String[] args) {
        // ---- o caso do Jorge: site num navegador
        site("YouTube Music no Brave", "https://music.youtube.com", "brave");
        site("o youtube music no brave", "https://music.youtube.com", "brave");
        site("youtube music pelo navegador brave", "https://music.youtube.com", "brave");
        site("no Brave o YouTube Music", "https://music.youtube.com", "brave");
        site("youtube no chrome", "https://www.youtube.com", "chrome");
        site("o google no google chrome", "https://www.google.com", "google chrome");
        site("o WhatsApp no navegador", "https://web.whatsapp.com", "");
        site("site do mercado livre no firefox", "https://www.mercadolivre.com.br", "firefox");
        site("g1.globo.com no brave", "https://g1.globo.com", "brave");
        site("prefeitura de içara no brave", "https://www.google.com/search?q=prefeitura+de+icara", "brave");

        // ---- site sem navegador
        site("g1.globo.com", "https://g1.globo.com", "");
        site("https://music.youtube.com/explore", "https://music.youtube.com/explore", "");
        site("youtube ponto com", "https://youtube.com", "");
        site("o site do g1", "https://g1.globo.com", "");
        site("a página da Shopee", "https://shopee.com.br", "");
        site("whatsapp web", "https://web.whatsapp.com", "");
        site("o navegador", "https://www.google.com", "");

        // ---- app (nada de navegador nem site no pedido)
        app("YouTube Music", "youtube music");
        app("o Brave", "brave");
        app("o Chrome", "chrome");
        app("a câmera", "camera");
        app("Mercado Livre", "mercado livre");
        app("o app do banco", "app do banco");

        // ---- achar o app instalado pelo nome falado
        acha("YouTube Music", "com.google.android.apps.youtube.music");
        acha("youtube", "com.google.android.youtube");
        acha("a Câmera", "com.android.camera");
        acha("camera", "com.android.camera");
        acha("Spotfy", "com.spotify.music");             // erro do reconhecimento de voz
        acha("whats app", "com.whatsapp");
        acha("insta", "com.instagram.android");
        acha("mercado", "com.mercadolibre");
        acha("home", "com.xiaomi.smarthome");
        acha("gerenciador", "com.mi.android.globalFileexplorer");
        acha("arquivos", "com.mi.android.globalFileexplorer");
        acha("termux", "com.termux");
        acha("brave", "com.brave.browser");
        acha("netflix", null);                             // não instalado: nada de abrir outro app no lugar
        acha("youtube music no brave", null);
        acha("tv", null);

        // ---- navegador pedido -> app instalado
        confere(Abertura.navegador("brave", CELULAR).pacote.equals("com.brave.browser"), "navegador brave -> Brave");
        confere(Abertura.navegador("google chrome", CELULAR).pacote.equals("com.android.chrome"), "navegador google chrome -> Chrome");
        confere(Abertura.navegador("firefox", CELULAR) == null, "firefox não instalado -> null (usa o padrão)");
        confere(Abertura.navegador("", CELULAR) == null, "sem navegador -> padrão");
        confere(Abertura.nomeNavegador("duckduckgo").equals("DuckDuckGo"), "nome bonito do navegador");

        System.out.println(falhas == 0 ? "TesteAbertura: tudo certo" : "TesteAbertura: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
