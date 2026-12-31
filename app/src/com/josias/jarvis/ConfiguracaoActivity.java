package com.josias.jarvis;

import com.josias.jarvis.cerebro.Identidade;
import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Configuração do Jarvis (engrenagem no canto do chat; antes era a tela do ícone, que agora abre o ChatActivity):
 * ligar/desligar o serviço (o Jarvis roda inteiro dentro do app,
 * sem Termux), escolher a API da conversa e liberar o que ele precisa (acessibilidade, notificações...).
 * A API escolhida fica nas preferências "api" e o cérebro (cerebro/Conversa.java) a lê a cada pergunta.
 */
public class ConfiguracaoActivity extends Activity {
    static final String PREFS_API = "api";
    static final long ESPERA_LIGAR_MS = 8000;

    private static final int FUNDO = 0xFF060B14, CARTAO = 0xFF0E1A2A, CIAN = 0xFF3DD9FF, TEXTO = 0xFFE6EEF6,
            SUAVE = 0xFFA9BDD1, AMBAR = 0xFFFFB547, VERDE = 0xFF7CF0B0, VERMELHO = 0xFFFF6B6B;

    /** Atalhos para provedores conhecidos (API compatível com OpenAI): nome, URL base, modelo sugerido. São só sugestões:
     *  qualquer outro provedor funciona preenchendo os campos à mão (toque em "Outro"). */
    private static final String[][] PRESETS = {
            {"Luna", "https://api.experientiallabs.ai/v1", "gpt-6-luna"},
            {"Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"},
            {"Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"},
            {"OpenRouter", "https://openrouter.ai/api/v1", "deepseek/deepseek-chat"},
            {"OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"},
            {"VPS", "https://seu-servidor/v1", "qwen2.5-3b-instruct"},
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences api;
    private TextView status, dica, permissoes, resultadoTeste;
    private Button botaoLigar;
    private Switch escuta;
    private RadioGroup uso;
    private EditText campoNome, campoUrl, campoModelo, campoChave, campoComoChave, campoExtras, campoCorpo;
    private LinearLayout linhaPresets;
    private long pedidoLigarEm = 0, pedidoDesligarEm = 0;
    private boolean atualizandoEscuta = false;
    private ScrollView rolagem;
    /** Cartões pelo título: o guia rola a tela até o cartão de cada item. */
    private final java.util.Map<String, LinearLayout> cartoes = new java.util.HashMap<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = getSharedPreferences(PREFS_API, MODE_PRIVATE);
        com.josias.jarvis.cerebro.Segredo.migrar(api);  // chave salva por versões antigas: passa a ficar cifrada
        com.josias.jarvis.cerebro.Armazem.iniciar(this);  // antes dos textos: eles dizem Safira ou Jarvis (Identidade)
        getWindow().setStatusBarColor(FUNDO);
        getWindow().setNavigationBarColor(FUNDO);

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setPadding(dp(18), dp(22), dp(18), dp(28));
        rolagem = new ScrollView(this);
        rolagem.setBackgroundColor(FUNDO);
        rolagem.addView(raiz);
        setContentView(rolagem);

        TextView voltarChat = texto("‹ Chat com " + Identidade.oNome(), 15, CIAN);
        voltarChat.setPadding(0, dp(2), 0, dp(10));
        voltarChat.setOnClickListener(v -> voltarAoChat());
        raiz.addView(voltarChat);
        TextView titulo = texto("Configuração", 30, TEXTO);
        titulo.setTypeface(Typeface.DEFAULT_BOLD);
        raiz.addView(titulo);

        // ---- guia: o que falta configurar, item por item, com atalho para cada um
        montarGuia(raiz);

        // ---- ativação
        LinearLayout ativ = cartao(raiz, "Ativação");
        status = texto("", 17, TEXTO);
        ativ.addView(status);
        dica = texto("", 13, SUAVE);
        ativ.addView(dica);
        botaoLigar = botao("Ligar Jarvis", true);
        botaoLigar.setOnClickListener(v -> alternarLigado());
        ativ.addView(botaoLigar, cheio(dp(12)));
        escuta = new Switch(this);
        escuta.setText("Escutar a palavra \"" + Identidade.nome() + "\"");
        escuta.setTextColor(TEXTO);
        escuta.setTextSize(15);
        escuta.setOnCheckedChangeListener((v, marcado) -> {
            if (atualizandoEscuta) return;
            JarvisService s = JarvisService.instancia;
            if (s != null) s.definirEscuta(marcado);
        });
        ativ.addView(escuta, cheio(dp(10)));

        montarChamada(raiz);

        // ---- API da conversa
        LinearLayout cartaoApi = cartao(raiz, "Cérebro da conversa");
        cartaoApi.addView(texto("Ações (abrir app, wifi, mídia) continuam no celular. Isto escolhe quem responde as perguntas.", 13, SUAVE));
        uso = new RadioGroup(this);
        uso.addView(radio("local", "Só o modelo do celular (funciona sem internet; baixe abaixo)"));
        uso.addView(radio("complexas", "API só nas perguntas difíceis"));
        uso.addView(radio("nuvem", "API em todas as perguntas"));
        cartaoApi.addView(uso, cheio(dp(8)));

        cartaoApi.addView(texto("Provedor (toque para trocar; a chave de cada um fica guardada). "
                + "Qualquer provedor serve: toque em Outro e preencha à mão.", 13, SUAVE), cheio(dp(12)));
        linhaPresets = new LinearLayout(this);
        montarChips();
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(linhaPresets);
        cartaoApi.addView(hs, cheio(dp(6)));

        campoNome = campo(cartaoApi, "Nome (qualquer um; vira um atalho salvo)", InputType.TYPE_CLASS_TEXT);
        campoUrl = campo(cartaoApi, "URL: a base (ex.: https://provedor.com/v1) ou o endereço completo (…/chat/completions)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        campoModelo = campo(cartaoApi, "Modelo (o nome que o provedor usa; pode ficar vazio)", InputType.TYPE_CLASS_TEXT);
        campoChave = campo(cartaoApi, "Chave da API (pode ficar vazia)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        cartaoApi.addView(texto("Avançado (só se o provedor pedir)", 13, SUAVE), cheio(dp(14)));
        campoComoChave = campo(cartaoApi, "Como mandar a chave (vazio = Authorization: Bearer; ou x-api-key; ou ?key; ou nenhum)",
                InputType.TYPE_CLASS_TEXT);
        campoExtras = campo(cartaoApi, "Cabeçalhos extras (um por linha, Nome: valor)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        campoExtras.setSingleLine(false);
        campoExtras.setMinLines(2);
        campoCorpo = campo(cartaoApi, "Campos extras no pedido (JSON, ex.: {\"top_p\": 0.9})", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        campoCorpo.setSingleLine(false);
        campoCorpo.setMinLines(2);

        LinearLayout linhaBotoes = new LinearLayout(this);
        Button salvar = botao("Salvar e usar", true);
        salvar.setOnClickListener(v -> salvar());
        Button testar = botao("Testar", false);
        testar.setOnClickListener(v -> testar());
        LinearLayout.LayoutParams metade = new LinearLayout.LayoutParams(0, -2, 1);
        metade.rightMargin = dp(8);
        linhaBotoes.addView(salvar, metade);
        linhaBotoes.addView(testar, new LinearLayout.LayoutParams(0, -2, 1));
        cartaoApi.addView(linhaBotoes, cheio(dp(12)));
        resultadoTeste = texto("", 13, SUAVE);
        cartaoApi.addView(resultadoTeste, cheio(dp(8)));

        // ---- modelo do celular (sem internet, sem Termux)
        montarModeloLocal(raiz);
        montarVisao(raiz);

        // ---- personalidade (Safira ou o Jarvis original)
        montarPersonalidade(raiz);
        montarRosto(raiz);
        montarGerador(raiz);

        // ---- código de voz
        com.josias.jarvis.cerebro.CodigoVoz.usar(this);
        LinearLayout cod = cartao(raiz, "Código de voz");
        cod.addView(texto("Para enviar mensagem, você pode confirmar falando \"código\" e a sua senha, em vez de tocar em Confirmar. "
                + "Pagar, pix, comprar e apagar continuam só no toque: quem estiver perto pode ouvir a senha. "
                + "A senha não fica guardada, só um resumo dela; 3 erros travam o código até você cadastrar outro.", 13, SUAVE), cheio(dp(6)));
        statusCodigo = texto("", 14, TEXTO);
        cod.addView(statusCodigo, cheio(dp(10)));
        EditText campoCodigo = campo(cod, "Novo código (duas palavras, por exemplo)",
                android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout linhaCod = new LinearLayout(this);
        Button salvarCod = botao("Salvar código", true);
        salvarCod.setOnClickListener(v -> {
            String erro = com.josias.jarvis.cerebro.CodigoVoz.definir(campoCodigo.getText().toString());
            campoCodigo.setText("");
            mostrarCodigo(erro);
        });
        Button apagarCod = botao("Desligar", false);
        apagarCod.setOnClickListener(v -> { com.josias.jarvis.cerebro.CodigoVoz.apagar(); mostrarCodigo(null); });
        LinearLayout.LayoutParams metadeCod = new LinearLayout.LayoutParams(0, -2, 1);
        metadeCod.rightMargin = dp(8);
        linhaCod.addView(salvarCod, metadeCod);
        linhaCod.addView(apagarCod, new LinearLayout.LayoutParams(0, -2, 1));
        cod.addView(linhaCod, cheio(dp(12)));
        mostrarCodigo(null);

        // ---- desbloqueio por voz
        montarDesbloqueio(raiz);

        // ---- ordens do Claude por notificação
        montarOrdens(raiz);
        montarAutonomia(raiz);
        montarMemorias(raiz);

        // ---- áudios e fotos do WhatsApp
        LinearLayout zap = cartao(raiz, "Áudios e fotos do WhatsApp");
        zap.addView(texto("Para entender os áudios e as fotos que chegam, o Jarvis lê os arquivos que o WhatsApp baixou "
                + "e manda para a API transcrever ou descrever. Precisa do acesso a todos os arquivos. "
                + "O Groq transcreve áudio de graça: salve o Groq no cartão acima (com a chave) e escreva Groq aqui. "
                + "Vazio = o mesmo provedor da conversa.", 13, SUAVE), cheio(dp(6)));
        Button arquivos = botao("Liberar acesso aos arquivos (áudios e fotos)", false);
        arquivos.setOnClickListener(v -> pedirAcessoAosArquivos());
        zap.addView(arquivos, cheio(dp(10)));
        SharedPreferences midia = getSharedPreferences("midia", MODE_PRIVATE);
        EditText campoPerfilMidia = campo(zap, "Provedor salvo para áudios e fotos (ex.: Groq)", InputType.TYPE_CLASS_TEXT);
        EditText campoAudio = campo(zap, "Modelo de áudio (vazio = whisper-large-v3-turbo no Groq, whisper-1 nos outros)", InputType.TYPE_CLASS_TEXT);
        EditText campoImagem = campo(zap, "Modelo de imagem (vazio = o da conversa; no Groq, um llama-4 com visão)", InputType.TYPE_CLASS_TEXT);
        campoPerfilMidia.setText(midia.getString("perfil", ""));
        campoAudio.setText(midia.getString("modelo_audio", ""));
        campoImagem.setText(midia.getString("modelo_imagem", ""));
        TextView resultadoMidia = texto("", 13, SUAVE);
        Button salvarMidia = botao("Salvar", true);
        salvarMidia.setOnClickListener(v -> {
            String perfil = campoPerfilMidia.getText().toString().trim();
            if (!perfil.isEmpty() && perfis().optJSONObject(perfil) == null) {
                resultadoMidia.setText("Não achei o provedor \"" + perfil + "\" salvo. Salve ele no cartão do cérebro primeiro (com a chave).");
                resultadoMidia.setTextColor(VERMELHO);
                return;
            }
            midia.edit().putString("perfil", perfil).putString("modelo_audio", campoAudio.getText().toString().trim())
                    .putString("modelo_imagem", campoImagem.getText().toString().trim()).apply();
            resultadoMidia.setText("Salvo.");
            resultadoMidia.setTextColor(VERDE);
        });
        zap.addView(salvarMidia, cheio(dp(12)));
        zap.addView(resultadoMidia, cheio(dp(8)));

        // ---- avisos sozinhos
        montarAvisos(raiz);

        // ---- configuração (uma vez)
        LinearLayout conf = cartao(raiz, "Configuração");
        permissoes = texto("", 14, TEXTO);
        conf.addView(permissoes);
        Button pedir = botao("Conceder permissões", false);
        pedir.setOnClickListener(v -> pedirPermissoes(false));
        conf.addView(pedir, cheio(dp(10)));
        Button acess = botao("Ligar a acessibilidade do Jarvis", false);
        acess.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        conf.addView(acess, cheio(dp(8)));
        Button notifs = botao("Liberar acesso às notificações", false);
        notifs.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        conf.addView(notifs, cheio(dp(8)));
        Button bateria = botao("Tirar a restrição de bateria", false);
        bateria.setOnClickListener(v -> pedirSemRestricaoDeBateria());
        conf.addView(bateria, cheio(dp(8)));
        Button uso = botao("Liberar acesso ao uso de apps", false);
        uso.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        conf.addView(uso, cheio(dp(8)));
        Button auto = botao("Início automático (Xiaomi/HyperOS)", false);
        auto.setOnClickListener(v -> abrirInicioAutomatico());
        conf.addView(auto, cheio(dp(8)));
        Button infoApp = botao("Abrir os ajustes do app (configurações restritas)", false);
        infoApp.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        conf.addView(infoApp, cheio(dp(8)));
        conf.addView(texto("A acessibilidade é o que deixa o Jarvis ver a tela e tocar nela (no lugar do Shizuku). "
                + "Se o Android disser \"configuração restrita\", abra os ajustes do app, toque nos três pontos e escolha "
                + "\"Permitir configurações restritas\". Nada de Termux é necessário.", 13, SUAVE), cheio(dp(12)));

        Button imp = botao("Importar backup (jarvis-backup.zip)", false);
        imp.setOnClickListener(v -> {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            it.addCategory(Intent.CATEGORY_OPENABLE);
            it.setType("*/*");
            startActivityForResult(it, 77);
        });
        conf.addView(imp, cheio(dp(8)));
        conf.addView(texto("Traz o histórico, as tarefas e as coletas do Jarvis antigo (arquivo gerado por app/backup.sh no Termux, em Download/jarvis-backup).", 13, SUAVE), cheio(dp(12)));

        montarDepuracao(raiz);
        montarAtualizacao(raiz);

        carregarTela();
        if (getIntent() != null && getIntent().getBooleanExtra("ligar", false)) ui.post(this::ligar);
        if (getIntent() != null && getIntent().getBooleanExtra("atualizar", false)) ui.post(this::verificarAtualizacao);
        if (irDepois != null) { String t = irDepois; irDepois = null; ui.postDelayed(() -> irPara(t), 300); }
        String cartaoPedido = getIntent() != null ? getIntent().getStringExtra("cartao") : null;  // atalho: abre num cartão (o teste do emulador usa)
        if (cartaoPedido != null) ui.postDelayed(() -> irPara(cartaoPedido), 500);
    }

    // ------------------------------------------------------------------ rosto anime da Safira
    private RostoView previaRosto;
    private TextView falaRosto, avisoRosto;
    private LinearLayout editorRosto;
    private com.josias.jarvis.cerebro.Aparencia rostoAtual;

    private static final Object[][] OP_CABELO = {{"azul noite", 0xFF2A3070}, {"preto azulado", 0xFF1E2140}, {"preto", 0xFF1A1A22}, {"castanho", 0xFF5C3A2A},
            {"castanho claro", 0xFF8A5A3C}, {"loiro", 0xFFF0CF7A}, {"platinado", 0xFFF3E6C4}, {"ruivo", 0xFFC8522A}, {"vermelho", 0xFFC0263A},
            {"rosa", 0xFFF27FB2}, {"roxo", 0xFF6A3FB5}, {"azul", 0xFF2F62F0}, {"branco", 0xFFF2F2F5}};
    private static final Object[][] OP_MECHAS = {{"nenhuma", 0}, {"azul safira", 0xFF2F62F0}, {"azul claro", 0xFF7DB8F0}, {"rosa", 0xFFF27FB2},
            {"roxo", 0xFF6A3FB5}, {"vermelho", 0xFFC0263A}, {"turquesa", 0xFF2EC4C4}, {"loiro", 0xFFF0CF7A}, {"verde", 0xFF2E9E6A}};
    private static final Object[][] OP_OLHOS = {{"azul safira", 0xFF2C6BEF}, {"azul claro", 0xFF5FA8F5}, {"verde", 0xFF3E9E4E},
            {"esmeralda", 0xFF1E9E6A}, {"mel", 0xFFC88A2E}, {"castanho", 0xFF7A4A2A}, {"violeta", 0xFF8A4FE0}, {"vermelho", 0xFFD0303E}, {"cinza", 0xFF8A94A6}};
    private static final Object[][] OP_PELE = {{"bem clara", 0xFFFFEDE4}, {"clara", 0xFFFFE4D6}, {"morena clara", 0xFFF1C9A5},
            {"morena", 0xFFD9A47E}, {"morena escura", 0xFF9C6644}, {"negra", 0xFF8A5A3E}};
    private static final Object[][] OP_ROUPA = {{"preto", 0xFF17161D}, {"branco", 0xFFEDEDF2}, {"cinza", 0xFF55595F}, {"azul", 0xFF2D57C8},
            {"azul marinho", 0xFF1C2A55}, {"vinho", 0xFF6A1E2E}, {"vermelho", 0xFFB32535}, {"rosa", 0xFFF08DB8}, {"roxo", 0xFF5B3A9A}, {"verde", 0xFF2E7D55}};

    private void montarRosto(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, "Rosto da Safira");
        c.addView(texto("No lugar da bolinha do canto da tela, a Safira em ilustração de anime: pisca, respira, balança o cabelo, "
                + "mexe a boca com a voz e faz gestos do jeito dela, sem roteiro: ri, dá piscadinha, fica tímida, revira os olhos, "
                + "pelo humor dela e pelo que ela escolhe dizer. Desligado, fica a bolinha de sempre.", 13, SUAVE), cheio(dp(6)));
        Switch ligado = new Switch(this);
        ligado.setText("Mostrar o rosto no lugar da bolinha");
        ligado.setTextColor(TEXTO);
        ligado.setTextSize(15);
        ligado.setChecked(com.josias.jarvis.cerebro.RostoSafira.ligado());
        c.addView(ligado, cheio(dp(10)));
        if (!Identidade.safira()) c.addView(texto("Só aparece com a Safira: no Jarvis original fica a bolinha.", 13, AMBAR), cheio(dp(6)));

        rostoAtual = com.josias.jarvis.cerebro.RostoSafira.aparencia();
        previaRosto = new RostoView(this);
        previaRosto.setAparencia(rostoAtual);
        previaRosto.setAfeto(com.josias.jarvis.cerebro.Personalidade.afeto());
        c.addView(previaRosto, cheio(dp(12)));

        // estados para ver na prévia
        LinearLayout estados = new LinearLayout(this);
        String[][] es = {{"Espera", "espera"}, {"Ouvindo", "ouvindo"}, {"Pensando", "pensando"}, {"Falando", "falando"},
                {"Executando", "executando"}, {"Dormindo", "pausado"}, {"Feliz", "feliz"}};
        java.util.List<Button> botoesEstado = new java.util.ArrayList<>();
        for (String[] e : es) {
            Button b = botao(e[0], "espera".equals(e[1]));
            b.setTextSize(13);
            b.setOnClickListener(v -> {
                int afeto = com.josias.jarvis.cerebro.Personalidade.afeto();
                if ("feliz".equals(e[1])) { previaRosto.setAfeto(Math.max(afeto, 380)); previaRosto.setEstado("espera"); previaRosto.reagir(3); }
                else if ("brava".equals(e[1])) { previaRosto.setAfeto(Math.min(afeto, -380)); previaRosto.setEstado("espera"); previaRosto.reagir(-3); }
                else { previaRosto.setAfeto(afeto); previaRosto.setEstado(e[1]); }
                for (Button o : botoesEstado) estiloBotao(o, o == v);
            });
            botoesEstado.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            estados.addView(b, lp);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(estados);
        c.addView(hs, cheio(dp(8)));

        // gestos: ela faz sozinha (quando dá vontade, ou quando escolhe na resposta); aqui dá para ver cada um
        c.addView(texto("Gestos (ela faz sozinha, pelo humor, e escolhe na fala; toque para ver)", 12, SUAVE), cheio(dp(10)));
        LinearLayout gs = new LinearLayout(this);
        String[][] gestosRosto = {{"Rir", "rir"}, {"Piscadinha", "piscadinha"}, {"Tímida", "timida"}, {"Surpresa", "surpresa"},
                {"Assentir", "assentir"}, {"Negar", "negar"}, {"Revirar os olhos", "revirar"}, {"Jogar o cabelo", "cabelo"}, {"Suspirar", "suspirar"}};
        for (String[] g : gestosRosto) {
            Button b = botao(g[0], false);
            b.setTextSize(13);
            b.setOnClickListener(v -> previaRosto.gesto(g[1]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            gs.addView(b, lp);
        }
        HorizontalScrollView hg = new HorizontalScrollView(this);
        hg.setHorizontalScrollBarEnabled(false);
        hg.addView(gs);
        c.addView(hg, cheio(dp(4)));

        // cor do cabelo
        c.addView(texto("Cabelo (ela também troca sozinha, ou diga \"muda seu cabelo para ruivo\")", 12, SUAVE), cheio(dp(10)));
        LinearLayout cores = new LinearLayout(this);
        String[][] opcoesCabelo = {{"Azul", "azul"}, {"Rosa", "rosa"}, {"Ruivo", "ruivo"}};
        java.util.List<Button> botoesCabelo = new java.util.ArrayList<>();
        for (String[] oc : opcoesCabelo) {
            Button b = botao(oc[0], oc[1].equals(com.josias.jarvis.cerebro.RostoSafira.variante()));
            b.setOnClickListener(v -> {
                com.josias.jarvis.cerebro.RostoSafira.setVariante(oc[1]);
                previaRosto.setVariante(oc[1]);
                for (Button o : botoesCabelo) estiloBotao(o, o == v);
            });
            botoesCabelo.add(b);
            LinearLayout.LayoutParams lpc = new LinearLayout.LayoutParams(-2, -2);
            lpc.rightMargin = dp(6);
            cores.addView(b, lpc);
        }
        c.addView(cores, cheio(dp(4)));

        montarCorpo(c);

        avisoRosto = texto("", 13, SUAVE);
        c.addView(avisoRosto, cheio(dp(8)));
        if (!previaRosto.temArte()) {  // sem a ilustração (não deveria acontecer): fica o desenho por código, que dá para ajustar
            falaRosto = texto("", 14, TEXTO);
            c.addView(falaRosto, cheio(dp(10)));
            editorRosto = new LinearLayout(this);
            editorRosto.setOrientation(LinearLayout.VERTICAL);
            c.addView(editorRosto, cheio(dp(6)));
            montarEditorRosto();
            mostrarFalaRosto();
        }

        ligado.setOnCheckedChangeListener((b, sim) -> {
            com.josias.jarvis.cerebro.RostoSafira.ligar(sim);
            avisoRosto.setTextColor(SUAVE);
            avisoRosto.setText(sim ? "Ligado: o rosto aparece no lugar da bolinha." : "Desligado: volta a bolinha.");
        });
    }

    // ------------------------------------------------------------------ corpo inteiro da Safira (roupas)
    private static final int PEDIR_ROUPA = 78;
    private CorpoView previaCorpo;
    private LinearLayout listaRoupas;
    private TextView avisoCorpo;

    private void montarCorpo(LinearLayout c) {
        TextView t = texto("Corpo inteiro", 14, TEXTO);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(t, cheio(dp(16)));
        c.addView(texto("Aparece ao tocar na bolinha (a bolha grande) e no topo do chat. Cada roupa é uma imagem sua, com um nome "
                + "para pedir por voz: \"põe o pijama\", \"troca de roupa\". Use PNG com fundo transparente; fundo liso (cinza ou "
                + "branco) eu recorto sozinho. O cabelo de cada imagem nova vira azul, rosa e ruivo aqui mesmo, para seguir a cor escolhida.", 12, SUAVE), cheio(dp(4)));
        previaCorpo = new CorpoView(this, 300);
        c.addView(previaCorpo, cheio(dp(8)));
        listaRoupas = new LinearLayout(this);
        listaRoupas.setOrientation(LinearLayout.VERTICAL);
        c.addView(listaRoupas, cheio(dp(6)));
        Button adicionar = botao("Adicionar roupa", true);
        adicionar.setOnClickListener(v -> {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
            try { startActivityForResult(it, PEDIR_ROUPA); }
            catch (RuntimeException e) { avisoCorpo.setTextColor(AMBAR); avisoCorpo.setText("Não achei a galeria neste celular."); }
        });
        c.addView(adicionar, new LinearLayout.LayoutParams(-2, -2));
        Switch noite = new Switch(this);
        noite.setText("Pijama à noite (22h às 6h), se tiver uma roupa com \"pijama\" no nome");
        noite.setTextColor(TEXTO);
        noite.setTextSize(14);
        noite.setChecked(com.josias.jarvis.cerebro.Roupas.pijamaANoite());
        noite.setOnCheckedChangeListener((b, sim) -> com.josias.jarvis.cerebro.Roupas.setPijamaANoite(sim));
        c.addView(noite, cheio(dp(8)));
        Switch junto = new Switch(this);
        junto.setText("A roupa da mesma cor do cabelo acompanha a troca (biquíni azul fica rosa com o cabelo rosa, vermelho com o ruivo). Vale para as próximas imagens");
        junto.setTextColor(TEXTO);
        junto.setTextSize(14);
        junto.setChecked(com.josias.jarvis.cerebro.Roupas.roupaComCabelo());
        junto.setOnCheckedChangeListener((b, sim) -> com.josias.jarvis.cerebro.Roupas.setRoupaComCabelo(sim));
        c.addView(junto, cheio(dp(8)));
        Button olhar = botao("Olhar as roupas de novo", false);
        olhar.setTextSize(13);
        olhar.setOnClickListener(v -> {
            if (!com.josias.jarvis.cerebro.VisaoTela.pronta()) {
                avisoCorpo.setTextColor(AMBAR);
                avisoCorpo.setText("Para ela olhar as imagens, preencha o cartão Visão da tela (a Luna não enxerga). Enquanto isso, toque no texto de cada roupa para escrever.");
                return;
            }
            avisoCorpo.setTextColor(SUAVE);
            avisoCorpo.setText("Ela está olhando as roupas…");
            new Thread(() -> {
                int n = com.josias.jarvis.cerebro.Roupas.completarDescricoes(true);
                ui.post(() -> { avisoCorpo.setTextColor(n > 0 ? VERDE : AMBAR);
                    avisoCorpo.setText(n > 0 ? "Pronto: ela olhou " + n + (n == 1 ? " roupa." : " roupas.") : "Ela não conseguiu olhar agora (veja o cartão Visão da tela).");
                    montarListaRoupas(); });
            }, "roupas-olhar").start();
        });
        c.addView(olhar, new LinearLayout.LayoutParams(-2, -2));
        avisoCorpo = texto("", 13, SUAVE);
        c.addView(avisoCorpo, cheio(dp(6)));
        montarListaRoupas();
    }

    private void montarListaRoupas() {
        if (listaRoupas == null) return;
        listaRoupas.removeAllViews();
        java.util.List<com.josias.jarvis.cerebro.Roupas.Roupa> l = com.josias.jarvis.cerebro.Roupas.lista();
        if (l.isEmpty()) {
            listaRoupas.addView(texto("Nenhuma roupa ainda. Toque em Adicionar roupa e escolha a imagem na galeria.", 13, SUAVE), cheio(0));
            return;
        }
        com.josias.jarvis.cerebro.Roupas.Roupa atual = com.josias.jarvis.cerebro.Roupas.atual();
        for (com.josias.jarvis.cerebro.Roupas.Roupa r : l) {
            LinearLayout linha = new LinearLayout(this);
            linha.setGravity(Gravity.CENTER_VERTICAL);
            boolean vestida = atual != null && atual.nome.equals(r.nome);
            TextView nome = texto((vestida ? "● " : "") + r.nome, 15, vestida ? CIAN : TEXTO);
            linha.addView(nome, new LinearLayout.LayoutParams(0, -2, 1));
            Button vestir = botao("Vestir", false); vestir.setTextSize(13);
            vestir.setOnClickListener(v -> { com.josias.jarvis.cerebro.Roupas.vestir(r.nome); previaCorpo.recarregar(); montarListaRoupas(); });
            Button renomear = botao("Renomear", false); renomear.setTextSize(13);
            renomear.setOnClickListener(v -> pedirNomeRoupa(r.nome, novo -> {
                String n = com.josias.jarvis.cerebro.Roupas.renomear(r.nome, novo);
                avisoCorpo.setTextColor(n != null ? VERDE : AMBAR);
                avisoCorpo.setText(n != null ? "Agora é \"" + n + "\"." : "Não deu para renomear.");
                montarListaRoupas();
            }));
            Button apagar = botao("Apagar", false); apagar.setTextSize(13);
            apagar.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                    .setMessage("Apagar a roupa \"" + r.nome + "\"?")
                    .setPositiveButton("Apagar", (d, w) -> { com.josias.jarvis.cerebro.Roupas.apagar(r.nome); previaCorpo.recarregar(); montarListaRoupas(); })
                    .setNegativeButton("Cancelar", null).show());
            for (Button b : new Button[]{vestir, renomear, apagar}) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
                lp.leftMargin = dp(4);
                linha.addView(b, lp);
            }
            listaRoupas.addView(linha, cheio(dp(4)));
            String desc = com.josias.jarvis.cerebro.Roupas.descricaoAgora(r);
            TextView td = texto(desc == null ? "Ela ainda está olhando essa roupa… (toque para escrever)" : "Ela vê: " + desc + " (toque para corrigir)", 12, SUAVE);
            td.setOnClickListener(v -> {
                EditText campo = new EditText(this);
                campo.setText(r.descricao == null ? "" : r.descricao);
                campo.setHint("ex.: vestido vermelho de alcinha e sandália");
                new android.app.AlertDialog.Builder(this)
                        .setTitle("O que ela está vestindo em \"" + r.nome + "\"")
                        .setView(campo)
                        .setPositiveButton("Salvar", (d, w) -> { com.josias.jarvis.cerebro.Roupas.setDescricao(r.nome, campo.getText().toString()); montarListaRoupas(); })
                        .setNegativeButton("Cancelar", null).show();
            });
            listaRoupas.addView(td, cheio(0));
        }
    }

    private void pedirNomeRoupa(String atual, java.util.function.Consumer<String> aoEscolher) {
        EditText campo = new EditText(this);
        campo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        campo.setHint("ex.: Praia, Dia a dia, Pijama");
        if (atual != null) campo.setText(atual);
        campo.setSelectAllOnFocus(true);
        new android.app.AlertDialog.Builder(this)
                .setTitle("Nome da roupa (para pedir por voz)")
                .setView(campo)
                .setPositiveButton("Salvar", (d, w) -> aoEscolher.accept(campo.getText().toString()))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    /** A imagem que ele escolheu: pede o nome, recorta o fundo liso (se não tiver transparência) e guarda. */
    private void receberRoupa(Uri uri) {
        String sugestao = null;
        try (android.database.Cursor cur = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) sugestao = cur.getString(0);
        } catch (RuntimeException e) { /* sem nome */ }
        if (sugestao != null) sugestao = sugestao.replaceFirst("\\.[A-Za-z0-9]{2,4}$", "").replace('_', ' ').replace('-', ' ').trim();
        if (sugestao != null && (sugestao.length() > 30 || sugestao.matches(".*\\d{4,}.*"))) sugestao = null;  // "IMG_20261230_1432": nome de câmera não serve
        LinearLayout campos = new LinearLayout(this);
        campos.setOrientation(LinearLayout.VERTICAL);
        campos.setPadding(dp(20), dp(8), dp(20), 0);
        EditText campoNome = new EditText(this);
        campoNome.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        campoNome.setHint("Nome, ex.: Praia, Festa, Pijama");
        if (sugestao != null) campoNome.setText(sugestao);
        EditText campoDesc = new EditText(this);
        campoDesc.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        campoDesc.setHint("O que ela está vestindo (opcional), ex.: biquíni rosa florido");
        campos.addView(campoNome);
        campos.addView(campoDesc);
        new android.app.AlertDialog.Builder(this)
                .setTitle("Roupa nova")
                .setMessage("O nome é para pedir por voz. A descrição é o que ela vai saber que está vestindo; vazia, eu tento descobrir pela imagem.")
                .setView(campos)
                .setPositiveButton("Salvar", (dlg, w) -> guardarRoupa(uri, campoNome.getText().toString(), campoDesc.getText().toString()))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void guardarRoupa(Uri uri, String nome, String descricao) {
        {
            avisoCorpo.setTextColor(SUAVE);
            avisoCorpo.setText("Preparando a roupa…");
            new Thread(() -> {
                String msg; boolean ok = false;
                try {
                    byte[] png = prepararRoupa(uri);
                    String n = png == null ? null : com.josias.jarvis.cerebro.Roupas.adicionar(nome, png, descricao);
                    ok = n != null;
                    msg = ok ? "Pronto: \"" + n + "\" guardada e vestida. Peça por voz: \"põe " + n.toLowerCase(java.util.Locale.ROOT) + "\"."
                             : "Não consegui ler essa imagem.";
                } catch (OutOfMemoryError | Exception e) { msg = "Não consegui guardar essa imagem (" + e.getClass().getSimpleName() + ")."; }
                String fm = msg; boolean fok = ok;
                ui.post(() -> {
                    avisoCorpo.setTextColor(fok ? VERDE : AMBAR);
                    avisoCorpo.setText(fm);
                    previaCorpo.recarregar();
                    montarListaRoupas();
                });
            }, "roupa-nova").start();
        }
    }

    /** Lê a imagem (até 1600 px de altura), tira o fundo liso e corta as sobras em volta. PNG pronto, ou null. */
    private byte[] prepararRoupa(Uri uri) throws java.io.IOException {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, o); }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= 1600) s *= 2;
        android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
        d.inSampleSize = s;
        d.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
        android.graphics.Bitmap b;
        try (InputStream in = getContentResolver().openInputStream(uri)) { b = android.graphics.BitmapFactory.decodeStream(in, null, d); }
        if (b == null) return null;
        float esc = Math.min(1f, 1600f / Math.max(b.getWidth(), b.getHeight()));
        if (esc < 1f) { android.graphics.Bitmap m = android.graphics.Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * esc), Math.round(b.getHeight() * esc), true); b.recycle(); b = m; }
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        com.josias.jarvis.cerebro.RecorteFundo.recortar(px, w, h);
        int[] caixa = com.josias.jarvis.cerebro.RecorteFundo.caixa(px, w, h);
        android.graphics.Bitmap saida = android.graphics.Bitmap.createBitmap(caixa[2] - caixa[0], caixa[3] - caixa[1], android.graphics.Bitmap.Config.ARGB_8888);
        saida.setPixels(px, caixa[1] * w + caixa[0], w, 0, 0, saida.getWidth(), saida.getHeight());
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        saida.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
        saida.recycle();
        return out.toByteArray();
    }

    private void estiloBotao(Button b, boolean principal) {
        b.setTextColor(principal ? FUNDO : CIAN);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(24));
        if (principal) g.setColor(CIAN); else { g.setColor(Color.TRANSPARENT); g.setStroke(dp(1), CIAN); }
        b.setBackground(g);
    }

    private void mostrarFalaRosto() {
        String f = rostoAtual.fala;
        falaRosto.setText(f == null || f.isEmpty() ? "" : "\u201C" + f + "\u201D (" + Identidade.nome() + ")");
        falaRosto.setVisibility(f == null || f.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void salvarRosto() {
        com.josias.jarvis.cerebro.RostoSafira.salvar(rostoAtual);
        previaRosto.setAparencia(rostoAtual);
        montarEditorRosto();
        mostrarFalaRosto();
    }

    private void perguntarRosto() {
        avisoRosto.setTextColor(SUAVE);
        avisoRosto.setText("Perguntando para " + Identidade.oNome() + " como ela se vê…");
        previaRosto.setEstado("pensando");
        new Thread(() -> {
            com.josias.jarvis.cerebro.RostoSafira.Resposta r = com.josias.jarvis.cerebro.RostoSafira.perguntar(null);
            ui.post(() -> {
                previaRosto.setEstado("espera");
                if (r.aparencia == null) {
                    avisoRosto.setTextColor(AMBAR);
                    avisoRosto.setText("Ela não respondeu agora (sem internet ou sem modelo). Tente de novo, ou ajuste à mão abaixo.");
                    return;
                }
                rostoAtual = r.aparencia;
                previaRosto.setAparencia(rostoAtual);
                previaRosto.reagir(2);
                montarEditorRosto();
                mostrarFalaRosto();
                avisoRosto.setTextColor(VERDE);
                avisoRosto.setText("Pronto: " + rostoAtual.descricao().replaceFirst("^[^:]*:\\s*", ""));
            });
        }, "rosto-pergunta").start();
    }

    /** Linhas de botões para ajustar à mão (o escolhido fica preenchido). */
    private void montarEditorRosto() {
        if (editorRosto == null) return;
        editorRosto.removeAllViews();
        com.josias.jarvis.cerebro.Aparencia a = rostoAtual;
        linhaCores("Cabelo", OP_CABELO, a.cabelo, cor -> { rostoAtual.cabelo = cor; salvarRosto(); });
        linhaCores("Pontas e mechas", OP_MECHAS, a.mechas, cor -> { rostoAtual.mechas = cor; salvarRosto(); });
        String[][] est = {{"Longo", "LONGO"}, {"Ondulado", "ONDULADO"}, {"Curto", "CURTO"}, {"Rabo de cavalo", "RABO"}, {"Maria-chiquinha", "CHIQUINHA"}};
        linhaTextos("Penteado", est, a.estilo.name(), v -> { rostoAtual.estilo = com.josias.jarvis.cerebro.Aparencia.Estilo.valueOf(v); salvarRosto(); });
        String[][] fr = {{"Franja reta", "RETA"}, {"De lado", "LADO"}};
        linhaTextos("Franja", fr, a.franja.name(), v -> { rostoAtual.franja = com.josias.jarvis.cerebro.Aparencia.Franja.valueOf(v); salvarRosto(); });
        linhaCores("Olhos", OP_OLHOS, a.olhos, cor -> { rostoAtual.olhos = cor; salvarRosto(); });
        linhaCores("Pele", OP_PELE, a.pele, cor -> { rostoAtual.pele = cor; salvarRosto(); });
        String[][] rp = {{"Moletom", "MOLETOM"}, {"Camiseta", "CAMISETA"}, {"Jaqueta", "JAQUETA"}};
        linhaTextos("Roupa", rp, a.tipoRoupa.name(), v -> { rostoAtual.tipoRoupa = com.josias.jarvis.cerebro.Aparencia.Roupa.valueOf(v); salvarRosto(); });
        linhaCores("Cor da roupa", OP_ROUPA, a.roupa, cor -> { rostoAtual.roupa = cor; salvarRosto(); });
        // acessórios: cada um liga e desliga
        editorRosto.addView(texto("Acessórios", 12, SUAVE), cheio(dp(10)));
        LinearLayout l = new LinearLayout(this);
        String[][] ac = {{"Fone no pescoço", com.josias.jarvis.cerebro.Aparencia.FONE}, {"Presilha de estrela", com.josias.jarvis.cerebro.Aparencia.ESTRELA},
                {"Laço", com.josias.jarvis.cerebro.Aparencia.LACO}, {"Óculos", com.josias.jarvis.cerebro.Aparencia.OCULOS}};
        for (String[] x : ac) {
            boolean tem = a.acessorios.contains(x[1]);
            Button b = botao(x[0], tem);
            b.setTextSize(13);
            b.setOnClickListener(v -> { if (!rostoAtual.acessorios.remove(x[1])) rostoAtual.acessorios.add(x[1]); salvarRosto(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            l.addView(b, lp);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(l);
        editorRosto.addView(hs, cheio(dp(4)));
    }

    private void linhaCores(String titulo, Object[][] ops, int atual, java.util.function.IntConsumer escolher) {
        editorRosto.addView(texto(titulo, 12, SUAVE), cheio(dp(10)));
        LinearLayout l = new LinearLayout(this);
        for (Object[] o : ops) {
            int cor = (Integer) o[1];
            Button b = botao((String) o[0], cor == atual);
            b.setTextSize(13);
            if (cor != 0) {  // bolinha com a cor
                GradientDrawable bola = new GradientDrawable();
                bola.setShape(GradientDrawable.OVAL);
                bola.setColor(cor);
                bola.setStroke(dp(1), 0x66FFFFFF);
                bola.setSize(dp(14), dp(14));
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(bola, null, null, null);
                b.setCompoundDrawablePadding(dp(6));
            }
            b.setOnClickListener(v -> escolher.accept(cor));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            l.addView(b, lp);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(l);
        editorRosto.addView(hs, cheio(dp(4)));
    }

    private void linhaTextos(String titulo, String[][] ops, String atual, java.util.function.Consumer<String> escolher) {
        editorRosto.addView(texto(titulo, 12, SUAVE), cheio(dp(10)));
        LinearLayout l = new LinearLayout(this);
        for (String[] o : ops) {
            Button b = botao(o[0], o[1].equals(atual));
            b.setTextSize(13);
            b.setOnClickListener(v -> escolher.accept(o[1]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            l.addView(b, lp);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(l);
        editorRosto.addView(hs, cheio(dp(4)));
    }

    /** Cartão para onde rolar depois de refazer a tela (trocar entre a Safira e o Jarvis original). */
    private static String irDepois;

    // ------------------------------------------------------------------ guia de configuração (o que falta, num lugar só)
    private static final String GUIA_TITULO = "Guia de configuração";
    private TextView guiaResumo;
    private LinearLayout guiaLista;
    private Button guiaMostrarProntos;
    private boolean guiaVerProntos = false;
    private String guiaAssinatura = "";
    /** Início automático do HyperOS: null = não dá para conferir (lido no onResume, não a cada segundo). */
    private Boolean inicioAutomatico;

    private void montarGuia(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, GUIA_TITULO);
        guiaResumo = texto("", 17, TEXTO);
        guiaResumo.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(guiaResumo, cheio(dp(6)));
        c.addView(texto("Toque num item para ir direto até onde ele se resolve. Nada secreto aparece aqui: "
                + "só se a chave, o token e o PIN estão guardados ou não.", 12, SUAVE), cheio(dp(4)));
        guiaLista = new LinearLayout(this);
        guiaLista.setOrientation(LinearLayout.VERTICAL);
        c.addView(guiaLista, cheio(dp(6)));
        guiaMostrarProntos = botao("", false);
        guiaMostrarProntos.setOnClickListener(v -> { guiaVerProntos = !guiaVerProntos; guiaAssinatura = ""; mostrarGuia(JarvisService.instancia); });
        c.addView(guiaMostrarProntos, cheio(dp(12)));
    }

    /** Lê o estado do celular (só sim/não; nunca a chave, o token ou o PIN). */
    private com.josias.jarvis.cerebro.Guia.Estado estadoGuia(JarvisService s) {
        com.josias.jarvis.cerebro.Guia.Estado e = new com.josias.jarvis.cerebro.Guia.Estado();
        e.ligado = s != null;
        e.microfone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        e.sobrepor = Settings.canDrawOverlays(this);
        e.acessibilidade = JarvisAcessibilidade.instancia != null;
        e.bateria = ((android.os.PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
        e.notificacoes = ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE)).areNotificationsEnabled();
        String ouvinte = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        e.leitor = ouvinte != null && ouvinte.contains(getPackageName());
        e.uso = temAcessoAoUso();
        e.arquivos = android.os.Environment.isExternalStorageManager();
        e.xiaomi = ehXiaomi();
        e.inicioAutomatico = inicioAutomatico;
        e.usoApi = api.getString("uso", "local");
        e.provedor = api.getString("nome", "");
        e.temUrl = !api.getString("url", "").trim().isEmpty();
        e.temChave = !com.josias.jarvis.cerebro.Segredo.abrir(api.getString("chave", "")).trim().isEmpty();
        String como = api.getString("como_chave", "").trim().toLowerCase(java.util.Locale.ROOT);
        e.semChavePorEscolha = como.equals("nenhum") || como.equals("nenhuma") || como.equals("none") || como.equals("-");
        com.josias.jarvis.cerebro.ModeloLocal.Modelo ml = com.josias.jarvis.cerebro.ModeloLocal.escolhido(this);
        e.modeloCelular = ml != null && com.josias.jarvis.cerebro.ModeloLocal.baixado(ml) && com.josias.jarvis.cerebro.ModeloLocal.ligado(this)
                && com.josias.jarvis.cerebro.ModeloLocal.temServidor(this);
        e.modeloCelularRotulo = ml == null ? "" : ml.rotulo.replaceAll("\\s*\\(.*\\)", "");
        e.safira = Identidade.safira();
        e.gravouSafira = s != null ? s.temGravacaoChamada() : new java.io.File(getFilesDir(), "jarvis_modelos.bin").length() > 0;
        e.pareado = com.josias.jarvis.adb.DepuracaoSemFio.pareado(this);
        e.conectadoAdb = com.josias.jarvis.adb.DepuracaoSemFio.conectado();
        e.shizuku = com.josias.jarvis.adb.ShizukuReserva.pronto();
        e.temToken = Atualizacao.temToken(this);
        e.temPin = com.josias.jarvis.cerebro.Desbloqueio.temPin();
        e.temVozDono = com.josias.jarvis.cerebro.Desbloqueio.temVoz() || !com.josias.jarvis.cerebro.Desbloqueio.exigeVoz();  // voz só falta se exigida
        e.pinFalhou = com.josias.jarvis.cerebro.Desbloqueio.pinFalhou();
        e.codigoVoz = com.josias.jarvis.cerebro.CodigoVoz.ativo();
        if (android.os.Build.VERSION.SDK_INT >= 31) e.alarmeExato = ((android.app.AlarmManager) getSystemService(ALARM_SERVICE)).canScheduleExactAlarms();
        if (android.os.Build.VERSION.SDK_INT >= 34) e.telaCheia = ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE)).canUseFullScreenIntent();
        return e;
    }

    private void mostrarGuia(JarvisService s) {
        if (guiaResumo == null) return;
        java.util.List<com.josias.jarvis.cerebro.Guia.Item> itens;
        try {
            itens = com.josias.jarvis.cerebro.Guia.itens(estadoGuia(s));
        } catch (RuntimeException ex) {   // o guia nunca derruba a tela
            guiaResumo.setText("Não consegui ler o estado agora.");
            guiaResumo.setTextColor(AMBAR);
            return;
        }
        String ass = com.josias.jarvis.cerebro.Guia.assinatura(itens) + guiaVerProntos;
        if (ass.equals(guiaAssinatura)) return;   // nada mudou: não refaz a lista (evita piscar)
        guiaAssinatura = ass;

        int fe = com.josias.jarvis.cerebro.Guia.faltando(itens, com.josias.jarvis.cerebro.Guia.Nivel.ESSENCIAL);
        int fr = com.josias.jarvis.cerebro.Guia.faltando(itens, com.josias.jarvis.cerebro.Guia.Nivel.RECOMENDADO);
        guiaResumo.setText(com.josias.jarvis.cerebro.Guia.resumo(itens));
        guiaResumo.setTextColor(fe > 0 ? AMBAR : fr > 0 ? CIAN : VERDE);

        guiaLista.removeAllViews();
        int prontos = 0;
        com.josias.jarvis.cerebro.Guia.Nivel grupo = null;
        for (com.josias.jarvis.cerebro.Guia.Item i : itens) {
            boolean pronto = Boolean.TRUE.equals(i.ok);
            if (pronto) prontos++;
            if (pronto && !guiaVerProntos) continue;
            if (i.nivel != grupo) {
                grupo = i.nivel;
                String nome = grupo == com.josias.jarvis.cerebro.Guia.Nivel.ESSENCIAL ? "Essencial"
                        : grupo == com.josias.jarvis.cerebro.Guia.Nivel.RECOMENDADO ? "Recomendado" : "Opcional";
                TextView g = texto(nome, 12, SUAVE);
                g.setTypeface(Typeface.DEFAULT_BOLD);
                g.setAllCaps(true);
                guiaLista.addView(g, cheio(dp(12)));
            }
            guiaLista.addView(linhaGuia(i), cheio(dp(8)));
        }
        if (guiaLista.getChildCount() == 0) guiaLista.addView(texto("Nada faltando.", 14, VERDE), cheio(dp(8)));
        guiaMostrarProntos.setText(guiaVerProntos ? "Esconder o que já está pronto" : "Mostrar o que já está pronto (" + prontos + ")");
        guiaMostrarProntos.setVisibility(prontos > 0 ? View.VISIBLE : View.GONE);
    }

    private View linhaGuia(com.josias.jarvis.cerebro.Guia.Item i) {
        LinearLayout linha = new LinearLayout(this);
        linha.setOrientation(LinearLayout.HORIZONTAL);
        linha.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        int cor = i.ok == null ? AMBAR : i.ok ? VERDE : i.nivel == com.josias.jarvis.cerebro.Guia.Nivel.ESSENCIAL ? VERMELHO : AMBAR;
        TextView t = texto(i.marca() + "  " + i.titulo, 15, cor);
        textos.addView(t);
        textos.addView(texto(i.detalhe, 12, SUAVE));
        linha.addView(textos, new LinearLayout.LayoutParams(0, -2, 1));
        if (!Boolean.TRUE.equals(i.ok)) {
            Button b = botao(i.botao, false);
            b.setTextSize(13);
            b.setMinHeight(0);
            b.setMinimumHeight(0);
            b.setPadding(dp(14), dp(4), dp(14), dp(4));
            b.setOnClickListener(v -> executarGuia(i.id));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = dp(8);
            linha.addView(b, lp);
        }
        linha.setOnClickListener(v -> executarGuia(i.id));
        return linha;
    }

    /** Leva até o lugar certo de cada item: a tela do sistema ou o cartão desta tela. */
    private void executarGuia(String id) {
        switch (id) {
            case com.josias.jarvis.cerebro.Guia.MICROFONE: pedirPermissaoGuia(Manifest.permission.RECORD_AUDIO); break;
            case com.josias.jarvis.cerebro.Guia.SOBREPOR:
                abrirTela(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))); break;
            case com.josias.jarvis.cerebro.Guia.ACESSIBILIDADE: abrirTela(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); break;
            case com.josias.jarvis.cerebro.Guia.BATERIA: pedirSemRestricaoDeBateria(); break;
            case com.josias.jarvis.cerebro.Guia.INICIO_AUTOMATICO: abrirInicioAutomatico(); break;
            case com.josias.jarvis.cerebro.Guia.LIGADO: irPara("Ativação"); break;
            case com.josias.jarvis.cerebro.Guia.SAFIRA: irPara(JarvisService.instancia == null ? "Ativação" : "Chamar " + Identidade.oNome()); break;
            case com.josias.jarvis.cerebro.Guia.CEREBRO: irPara("Cérebro da conversa"); break;
            case com.josias.jarvis.cerebro.Guia.NOTIFICACOES:
                if (android.os.Build.VERSION.SDK_INT >= 33 && !jaPediu(Manifest.permission.POST_NOTIFICATIONS)) pedirPermissaoGuia(Manifest.permission.POST_NOTIFICATIONS);
                else abrirTela(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                break;
            case com.josias.jarvis.cerebro.Guia.ALARME_EXATO:
                if (android.os.Build.VERSION.SDK_INT >= 31)
                    abrirTela(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
                break;
            case com.josias.jarvis.cerebro.Guia.TELA_CHEIA:
                if (android.os.Build.VERSION.SDK_INT >= 34)
                    abrirTela(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName())));
                break;
            case com.josias.jarvis.cerebro.Guia.LEITOR: abrirTela(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); break;
            case com.josias.jarvis.cerebro.Guia.USO: abrirTela(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); break;
            case com.josias.jarvis.cerebro.Guia.DEPURACAO: irPara("Depuração sem fio"); break;
            case com.josias.jarvis.cerebro.Guia.TOKEN: irPara("Atualizar o Jarvis"); break;
            case com.josias.jarvis.cerebro.Guia.ARQUIVOS: pedirAcessoAosArquivos(); break;
            case com.josias.jarvis.cerebro.Guia.DESBLOQUEIO: irPara("Desbloqueio por voz"); break;
            case com.josias.jarvis.cerebro.Guia.CODIGO: irPara("Código de voz"); break;
            case com.josias.jarvis.cerebro.Guia.QUEM: irPara("Personalidade"); break;
            default: break;
        }
    }

    /** Rola até o cartão e pisca a borda dele por um instante. */
    private void irPara(String titulo) {
        LinearLayout c = cartoes.get(titulo);
        if (c == null || rolagem == null) return;
        rolagem.smoothScrollTo(0, Math.max(0, c.getTop() - dp(8)));
        android.graphics.drawable.Drawable fundo = c.getBackground();
        if (fundo instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable) fundo;
            g.setStroke(dp(2), CIAN);
            ui.postDelayed(() -> g.setStroke(0, Color.TRANSPARENT), 1600);
        }
    }

    private void abrirTela(Intent it) {
        try {
            startActivity(it);
        } catch (RuntimeException e) {   // tela que este Android não tem: cai nos ajustes do app
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
            catch (RuntimeException e2) { android.widget.Toast.makeText(this, "Não consegui abrir essa tela.", android.widget.Toast.LENGTH_SHORT).show(); }
        }
    }

    private boolean jaPediu(String permissao) { return getSharedPreferences("guia", MODE_PRIVATE).getBoolean("pediu_" + permissao, false); }

    /** Pede a permissão; se o Android já não mostra mais o pedido (recusada de vez), abre os ajustes do app. */
    private void pedirPermissaoGuia(String permissao) {
        if (jaPediu(permissao) && !shouldShowRequestPermissionRationale(permissao)) {
            android.widget.Toast.makeText(this, "Libere em Permissões, nos ajustes do app.", android.widget.Toast.LENGTH_LONG).show();
            abrirTela(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            return;
        }
        getSharedPreferences("guia", MODE_PRIVATE).edit().putBoolean("pediu_" + permissao, true).apply();
        requestPermissions(new String[]{permissao}, 11);
    }

    private static boolean ehXiaomi() {
        String m = (android.os.Build.MANUFACTURER + " " + android.os.Build.BRAND).toLowerCase(java.util.Locale.ROOT);
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco");
    }

    /** HyperOS/MIUI guarda o "início automático" na operação 10008 do AppOps. É escondida: se o sistema não deixar ler,
     *  devolve null e o guia diz que não dá para conferir (nunca chuta). */
    private Boolean lerInicioAutomatico() {
        if (!ehXiaomi()) return null;
        try {
            android.app.AppOpsManager ops = (android.app.AppOpsManager) getSystemService(APP_OPS_SERVICE);
            java.lang.reflect.Method m = android.app.AppOpsManager.class.getMethod("checkOpNoThrow", int.class, int.class, String.class);
            Object r = m.invoke(ops, 10008, android.os.Process.myUid(), getPackageName());
            return r instanceof Integer ? (Integer) r == android.app.AppOpsManager.MODE_ALLOWED : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ atualizar o Jarvis pela Release
    private TextView estadoAtualizacao;
    private EditText campoToken;
    private Button botaoInstalar, botaoVerificar;
    private Switch sozinho;
    private boolean verificando;

    private void montarAtualizacao(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, "Atualizar o Jarvis");
        c.addView(texto("O Jarvis olha a Release \"" + com.josias.jarvis.cerebro.Atualizador.TAG_RELEASE + "\" do GitHub a cada 6 h "
                + "(ou quando você pede: \"" + Identidade.nome() + ", atualiza\"). Achando versão nova, só avisa: instala quando você toca em Instalar.", 13, SUAVE), cheio(dp(6)));
        estadoAtualizacao = texto("", 14, TEXTO);
        c.addView(estadoAtualizacao, cheio(dp(10)));
        botaoInstalar = botao("Instalar", true);
        botaoInstalar.setVisibility(View.GONE);
        botaoInstalar.setOnClickListener(v -> {
            com.josias.jarvis.cerebro.Atualizador.Release r = Atualizacao.achada();
            if (r == null) return;
            if (!Atualizacao.instalar(this, r)) android.widget.Toast.makeText(this, "Já estou instalando.", android.widget.Toast.LENGTH_SHORT).show();
            mostrarAtualizacao();
        });
        c.addView(botaoInstalar, cheio(dp(10)));
        botaoVerificar = botao("Verificar agora", false);
        botaoVerificar.setOnClickListener(v -> verificarAtualizacao());
        c.addView(botaoVerificar, cheio(dp(8)));
        sozinho = new Switch(this);
        sozinho.setText("Verificar sozinho a cada 6 h");
        sozinho.setTextColor(TEXTO);
        sozinho.setTextSize(15);
        sozinho.setChecked(Atualizacao.sozinho(this));
        sozinho.setOnCheckedChangeListener((v, marcado) -> Atualizacao.definirSozinho(this, marcado));
        c.addView(sozinho, cheio(dp(10)));
        campoToken = campo(c, "Token do GitHub (só leitura, só do repositório jarvis)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout linha = new LinearLayout(this);
        linha.setOrientation(LinearLayout.HORIZONTAL);
        Button salvar = botao("Salvar token", false), apagar = botao("Apagar token", false);
        salvar.setOnClickListener(v -> {
            String t = campoToken.getText().toString().trim();
            if (!com.josias.jarvis.cerebro.Atualizador.tokenParece(t)) {
                android.widget.Toast.makeText(this, "Isso não parece um token do GitHub (começa com github_pat_).", android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            try {
                Atualizacao.guardarToken(this, t);
                campoToken.setText("");
                android.widget.Toast.makeText(this, "Token guardado (cifrado neste celular).", android.widget.Toast.LENGTH_SHORT).show();
                verificarAtualizacao();
            } catch (Exception e) {
                android.widget.Toast.makeText(this, "Não consegui guardar: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
            }
        });
        apagar.setOnClickListener(v -> { Atualizacao.apagarToken(this); mostrarAtualizacao(); });
        LinearLayout.LayoutParams metade = new LinearLayout.LayoutParams(0, -2, 1);
        metade.rightMargin = dp(6);
        linha.addView(salvar, metade);
        linha.addView(apagar, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(linha, cheio(dp(8)));
        c.addView(texto("Para criar o token: github.com > Settings > Developer settings > Fine-grained tokens > Generate new token. "
                + "Repository access: Only select repositories > jarvis. Permissions > Contents: Read-only. Copie e cole aqui. "
                + "Ele fica só neste celular, cifrado; para cancelar, apague aqui e revogue no GitHub.", 12, SUAVE), cheio(dp(10)));
    }

    private void verificarAtualizacao() {
        if (verificando) return;
        if (!Atualizacao.temToken(this)) { mostrarAtualizacao(); return; }
        verificando = true;
        mostrarAtualizacao();
        new Thread(() -> {
            try { Atualizacao.verificar(this); } catch (java.io.IOException e) { /* a situação já diz o erro */ }
            verificando = false;
            ui.post(this::mostrarAtualizacao);
        }, "verifica-atualizacao").start();
    }

    private void mostrarAtualizacao() {
        if (estadoAtualizacao == null) return;
        com.josias.jarvis.cerebro.Atualizador.Versao v = Atualizacao.instalada(this);
        StringBuilder b = new StringBuilder("Instalada: commit ").append(v.curto());
        if (v.compiladaMs > 0) b.append(", de ").append(new java.text.SimpleDateFormat("dd/MM HH:mm", new java.util.Locale("pt", "BR")).format(new java.util.Date(v.compiladaMs)));
        b.append('.');
        if (!Atualizacao.temToken(this)) b.append("\nFalta o token do GitHub (abaixo).");
        else {
            long em = Atualizacao.p(this).getLong("verificado_em", 0);
            if (em > 0) b.append("\nÚltima verificação: ").append(android.text.format.DateUtils.getRelativeTimeSpanString(em));
            if (verificando) b.append("\nVerificando…");
            String s = Atualizacao.situacao();
            if (!s.isEmpty()) b.append('\n').append(s);
        }
        estadoAtualizacao.setText(b.toString());
        com.josias.jarvis.cerebro.Atualizador.Release r = Atualizacao.achada();
        boolean mostrar = r != null && !Atualizacao.instalando();
        botaoInstalar.setVisibility(mostrar ? View.VISIBLE : View.GONE);
        if (r != null) botaoInstalar.setText("Instalar " + r.descricao());
        botaoVerificar.setEnabled(!verificando && !Atualizacao.instalando());
    }

    // ------------------------------------------------------------------ modelo do celular (llama-server que vem no APK)
    private TextView estadoModelo;
    private Switch modeloLigado;
    private boolean atualizandoModelo = false, confirmouDados = false;
    private long modeloChecadoEm = 0;

    private void montarModeloLocal(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, "Modelo do celular");
        c.addView(texto("Reserva que responde sem internet (quando a API falha ou no modo \"Só o modelo do celular\"). "
                + "Roda dentro do app, sem Termux. Ocupa memória enquanto está ligado; baixe um só.", 13, SUAVE), cheio(dp(6)));
        estadoModelo = texto("", 14, TEXTO);
        c.addView(estadoModelo, cheio(dp(10)));
        for (com.josias.jarvis.cerebro.ModeloLocal.Modelo m : com.josias.jarvis.cerebro.ModeloLocal.MODELOS) {
            Button b = botao("Baixar " + m.rotulo + (m.bytes > 0 ? ", " + m.tamanho() : ""), false);
            b.setOnClickListener(v -> baixarModelo(m));
            c.addView(b, cheio(dp(8)));
        }
        modeloLigado = new Switch(this);
        modeloLigado.setText("Ligado");
        modeloLigado.setTextColor(TEXTO);
        modeloLigado.setTextSize(15);
        modeloLigado.setOnCheckedChangeListener((v, marcado) -> {
            if (atualizandoModelo) return;
            new Thread(() -> { com.josias.jarvis.cerebro.ModeloLocal.definirLigado(this, marcado); ui.post(this::mostrarModeloLocal); }, "modelo-ligado").start();
        });
        c.addView(modeloLigado, cheio(dp(10)));
        Button apagar = botao("Apagar o modelo baixado", false);
        apagar.setOnClickListener(v -> new Thread(() -> { com.josias.jarvis.cerebro.ModeloLocal.apagar(this); ui.post(this::mostrarModeloLocal); }, "modelo-apaga").start());
        c.addView(apagar, cheio(dp(8)));
    }

    private void baixarModelo(com.josias.jarvis.cerebro.ModeloLocal.Modelo m) {
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm != null && cm.isActiveNetworkMetered() && !confirmouDados) {
            confirmouDados = true;
            android.widget.Toast.makeText(this, "Você está nos dados móveis e o modelo tem " + m.tamanho() + ". Toque de novo para baixar mesmo assim.",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        boolean comecou = com.josias.jarvis.cerebro.ModeloLocal.baixarEmSegundoPlano(this, m, erro -> ui.post(() -> {
            android.widget.Toast.makeText(this, erro == null ? "Modelo " + m.rotulo + " baixado e ligado." : "Não baixei: " + erro,
                    android.widget.Toast.LENGTH_LONG).show();
            mostrarModeloLocal();
        }));
        if (!comecou) android.widget.Toast.makeText(this, "Já estou baixando.", android.widget.Toast.LENGTH_SHORT).show();
        mostrarModeloLocal();
    }

    private void mostrarModeloLocal() {
        if (estadoModelo == null) return;
        long agora = SystemClock.elapsedRealtime();
        if (com.josias.jarvis.cerebro.ModeloLocal.rodando() && agora - modeloChecadoEm > 5000) {  // /health fora da thread da tela
            modeloChecadoEm = agora;
            new Thread(com.josias.jarvis.cerebro.LlmLocal::disponivel, "modelo-health").start();
        }
        estadoModelo.setText(com.josias.jarvis.cerebro.ModeloLocal.situacao(this));
        com.josias.jarvis.cerebro.ModeloLocal.Modelo m = com.josias.jarvis.cerebro.ModeloLocal.escolhido(this);
        boolean baixado = m != null && com.josias.jarvis.cerebro.ModeloLocal.baixado(m);
        modeloLigado.setEnabled(baixado && !com.josias.jarvis.cerebro.ModeloLocal.baixando());
        atualizandoModelo = true;
        modeloLigado.setChecked(baixado && com.josias.jarvis.cerebro.ModeloLocal.ligado(this));
        atualizandoModelo = false;
    }

    // ------------------------------------------------------------------ poses da Safira (gerador de imagem no celular)
    private TextView estadoGerador;
    private Button baixarGerador, criarPose, pararPose, apagarGerador;
    private Button[] botoesForca;
    private boolean confirmouDadosGerador = false;

    private void montarGerador(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, "Poses da Safira");
        c.addView(texto("Ela desenha imagens novas dela mesma aqui no celular, sem internet: quando você pede (\"faz uma pose "
                + "sentada\") ou quando ela quer. Cada uma sai da imagem dela que está na tela e entra nas roupas. "
                + "Demora alguns minutos e esquenta o celular enquanto desenha.", 13, SUAVE), cheio(dp(6)));
        estadoGerador = texto("", 14, TEXTO);
        c.addView(estadoGerador, cheio(dp(10)));
        baixarGerador = botao("Baixar o gerador, " + com.josias.jarvis.cerebro.GeradorImagem.tamanho(), true);
        baixarGerador.setOnClickListener(v -> baixarGerador());
        c.addView(baixarGerador, cheio(dp(10)));
        c.addView(texto("Quanto a imagem pode mudar (pouco fica mais igual a ela; bastante muda a pose de verdade):", 13, SUAVE), cheio(dp(10)));
        LinearLayout niveis = new LinearLayout(this);
        niveis.setOrientation(LinearLayout.HORIZONTAL);
        botoesForca = new Button[com.josias.jarvis.cerebro.GeradorImagem.FORCAS.length];
        for (int i = 0; i < botoesForca.length; i++) {
            final int n = i;
            Button b = botao(com.josias.jarvis.cerebro.GeradorImagem.NOMES_FORCA[i], false);
            b.setOnClickListener(v -> { com.josias.jarvis.cerebro.GeradorImagem.setForca(this, n); mostrarGerador(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = dp(6);
            niveis.addView(b, lp);
            botoesForca[i] = b;
        }
        c.addView(niveis, cheio(dp(6)));
        criarPose = botao("Pedir uma pose agora", false);
        criarPose.setOnClickListener(v -> pedirPose());
        c.addView(criarPose, cheio(dp(8)));
        pararPose = botao("Parar o desenho", false);
        pararPose.setOnClickListener(v -> { com.josias.jarvis.cerebro.GeradorImagem.parar(); mostrarGerador(); });
        c.addView(pararPose, cheio(dp(8)));
        apagarGerador = botao("Apagar o gerador baixado", false);
        apagarGerador.setOnClickListener(v -> new Thread(() -> { com.josias.jarvis.cerebro.GeradorImagem.apagar(); ui.post(this::mostrarGerador); }, "gerador-apaga").start());
        c.addView(apagarGerador, cheio(dp(8)));
    }

    private void baixarGerador() {
        long precisa = com.josias.jarvis.cerebro.GeradorImagem.bytesTotal() + 300_000_000L;
        long livre = com.josias.jarvis.cerebro.GeradorImagem.livre();
        if (livre > 0 && livre < precisa) {
            android.widget.Toast.makeText(this, "Falta espaço: precisa de " + (precisa / 1_000_000) + " MB livres e tem " + (livre / 1_000_000) + " MB.",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm != null && cm.isActiveNetworkMetered() && !confirmouDadosGerador) {
            confirmouDadosGerador = true;
            android.widget.Toast.makeText(this, "Você está nos dados móveis e o gerador tem " + com.josias.jarvis.cerebro.GeradorImagem.tamanho()
                    + ". Toque de novo para baixar mesmo assim.", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        boolean comecou = com.josias.jarvis.cerebro.GeradorImagem.baixarEmSegundoPlano(this, erro -> ui.post(() -> {
            android.widget.Toast.makeText(this, erro == null ? "Gerador baixado. Agora ela pode desenhar poses." : "Não baixei: " + erro,
                    android.widget.Toast.LENGTH_LONG).show();
            mostrarGerador();
        }));
        if (!comecou) android.widget.Toast.makeText(this, "Já estou baixando.", android.widget.Toast.LENGTH_SHORT).show();
        mostrarGerador();
    }

    /** A descrição vai do jeito que ele escrever (o modelo entende melhor em inglês, mas aceita o que vier). */
    private void pedirPose() {
        EditText e = new EditText(this);
        e.setSingleLine(false);
        e.setMinLines(2);
        e.setHint("Ex.: sitting on the bed, pajamas, smiling");
        new android.app.AlertDialog.Builder(this)
                .setTitle("Pose nova")
                .setView(e)
                .setPositiveButton("Desenhar", (d, w) -> {
                    String t = e.getText().toString().trim();
                    if (t.isEmpty()) return;
                    boolean ok = com.josias.jarvis.cerebro.GeradorImagem.pedir(this, "Pose nova", t, false);
                    android.widget.Toast.makeText(this, ok ? "Ela começou a desenhar. Avisa na notificação quando terminar."
                            : "Não deu para começar agora (fila cheia ou gerador não baixado).", android.widget.Toast.LENGTH_LONG).show();
                    mostrarGerador();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void mostrarGerador() {
        if (estadoGerador == null) return;
        estadoGerador.setText(com.josias.jarvis.cerebro.GeradorImagem.situacao(this));
        boolean bin = com.josias.jarvis.cerebro.GeradorImagem.temBinario(this);
        boolean baixado = com.josias.jarvis.cerebro.GeradorImagem.baixado();
        boolean baixando = com.josias.jarvis.cerebro.GeradorImagem.baixando();
        boolean gerando = com.josias.jarvis.cerebro.GeradorImagem.gerando();
        baixarGerador.setVisibility(bin && !baixado ? View.VISIBLE : View.GONE);
        baixarGerador.setEnabled(!baixando);
        criarPose.setVisibility(bin && baixado ? View.VISIBLE : View.GONE);
        pararPose.setVisibility(gerando ? View.VISIBLE : View.GONE);
        apagarGerador.setVisibility(baixado && !gerando ? View.VISIBLE : View.GONE);
        int f = com.josias.jarvis.cerebro.GeradorImagem.forca(this);
        for (int i = 0; i < botoesForca.length; i++) estiloBotao(botoesForca[i], i == f);
    }

    // ------------------------------------------------------------------ depuração sem fio (shell sem Shizuku)
    private TextView estadoAdb;

    private void montarDepuracao(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, "Depuração sem fio");
        c.addView(texto("Dá ao Jarvis o mesmo poder do Shizuku (permissões, religar a acessibilidade, Wi-Fi com a tela "
                + "bloqueada) usando a depuração sem fio do próprio Android, sem o Shizuku fechar sozinho.", 13, SUAVE), cheio(dp(6)));
        estadoAdb = texto("", 14, TEXTO);
        c.addView(estadoAdb, cheio(dp(10)));
        Button parear = botao("Parear (uma vez só)", false);
        parear.setOnClickListener(v -> PareamentoSemFio.iniciar(this));
        c.addView(parear, cheio(dp(10)));
        c.addView(texto("Nas opções do desenvolvedor: ligue \"Depuração sem fio\" (marque \"Sempre permitir nesta rede\") e toque "
                + "em \"Parear dispositivo com código de pareamento\". Deixe o código na tela: o Jarvis lê sozinho "
                + "(sem a acessibilidade, responda a notificação com o código).", 13, SUAVE), cheio(dp(6)));
        Button conectar = botao("Conectar agora", false);
        conectar.setOnClickListener(v -> com.josias.jarvis.adb.DepuracaoSemFio.restaurar(this, () -> ui.post(() ->
                android.widget.Toast.makeText(this, com.josias.jarvis.adb.DepuracaoSemFio.conectado()
                        ? "Conectado." : "Não conectou agora. Veja o estado acima.", android.widget.Toast.LENGTH_SHORT).show())));
        c.addView(conectar, cheio(dp(8)));
        Button shizuku = botao("Usar o Shizuku como reserva", false);
        shizuku.setOnClickListener(v -> {
            boolean ok = com.josias.jarvis.adb.ShizukuReserva.pedirPermissao(9);
            String msg = ok ? "O Shizuku já está liberado como reserva."
                    : com.josias.jarvis.adb.ShizukuReserva.rodando() ? "Aceite o pedido do Shizuku." : "Abra o Shizuku e inicie ele primeiro.";
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
        });
        c.addView(shizuku, cheio(dp(8)));
        c.addView(texto("Limites do Android: só funciona no Wi-Fi; as opções do desenvolvedor precisam ficar ligadas; numa rede "
                + "nova o Android pergunta se permite. Depois de reiniciar, o Jarvis religa a depuração sozinho quando o Wi-Fi conectar.", 12, SUAVE), cheio(dp(10)));
    }

    private void mostrarDepuracao() {
        if (estadoAdb == null) return;
        String e = com.josias.jarvis.adb.DepuracaoSemFio.estado(this);
        String pa = PareamentoSemFio.situacao();
        estadoAdb.setText(pa.isEmpty() || (!PareamentoSemFio.rodando() && com.josias.jarvis.adb.DepuracaoSemFio.pareado(this) && pa.startsWith("Pronto")) ? e : e + "\nPareamento: " + pa);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent dados) {
        super.onActivityResult(req, res, dados);
        if (req == PEDIR_ROUPA) { if (res == RESULT_OK && dados != null && dados.getData() != null) receberRoupa(dados.getData()); return; }
        if (req != 77 || res != RESULT_OK || dados == null || dados.getData() == null) return;
        String msg;
        try (InputStream in = getContentResolver().openInputStream(dados.getData())) {
            int n = com.josias.jarvis.cerebro.Armazem.importarZip(in);
            msg = n + " arquivo(s) importado(s).";
        } catch (Exception e) { msg = "Falha ao importar: " + e.getMessage(); }
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show();
    }

    /** Volta ao chat. Se a configuração abriu sozinha (notificação "toque para ligar", atualização), o chat não está
     *  embaixo dela: abre o chat em vez de sair do app. */
    private void voltarAoChat() {
        if (isTaskRoot()) startActivity(new Intent(this, ChatActivity.class));
        finish();
    }

    @Override
    public void onBackPressed() { voltarAoChat(); }

    @Override
    protected void onNewIntent(Intent it) {
        super.onNewIntent(it);
        if (it != null && it.getBooleanExtra("ligar", false)) ui.post(this::ligar);
        if (it != null && it.getBooleanExtra("atualizar", false)) ui.post(this::verificarAtualizacao);
    }

    @Override
    protected void onResume() {
        super.onResume();
        inicioAutomatico = lerInicioAutomatico();   // volta da tela do HyperOS: confere de novo
        guiaAssinatura = "";
        mostrarDesbloqueio();
        mostrarOrdens();
        mostrarAutoanalise();
        if (mostrarMemorias != null) mostrarMemorias.run();  // pode ter mudado por voz
        if (listaRoupas != null && com.josias.jarvis.cerebro.VisaoTela.pronta()) new Thread(() -> {  // a chave da visão pode ter chegado agora
            if (com.josias.jarvis.cerebro.Roupas.completarDescricoes() > 0) ui.post(this::montarListaRoupas);
        }, "roupas-descricao").start();
        ui.post(atualizar);
        ligarSePediu();  // voltou da tela de sobreposição com tudo liberado: liga o que ele pediu
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(atualizar);
    }

    // ------------------------------------------------------------------ ativação
    private final Runnable atualizar = new Runnable() {
        public void run() {
            JarvisService s = JarvisService.instancia;
            boolean conectado = s != null;
            long agora = SystemClock.elapsedRealtime();
            boolean ligando = !conectado && pedidoLigarEm > 0 && agora - pedidoLigarEm < ESPERA_LIGAR_MS;
            if (conectado) pedidoLigarEm = 0;

            if (conectado) {
                boolean pausada = s.escutaEstaPausada();
                boolean gravada = s.temGravacaoChamada();
                status.setText(pausada ? "● Ligado (escuta pausada)" : gravada ? "● Ligado, esperando \"" + Identidade.nome() + "\"" : "● Ligado, mas falta gravar \"" + Identidade.nome() + "\"");
                status.setTextColor(pausada || !gravada ? AMBAR : VERDE);
                String falta = faltaAlgo();
                dica.setText(falta.isEmpty() ? "Pode fechar esta tela; o Jarvis continua rodando." : falta);
            } else if (ligando) {
                status.setText("Ligando…"); status.setTextColor(AMBAR); dica.setText("");
            } else {
                status.setText("○ Desligado"); status.setTextColor(SUAVE);
                dica.setText(pedidoLigarEm > 0 ? "Não consegui ligar. Confira o microfone e a permissão de sobreposição abaixo."
                        : "Toque em Ligar. O Jarvis roda inteiro dentro do app.");
            }
            botaoLigar.setText(conectado || ligando ? "Desligar Jarvis" : "Ligar Jarvis");
            escuta.setEnabled(conectado);
            atualizandoEscuta = true;
            escuta.setChecked(s != null && !s.escutaEstaPausada());
            atualizandoEscuta = false;
            permissoes.setText(textoPermissoes());
            mostrarGuia(s);
            mostrarDepuracao();
            mostrarAtualizacao();
            mostrarModeloLocal();
            mostrarGerador();
            mostrarChamada(s);
            ui.postDelayed(this, 1000);
        }
    };

    // ------------------------------------------------------------------ chamar a Safira (gravação da palavra + diagnóstico)
    private TextView statusChamada, avisoChamada, diagChamada;
    private Button botaoGravar;
    private volatile boolean gravando = false;

    private void montarChamada(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, "Chamar " + Identidade.oNome());
        c.addView(texto("Ela reconhece a SUA voz dizendo o nome, por isso precisa gravar antes (uma vez). Toque em Gravar, diga "
                + "\"" + Identidade.nome() + "\" " + JarvisService.GRAVACOES_CHAMADA + " vezes com 1 segundo de pausa entre elas e depois fale qualquer coisa por "
                + (JarvisService.NEGATIVO_MS / 1000) + " segundos sem dizer o nome. Para usar: diga \"" + Identidade.nome() + "\", espere vibrar e fale o pedido.", 13, SUAVE), cheio(dp(6)));
        statusChamada = texto("", 14, TEXTO);
        c.addView(statusChamada, cheio(dp(10)));
        botaoGravar = botao("Gravar \"" + Identidade.nome() + "\"", true);
        botaoGravar.setOnClickListener(v -> gravarChamada());
        c.addView(botaoGravar, cheio(dp(10)));
        avisoChamada = texto("", 14, TEXTO);
        c.addView(avisoChamada, cheio(dp(8)));
        montarEsperaFala(c);
        c.addView(texto("O que ela ouviu (mais novo embaixo)", 13, SUAVE), cheio(dp(12)));
        diagChamada = texto("", 12, TEXTO);
        diagChamada.setTypeface(Typeface.MONOSPACE);
        diagChamada.setTextIsSelectable(true);
        c.addView(diagChamada, cheio(dp(4)));
        Button copiar = botao("Copiar diagnóstico", false);
        copiar.setOnClickListener(v -> {
            JarvisService s = JarvisService.instancia;
            String t = (s == null ? "serviço desligado" : s.estadoChamada() + "\n" + s.diagnosticoCompleto());
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("diagnóstico d" + Identidade.oNome(), t));
            android.widget.Toast.makeText(this, "Diagnóstico copiado. Cole na conversa com o Claude.", android.widget.Toast.LENGTH_SHORT).show();
        });
        c.addView(copiar, cheio(dp(8)));
    }

    /** Quanto ela espera você continuar depois de uma pausa (ver FimDaFala): sem isso o Google fecha a frase no meio. */
    private void montarEsperaFala(LinearLayout c) {
        SharedPreferences jp = getSharedPreferences("jarvis", MODE_PRIVATE);
        EditText campoEspera = campo(c, "Esperar você continuar depois de uma pausa, em milissegundos (0 a "
                + com.josias.jarvis.cerebro.FimDaFala.JANELA_MAX_MS + "; padrão " + com.josias.jarvis.cerebro.FimDaFala.JANELA_PADRAO_MS
                + "; 0 desliga). Se ela ainda cortar sua fala, aumente; se demorar para responder, diminua. Frase que termina em "
                + "\"e\", \"que\", \"porque\" ganha " + (com.josias.jarvis.cerebro.FimDaFala.EXTRA_INCOMPLETA_MS / 1000.0 + "").replace('.', ',') + " s a mais.",
                android.text.InputType.TYPE_CLASS_NUMBER);
        campoEspera.setText(String.valueOf(jp.getLong("espera_fala_ms", com.josias.jarvis.cerebro.FimDaFala.JANELA_PADRAO_MS)));
        TextView avisoEspera = texto("", 13, TEXTO);
        Button salvar = botao("Salvar espera", false);
        salvar.setOnClickListener(v -> {
            Long ms = com.josias.jarvis.cerebro.FimDaFala.lerEspera(campoEspera.getText().toString());
            if (ms == null) { avisar(avisoEspera, "Use um número de 0 a " + com.josias.jarvis.cerebro.FimDaFala.JANELA_MAX_MS + ".", false); return; }
            jp.edit().putLong("espera_fala_ms", ms).apply();
            avisar(avisoEspera, ms == 0 ? "Espera desligada: ela responde assim que o Google fecha a frase." : "Salvo: ela espera " + ms + " ms você continuar.", true);
        });
        c.addView(salvar, cheio(dp(8)));
        c.addView(avisoEspera, cheio(dp(4)));
        Switch online = new Switch(this);
        online.setText("Entender o pedido pelo Google online (em vez do reconhecimento do celular)");
        online.setTextColor(TEXTO);
        online.setTextSize(15);
        online.setChecked("padrao".equals(jp.getString("rec", "ondevice")));
        online.setOnCheckedChangeListener((b, v) -> jp.edit().putString("rec", v ? "padrao" : "ondevice").apply());
        c.addView(online, cheio(dp(10)));
        Switch cortar = new Switch(this);
        cortar.setText("Parar de falar quando eu digo \"" + Identidade.nome() + "\" no meio da fala");
        cortar.setTextColor(TEXTO);
        cortar.setTextSize(15);
        cortar.setChecked(jp.getBoolean("cortar_com_nome", true));
        cortar.setOnCheckedChangeListener((b, v) -> jp.edit().putBoolean("cortar_com_nome", v).apply());
        c.addView(cortar, cheio(dp(10)));
        c.addView(texto("Se " + Identidade.ela() + " parar sozinha no meio da fala, desligue e me mande o diagnóstico.", 12, SUAVE), cheio(dp(2)));
    }

    private void mostrarChamada(JarvisService s) {
        if (statusChamada == null) return;
        if (s == null) {
            statusChamada.setText("○ Ligue o Jarvis para gravar e ouvir a palavra."); statusChamada.setTextColor(SUAVE);
            diagChamada.setText("");
        } else {
            statusChamada.setText(s.estadoChamada());
            statusChamada.setTextColor(s.temGravacaoChamada() ? VERDE : AMBAR);
            String d = s.diagnostico(12);
            diagChamada.setText(d.isEmpty() ? "(nada ainda)" : d);
        }
        botaoGravar.setEnabled(s != null && !gravando);
    }

    private void gravarChamada() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 8);
            return;
        }
        JarvisService s = JarvisService.instancia;
        if (s == null || gravando) return;
        gravando = true;
        botaoGravar.setEnabled(false);
        avisar(avisoChamada, "Abrindo o microfone…", true);
        new Thread(() -> {
            String fim = s.gravarChamada(msg -> runOnUiThread(() -> avisar(avisoChamada, msg, true)));
            runOnUiThread(() -> {
                gravando = false;
                avisar(avisoChamada, fim, fim.startsWith("Pronto"));
                mostrarChamada(JarvisService.instancia);
            });
        }, "gravar-chamada").start();
    }

    /** O que ainda falta liberar para o Jarvis funcionar por inteiro ("" se está tudo certo). */
    private String faltaAlgo() {
        if (JarvisAcessibilidade.instancia == null) return "Falta ligar a acessibilidade do Jarvis (abaixo): sem ela eu não vejo nem toco na tela.";
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "Falta a permissão do microfone.";
        JarvisService s = JarvisService.instancia;
        if (s != null && !s.temGravacaoChamada()) return "Falta gravar \"" + Identidade.nome() + "\" (cartão abaixo): sem isso " + Identidade.ela() + " não atende quando você chama.";
        return "";
    }

    private void alternarLigado() {
        if (JarvisService.instancia != null) desligar(); else ligar();
        ui.removeCallbacks(atualizar);
        ui.post(atualizar);
    }

    private void ligar() {
        if (JarvisService.instancia != null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED || !Settings.canDrawOverlays(this)) {
            dica.setText("Antes de ligar: conceda o microfone e a sobreposição (botão Conceder permissões).");
            pedirPermissoes(true);
            return;
        }
        try {
            startForegroundService(new Intent(this, JarvisService.class));
            pedidoLigarEm = SystemClock.elapsedRealtime();
        } catch (RuntimeException e) {
            dica.setText("O Android não deixou ligar o serviço: " + e.getMessage());
        }
    }

    private void desligar() {
        getSharedPreferences("jarvis", MODE_PRIVATE).edit().putBoolean("ligado", false).apply();  // desligado de propósito: não oferece ligar depois do reinício
        pedidoLigarEm = 0;
        VigiaJob.cancelar(this);
        stopService(new Intent(this, JarvisService.class));
    }

    /** Xiaomi/HyperOS: sem "início automático" o sistema mata o Jarvis em segundo plano. Tenta a tela certa; senão, a do app. */
    private void abrirInicioAutomatico() {
        try {
            Intent it = new Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity");
            startActivity(it);
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
    }

    private boolean temAcessoAoUso() {
        android.app.AppOpsManager ops = (android.app.AppOpsManager) getSystemService(APP_OPS_SERVICE);
        return ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), getPackageName())
                == android.app.AppOpsManager.MODE_ALLOWED;
    }

    private void pedirSemRestricaoDeBateria() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    // ------------------------------------------------------------------ permissões
    /** Android 11+: "Acesso a todos os arquivos" (é o que deixa ler Android/media/com.whatsapp). */
    private void pedirAcessoAosArquivos() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    private String textoPermissoes() {
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean sobrepor = Settings.canDrawOverlays(this);
        boolean notif = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        boolean acess = JarvisAcessibilidade.instancia != null;
        String ouvinte = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean leitor = ouvinte != null && ouvinte.contains(getPackageName());
        boolean bateria = ((android.os.PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
        return marca(mic) + " Microfone\n" + marca(sobrepor) + " Mostrar sobre outros apps (bolha)\n"
                + marca(notif) + " Notificações do Jarvis\n" + marca(acess) + " Acessibilidade (ver e tocar na tela)\n"
                + marca(leitor) + " Acesso às notificações (WhatsApp, e-mail, mídia)\n" + marca(temAcessoAoUso()) + " Acesso ao uso de apps (saber qual app está aberto)\n"
                + marca(android.os.Environment.isExternalStorageManager()) + " Acesso aos arquivos (áudios e fotos do WhatsApp)\n"
                + marca(bateria) + " Sem restrição de bateria\n(Xiaomi/HyperOS: ligue também o início automático)";
    }

    private static String marca(boolean ok) { return ok ? "✓" : "✗"; }

    /** Quando o pedido veio do "Ligar": depois que o Jorge concede, o serviço liga sozinho (sem outro toque). */
    private boolean ligarDepoisDasPermissoes = false;

    private void pedirPermissoes(boolean ligarDepois) {
        ligarDepoisDasPermissoes = ligarDepois;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { pedirSobreposicao(); return; }
        // microfone primeiro; a sobreposição (outra tela, que cobriria o diálogo) vem depois da resposta
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    private void pedirSobreposicao() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } else ligarSePediu();
    }

    private void ligarSePediu() {
        if (!ligarDepoisDasPermissoes) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED || !Settings.canDrawOverlays(this)) return;
        ligarDepoisDasPermissoes = false;
        ligar();
    }

    @Override
    public void onRequestPermissionsResult(int codigo, String[] permissoes, int[] resultados) {
        super.onRequestPermissionsResult(codigo, permissoes, resultados);
        if (codigo != 1) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ligarDepoisDasPermissoes = false;
            dica.setText("Sem o microfone o Jarvis não ouve. Libere em Permissões, nos ajustes do app.");
            if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))  // negado "de vez": só pelos ajustes
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            return;
        }
        pedirSobreposicao();
    }

    // ------------------------------------------------------------------ API
    private void carregarTela() {
        String u = api.getString("uso", "local");
        for (int i = 0; i < uso.getChildCount(); i++) {
            RadioButton r = (RadioButton) uso.getChildAt(i);
            if (u.equals(r.getTag())) r.setChecked(true);
        }
        campoNome.setText(api.getString("nome", ""));
        campoUrl.setText(api.getString("url", ""));
        campoModelo.setText(api.getString("modelo", ""));
        campoChave.setText(com.josias.jarvis.cerebro.Segredo.abrir(api.getString("chave", "")));
        campoComoChave.setText(api.getString("como_chave", ""));
        campoExtras.setText(api.getString("extras", ""));
        campoCorpo.setText(api.getString("corpo_extra", ""));
        if (api.getString("nome", "").isEmpty() && api.getString("url", "").isEmpty()) carregarPerfil("Luna");
    }

    /** Atalhos: os provedores conhecidos, os perfis salvos com outro nome e "Outro" (campos em branco). */
    private void montarChips() {
        linhaPresets.removeAllViews();
        java.util.List<String> nomes = new java.util.ArrayList<>();
        for (String[] p : PRESETS) nomes.add(p[0]);
        for (java.util.Iterator<String> k = perfis().keys(); k.hasNext(); ) { String n = k.next(); if (!nomes.contains(n)) nomes.add(n); }
        nomes.add("Outro");
        for (String n : nomes) {
            Button chip = botao(n, false);
            chip.setOnClickListener(v -> { if ("Outro".equals(n) && perfis().optJSONObject(n) == null) limparCampos(); else carregarPerfil(n); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            linhaPresets.addView(chip, lp);
        }
    }

    private void limparCampos() {
        for (EditText e : new EditText[]{campoNome, campoUrl, campoModelo, campoChave, campoComoChave, campoExtras, campoCorpo}) e.setText("");
        mostrarResultado("Preencha o nome, a URL e, se o provedor pedir, o modelo e a chave.", SUAVE);
    }

    /** Preenche os campos com o perfil salvo desse provedor ou, se não houver, com o padrão dele. */
    private void carregarPerfil(String nome) {
        JSONObject perfis = perfis();
        JSONObject p = perfis.optJSONObject(nome);
        String[] padrao = null;
        for (String[] x : PRESETS) if (x[0].equals(nome)) padrao = x;
        campoNome.setText(nome);
        campoUrl.setText(p != null ? p.optString("url") : padrao != null ? padrao[1] : "");
        campoModelo.setText(p != null ? p.optString("modelo") : padrao != null ? padrao[2] : "");
        campoChave.setText(p != null ? com.josias.jarvis.cerebro.Segredo.abrir(p.optString("chave")) : "");
        campoComoChave.setText(p != null ? p.optString("como_chave") : "");
        campoExtras.setText(p != null ? p.optString("extras") : "");
        campoCorpo.setText(p != null ? p.optString("corpo_extra") : "");
        resultadoTeste.setText(p != null ? "Perfil salvo de " + nome + ". Toque em Salvar e usar para trocar." : "Preencha a chave de " + nome + ".");
        resultadoTeste.setTextColor(SUAVE);
    }

    private JSONObject perfis() {
        try { return new JSONObject(api.getString("perfis", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    /** O provedor como está nos campos (sem salvar). */
    private com.josias.jarvis.cerebro.Provedor dosCampos() {
        return new com.josias.jarvis.cerebro.Provedor(campoNome.getText().toString(), campoUrl.getText().toString(),
                campoModelo.getText().toString(), campoChave.getText().toString(), campoComoChave.getText().toString(),
                campoExtras.getText().toString(), campoCorpo.getText().toString());
    }

    private void salvar() {
        String u = usoEscolhido();
        com.josias.jarvis.cerebro.Provedor p = dosCampos();
        if (!"local".equals(u) && !p.pronto()) {
            mostrarResultado("Preencha a URL, ou escolha \"Só o modelo do celular\".", VERMELHO);
            return;
        }
        String erroCorpo = com.josias.jarvis.cerebro.Provedor.erroCorpoExtra(p.corpoExtra);
        if (erroCorpo != null) { mostrarResultado(erroCorpo, VERMELHO); return; }
        JSONObject perfis = perfis();
        boolean novo = false;
        try {
            if (!p.nome.isEmpty()) { novo = perfis.optJSONObject(p.nome) == null; perfis.put(p.nome, p.comoJson()); }
        } catch (Exception e) { }
        api.edit().putString("uso", u).putString("nome", p.nome).putString("url", p.url).putString("modelo", p.modelo)
                .putString("chave", com.josias.jarvis.cerebro.Segredo.fechar(p.chave)).putString("como_chave", p.comoChave).putString("extras", p.extras)
                .putString("corpo_extra", p.corpoExtra).putString("perfis", perfis.toString()).apply();
        if (novo) montarChips();
        com.josias.jarvis.cerebro.Conversa.esquecerQueda();
        mostrarResultado("local".equals(u) ? "Salvo: conversa só no celular."
                : "Salvo: " + p.rotulo() + " vale a partir da próxima pergunta.", VERDE);
    }

    private String usoEscolhido() {
        View v = uso.findViewById(uso.getCheckedRadioButtonId());
        return v != null ? String.valueOf(v.getTag()) : "local";
    }

    /** Uma pergunta curta à API, com o que está nos campos (sem salvar), pelo mesmo caminho da conversa. */
    private void testar() {
        com.josias.jarvis.cerebro.Provedor p = dosCampos();
        if (!p.pronto()) { mostrarResultado("Preencha a URL.", VERMELHO); return; }
        String erroCorpo = com.josias.jarvis.cerebro.Provedor.erroCorpoExtra(p.corpoExtra);
        if (erroCorpo != null) { mostrarResultado(erroCorpo, VERMELHO); return; }
        String aviso = p.url.startsWith("http://") && !p.url.startsWith("http://127.0.0.1") && !p.url.startsWith("http://localhost")
                ? " (Endereço http da internet: o Android bloqueia, use https.)" : "";
        mostrarResultado("Testando…", SUAVE);
        new Thread(() -> {
            long t0 = SystemClock.elapsedRealtime();
            StringBuilder sb = new StringBuilder();
            java.util.List<JSONObject> msgs = new java.util.ArrayList<>();
            try { msgs.add(new JSONObject().put("role", "user").put("content", "Responda só: ok")); } catch (Exception e) { }
            String falha = p.conversar(msgs, 300, 0.7, sb::append);
            String r;
            int cor = VERMELHO;
            if (falha == null) {
                r = "Funcionou em " + (SystemClock.elapsedRealtime() - t0) + " ms: \"" + sb.toString().trim() + "\"";
                cor = VERDE;
            } else {
                r = "Falhou: " + falha + (falha.startsWith("HTTP 401") || falha.startsWith("HTTP 403") ? " (chave ou \"como mandar a chave\" errados?)"
                        : falha.startsWith("HTTP 404") ? " (URL ou modelo errado?)" : falha.startsWith("HTTP 429") ? " (limite da conta atingido)" : "") + aviso;
            }
            final String fr = r; final int fc = cor;
            ui.post(() -> mostrarResultado(fr, fc));
        }, "testar-api").start();
    }

    private static String ler(InputStream in) throws java.io.IOException {
        if (in == null) return "";
        try (InputStream i = in) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = i.read(buf)) > 0 && b.size() < 65536) b.write(buf, 0, n);
            return b.toString("UTF-8");
        }
    }

    // ------------------------------------------------------------------ avisos sozinhos (cerebro/Avisos.java)
    private void montarAvisos(LinearLayout raiz) {
        com.josias.jarvis.cerebro.Armazem.iniciar(this);
        JSONObject c = com.josias.jarvis.cerebro.Avisos.config();
        LinearLayout av = cartao(raiz, "Avisos sozinhos");
        av.addView(texto("O Jarvis fala e mostra na bolha, sem você perguntar, só o que importa: mensagem de contato frequente, "
                + "menção a você em grupo, palavras de urgência, e-mail de remetente conhecido e chamada perdida. "
                + "Com o celular bloqueado, em chamada ou no horário de silêncio ele guarda e conta quando você voltar. "
                + "Códigos e senhas nunca são falados. Por voz: \"silencia os avisos por 1 hora\", \"volta a me avisar\", "
                + "\"sempre me avisa da Maria\".", 13, SUAVE), cheio(dp(6)));
        Switch ligado = new Switch(this);
        ligado.setText("Avisar sozinho");
        ligado.setTextColor(TEXTO);
        ligado.setTextSize(15);
        ligado.setChecked(c.optBoolean("ligado", true));
        av.addView(ligado, cheio(dp(10)));
        Switch ouvir = new Switch(this);
        ouvir.setText("Ouvir a resposta logo depois do aviso");
        ouvir.setTextColor(TEXTO);
        ouvir.setTextSize(15);
        ouvir.setChecked(c.optBoolean("ouvir_depois", true));
        av.addView(ouvir, cheio(dp(8)));
        EditText ini = campo(av, "Silêncio começa (HH:MM)", InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        EditText fim = campo(av, "Silêncio termina (HH:MM)", InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        EditText max = campo(av, "Máximo de avisos por hora (urgência passa do limite)", InputType.TYPE_CLASS_NUMBER);
        EditText nomes = campo(av, "Seus nomes para menção em grupo (separados por vírgula)", InputType.TYPE_CLASS_TEXT);
        EditText vips = campo(av, "Sempre avisar destes contatos (separados por vírgula)", InputType.TYPE_CLASS_TEXT);
        ini.setText(c.optString("silencio_inicio"));
        fim.setText(c.optString("silencio_fim"));
        max.setText(String.valueOf(c.optInt("max_por_hora", 6)));
        nomes.setText(juntar(c.optJSONArray("nomes")));
        vips.setText(juntar(c.optJSONArray("vips")));
        TextView res = texto("", 13, SUAVE);
        Button salvar = botao("Salvar avisos", true);
        salvar.setOnClickListener(v -> {
            String hi = com.josias.jarvis.cerebro.Avisos.hora(ini.getText().toString());
            String hf = com.josias.jarvis.cerebro.Avisos.hora(fim.getText().toString());
            boolean semSilencio = ini.getText().toString().trim().isEmpty() && fim.getText().toString().trim().isEmpty();
            if (!semSilencio && (hi == null || hf == null)) { res.setText("Horário inválido: use HH:MM, por exemplo 22:00."); res.setTextColor(VERMELHO); return; }
            int m;
            try { m = Integer.parseInt(max.getText().toString().trim()); } catch (NumberFormatException e) { m = 0; }
            if (m < 1 || m > 60) { res.setText("O máximo por hora vai de 1 a 60."); res.setTextColor(VERMELHO); return; }
            JSONObject n = com.josias.jarvis.cerebro.Avisos.config();
            try {
                n.put("ligado", ligado.isChecked()).put("ouvir_depois", ouvir.isChecked())
                        .put("silencio_inicio", semSilencio ? "" : hi).put("silencio_fim", semSilencio ? "" : hf).put("max_por_hora", m)
                        .put("nomes", separar(nomes.getText().toString())).put("vips", separar(vips.getText().toString()));
                if (ligado.isChecked()) n.put("pausa_ate", 0);
            } catch (org.json.JSONException e) { return; }
            com.josias.jarvis.cerebro.Avisos.salvarConfig(n);
            res.setText("Salvo.");
            res.setTextColor(VERDE);
        });
        av.addView(salvar, cheio(dp(12)));
        av.addView(res, cheio(dp(8)));
    }

    private static String juntar(org.json.JSONArray a) {
        if (a == null) return "";
        java.util.List<String> l = new java.util.ArrayList<>();
        for (int k = 0; k < a.length(); k++) l.add(a.optString(k));
        return String.join(", ", l);
    }

    private static org.json.JSONArray separar(String s) {
        org.json.JSONArray a = new org.json.JSONArray();
        for (String p : s.split(",")) if (!p.trim().isEmpty()) a.put(p.trim());
        return a;
    }

    private TextView statusCodigo;

    private void mostrarCodigo(String erro) {
        if (erro != null) { statusCodigo.setText(erro); statusCodigo.setTextColor(VERMELHO); return; }
        if (!com.josias.jarvis.cerebro.CodigoVoz.ativo()) { statusCodigo.setText("○ Sem código: só o toque em Confirmar"); statusCodigo.setTextColor(SUAVE); }
        else if (com.josias.jarvis.cerebro.CodigoVoz.travado()) { statusCodigo.setText("Travado depois de 3 erros: cadastre um novo"); statusCodigo.setTextColor(AMBAR); }
        else { statusCodigo.setText("● Código cadastrado"); statusCodigo.setTextColor(VERDE); }
    }

    // ------------------------------------------------------------------ desbloqueio por voz
    private TextView statusDesb, ultimaDesb;

    private void montarDesbloqueio(LinearLayout raiz) {
        CofrePin.usar(this);
        LinearLayout c = cartao(raiz, "Desbloqueio por voz");
        c.addView(texto("Com a tela bloqueada: \"" + Identidade.nome() + "\" (espere vibrar) e \"desbloquear\", ou já o pedido (\"abre o WhatsApp\"): "
                + "ela abre o celular e segue o pedido. Se o seu rosto já liberou o celular (o V ao lado da câmera), ela só desliza e abre. "
                + "Senão ela mede a sua voz no próprio pedido: passou do valor de \"abrir só com a voz\", abre. "
                + "Se não passou, ela pede o código e você fala os 3 números. Cada código certo ensina um pouco mais a sua voz. "
                + "O código muda a cada desbloqueio e aparece numa notificação "
                + "logo depois que o celular abre (nunca na tela de bloqueio). 3 erros travam até você desbloquear normal. "
                + "O Jarvis digita o seu PIN pela acessibilidade, por isso o PIN fica guardado cifrado no celular. "
                + "Depois de reiniciar, o primeiro desbloqueio é sempre o normal.", 13, SUAVE), cheio(dp(6)));
        statusDesb = texto("", 14, TEXTO);
        c.addView(statusDesb, cheio(dp(10)));
        EditText campoPin = campo(c, "PIN do celular (só números)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        TextView aviso = texto("", 13, SUAVE);
        Button salvarPin = botao("Guardar PIN", true);
        salvarPin.setOnClickListener(v -> {
            String erro = com.josias.jarvis.cerebro.Desbloqueio.definirPin(campoPin.getText().toString());
            campoPin.setText("");
            avisar(aviso, erro == null ? "PIN guardado (cifrado)." : erro, erro == null);
            if (erro == null && com.josias.jarvis.cerebro.Desbloqueio.codigo() == null) primeiroCodigo(aviso);
        });
        c.addView(salvarPin, cheio(dp(10)));

        Button cadastrar = botao("Cadastrar minha voz (" + com.josias.jarvis.cerebro.Desbloqueio.CADASTRO_FALAS + " falas)", false);
        cadastrar.setOnClickListener(v -> cadastrarVoz(cadastrar, aviso));
        c.addView(cadastrar, cheio(dp(10)));

        EditText campoLimiar = campo(c, "Exigência da voz (0,2 a 0,95; maior = mais difícil de enganar, mas recusa mais você)",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        campoLimiar.setText(String.format(java.util.Locale.ROOT, "%.2f", com.josias.jarvis.cerebro.Desbloqueio.limiar()));
        EditText campoDireto = campo(c, "Abrir só com a voz do pedido a partir de (0,5 a 1; 1 = sempre pedir o código). "
                + "Sem o código, uma gravação da sua voz engana mais fácil.",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        campoDireto.setText(String.format(java.util.Locale.ROOT, "%.2f", com.josias.jarvis.cerebro.Desbloqueio.limiarDireto()));
        android.widget.CheckBox exigeVoz = new android.widget.CheckBox(this);
        exigeVoz.setText("Exigir minha voz junto com o código (mais difícil de enganar, mas recusa você se a voz não bater)");
        exigeVoz.setTextColor(TEXTO);
        exigeVoz.setTextSize(13);
        exigeVoz.setChecked(com.josias.jarvis.cerebro.Desbloqueio.exigeVoz());
        exigeVoz.setOnCheckedChangeListener((b, marcado) -> { com.josias.jarvis.cerebro.Desbloqueio.definirExigeVoz(marcado); mostrarDesbloqueio(); });
        c.addView(exigeVoz, cheio(dp(8)));
        android.widget.CheckBox nuvem = new android.widget.CheckBox(this);
        nuvem.setText("Se o reconhecedor do celular não entender, mandar o áudio do código (e do pedido feito com o celular bloqueado) para a API de áudio (Groq)");
        nuvem.setTextColor(TEXTO);
        nuvem.setTextSize(13);
        SharedPreferences seg = getSharedPreferences("seguranca", MODE_PRIVATE);
        nuvem.setChecked(seg.getBoolean("desb_nuvem", true));
        nuvem.setOnCheckedChangeListener((b, marcado) -> seg.edit().putBoolean("desb_nuvem", marcado).apply());
        c.addView(nuvem, cheio(dp(8)));

        LinearLayout linha = new LinearLayout(this);
        Button salvarLimiar = botao("Salvar exigência", true);
        salvarLimiar.setOnClickListener(v -> {
            String erro;
            try {
                erro = com.josias.jarvis.cerebro.Desbloqueio.definirLimiar(Float.parseFloat(campoLimiar.getText().toString().replace(',', '.')));
                if (erro == null) erro = com.josias.jarvis.cerebro.Desbloqueio.definirLimiarDireto(Float.parseFloat(campoDireto.getText().toString().replace(',', '.')));
            } catch (NumberFormatException e) { erro = "Número inválido."; }
            avisar(aviso, erro == null ? "Exigência salva." : erro, erro == null);
        });
        Button desligar = botao("Desligar e apagar", false);
        desligar.setOnClickListener(v -> {
            com.josias.jarvis.cerebro.Desbloqueio.desligar();
            avisar(aviso, "Desbloqueio por voz desligado; PIN e voz apagados.", true);
        });
        LinearLayout.LayoutParams metade = new LinearLayout.LayoutParams(0, -2, 1);
        metade.rightMargin = dp(8);
        linha.addView(salvarLimiar, metade);
        linha.addView(desligar, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(linha, cheio(dp(12)));
        c.addView(aviso, cheio(dp(8)));
        ultimaDesb = texto("", 12, SUAVE);
        c.addView(ultimaDesb, cheio(dp(6)));
        mostrarDesbloqueio();
    }

    // ------------------------------------------------------------------ ordens do Claude (cerebro/OrdensClaude.java)
    private TextView ultimasOrdens;

    private void montarOrdens(LinearLayout raiz) {
        JarvisNotificacoes.prepararOrdens(this);
        LinearLayout c = cartao(raiz, "Ordens do Claude");
        c.addView(texto("Para o Claude testar e ajustar " + Identidade.oNome() + " sem você no meio. Só vale mensagem dos apps "
                + "do Claude (Claude e Claude Duet), pela notificação ou lida na tela com o chat aberto, que começa com a marca abaixo, por exemplo \"#safira abre o YouTube e me diz o "
                + "que está tocando\". Notificação do Claude sem a marca, ou de qualquer outro app, continua sendo só aviso. "
                + Identidade.ela().substring(0, 1).toUpperCase() + Identidade.ela().substring(1)
                + " cumpre como se você escrevesse no chat (as confirmações de mandar, pagar, apagar, senha e banco continuam "
                + "no cartão) e responde na mesma conversa com \"" + com.josias.jarvis.cerebro.OrdensClaude.MARCA_RESPOSTA
                + "\" na frente. Precisa do acesso às notificações e da acessibilidade ligados.", 13, SUAVE), cheio(dp(6)));
        Switch ligado = new Switch(this);
        ligado.setText("Cumprir ordens do Claude");
        ligado.setTextColor(TEXTO);
        ligado.setTextSize(15);
        ligado.setChecked(com.josias.jarvis.cerebro.OrdensClaude.ligado());
        ligado.setOnCheckedChangeListener((b, sim) -> { com.josias.jarvis.cerebro.OrdensClaude.ligar(sim); JarvisAcessibilidade.ordensMudaram(); });
        c.addView(ligado, cheio(dp(10)));
        Switch desb = new Switch(this);
        desb.setText("Pode desbloquear o celular para cumprir (usa o PIN do cartão Desbloqueio por voz, sem voz, e trava de novo no fim)");
        desb.setTextColor(TEXTO);
        desb.setTextSize(15);
        desb.setChecked(com.josias.jarvis.cerebro.OrdensClaude.podeDesbloquear());
        desb.setOnCheckedChangeListener((b, sim) -> com.josias.jarvis.cerebro.OrdensClaude.permitirDesbloquear(sim));
        c.addView(desb, cheio(dp(8)));
        EditText marca = campo(c, "Marca no começo da mensagem (vazio volta para " + com.josias.jarvis.cerebro.OrdensClaude.MARCA_PADRAO + ")",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        marca.setText(com.josias.jarvis.cerebro.OrdensClaude.marca());
        TextView aviso = texto("", 13, SUAVE);
        Button salvar = botao("Salvar marca", true);
        salvar.setOnClickListener(v -> {
            String erro = com.josias.jarvis.cerebro.OrdensClaude.definirMarca(marca.getText().toString());
            if (erro == null) marca.setText(com.josias.jarvis.cerebro.OrdensClaude.marca());
            avisar(aviso, erro == null ? "Marca salva: " + com.josias.jarvis.cerebro.OrdensClaude.marca() : erro, erro == null);
        });
        c.addView(salvar, cheio(dp(10)));
        c.addView(aviso, cheio(dp(8)));
        ultimasOrdens = texto("", 12, SUAVE);
        c.addView(ultimasOrdens, cheio(dp(6)));
        mostrarOrdens();
    }

    // ------------------------------------------------------------------ autonomia (cerebro/Confirmacao.java, cerebro/Autoanalise.java)
    private TextView ultimaAutoanalise;

    private void montarAutonomia(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, "Autonomia");
        c.addView(texto("O que você pede, e o que o Claude pede por notificação, " + Identidade.ela() + " faz direto, sem perguntar. Pagar, "
                + "mandar mensagem, o que não tem volta (apagar, sair da conta...) e login: " + Identidade.ela() + " deixa tudo pronto e só o último "
                + "toque fica no cartão de confirmação, para você revisar. Nos testes da madrugada " + Identidade.ela() + " para antes desse toque.", 13, SUAVE), cheio(dp(6)));
        c.addView(texto("Autoanálise: todo dia às 01:30 " + Identidade.ela() + " revê o dia, desbloqueia com o PIN do cartão Desbloqueio por voz, "
                + "testa de novo o que falhou (com a mídia no mudo, sem mandar nem tocar nada), trava de novo e pede ao Claude as mudanças "
                + "no código como issues do GitHub. Usa o mesmo token do cartão Atualizar o Jarvis: no GitHub, edite esse token e "
                + "acrescente \"Issues: Read and write\".", 13, SUAVE), cheio(dp(12)));
        Switch noite = new Switch(this);
        noite.setText("Autoanálise toda noite às 01:30");
        noite.setTextColor(TEXTO);
        noite.setTextSize(15);
        noite.setChecked(AutoanaliseNoite.ligada(this));
        noite.setOnCheckedChangeListener((b, sim) -> AutoanaliseNoite.ligar(this, sim));
        c.addView(noite, cheio(dp(8)));
        TextView aviso = texto("", 13, SUAVE);
        Button agora = botao("Rodar agora", false);
        agora.setOnClickListener(v -> {
            JarvisService s = JarvisService.instancia;
            if (s == null) { avisar(aviso, "Ligue " + Identidade.oNome() + " primeiro.", false); return; }
            if (AutoanaliseNoite.rodandoAgora()) { avisar(aviso, "Já está rodando.", true); return; }
            s.rodarAutoanalise(true);
            avisar(aviso, "Rodando: " + Identidade.ela() + " vai mexer na tela por uns minutos. O relatório aparece aqui.", true);
        });
        c.addView(agora, cheio(dp(10)));
        c.addView(aviso, cheio(dp(8)));
        ultimaAutoanalise = texto("", 12, SUAVE);
        c.addView(ultimaAutoanalise, cheio(dp(6)));
        mostrarAutoanalise();
    }

    private void mostrarAutoanalise() {
        if (ultimaAutoanalise == null) return;
        com.josias.jarvis.cerebro.CodigoVoz.Guarda g = AutoanaliseNoite.guarda(this);
        String r = com.josias.jarvis.cerebro.Autoanalise.ultimo(g);
        long q = com.josias.jarvis.cerebro.Autoanalise.ultimoQuando(g);
        if (r == null || q == 0) { ultimaAutoanalise.setText("Ainda não rodou."); return; }
        String quando = new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.ROOT).format(new java.util.Date(q));
        ultimaAutoanalise.setText("Última (" + quando + "):\n" + (r.length() > 1500 ? r.substring(0, 1499) + "…" : r));
    }

    private void mostrarOrdens() {
        if (ultimasOrdens == null) return;
        java.util.List<String> u = com.josias.jarvis.cerebro.OrdensClaude.ultimas(5);
        ultimasOrdens.setText(u.isEmpty() ? "Nenhuma ordem desde que o Jarvis abriu." : "Últimas ordens:\n" + String.join("\n", u));
    }

    private void mostrarDesbloqueio() {
        if (statusDesb == null) return;
        boolean pin = com.josias.jarvis.cerebro.Desbloqueio.temPin(), voz = com.josias.jarvis.cerebro.Desbloqueio.temVoz();
        if (com.josias.jarvis.cerebro.Desbloqueio.ativo()) {
            boolean trav = com.josias.jarvis.cerebro.Desbloqueio.travado();
            statusDesb.setText(trav ? "● Travado depois de 3 erros (volta no próximo desbloqueio normal)"
                    : (com.josias.jarvis.cerebro.Desbloqueio.diretoLigado()
                        ? String.format(java.util.Locale.ROOT, "● Ligado (voz do pedido a partir de %.2f abre; senão o código", com.josias.jarvis.cerebro.Desbloqueio.limiarDireto())
                        : "● Ligado (código") + (com.josias.jarvis.cerebro.Desbloqueio.exigeVoz() ? " com a voz)" : ")"));
            statusDesb.setTextColor(trav ? AMBAR : VERDE);
        } else if (com.josias.jarvis.cerebro.Desbloqueio.pinFalhou()) {
            statusDesb.setText("● Desligado: o PIN guardado não abriu. Guarde o PIN de novo.");
            statusDesb.setTextColor(VERMELHO);
        } else {
            statusDesb.setText("○ Falta " + (!pin ? "guardar o PIN" : "cadastrar a voz (ou desligar \"exigir minha voz\")"));
            statusDesb.setTextColor(SUAVE);
        }
        String u = com.josias.jarvis.cerebro.Desbloqueio.ultimaTentativa();
        float menor = com.josias.jarvis.cerebro.Desbloqueio.menorNotaCadastro();
        ultimaDesb.setText((Float.isNaN(menor) ? "" : String.format(java.util.Locale.ROOT, "Cadastro: sua voz deu no mínimo %.2f contra ela mesma. ", menor))
                + (u == null ? "" : "Última tentativa: " + u));
    }

    private void avisar(TextView t, String msg, boolean ok) {
        t.setText(msg);
        t.setTextColor(ok ? VERDE : VERMELHO);
        mostrarDesbloqueio();
    }

    /** Liga o recurso já com um código (o próximo desbloqueio normal também gera um). */
    private void primeiroCodigo(TextView aviso) {
        if (!com.josias.jarvis.cerebro.Desbloqueio.ativo()) return;
        String c = com.josias.jarvis.cerebro.Desbloqueio.novoCodigo();
        avisar(aviso, "Pronto. Código do próximo desbloqueio: " + c.charAt(0) + " " + c.charAt(1) + " " + c.charAt(2), true);
    }

    /** Grava as falas do cadastro (números aleatórios em voz alta) e guarda só o embedding médio da voz. */
    private void cadastrarVoz(Button botao, TextView aviso) {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 7);
            return;
        }
        botao.setEnabled(false);
        JarvisService s = JarvisService.instancia;
        if (s != null) s.soltarMicrofone(true);
        new Thread(() -> {
            String fim;
            try {
                String erro = com.josias.jarvis.cerebro.VozDono.garantir(this);
                if (erro != null) throw new IllegalStateException(erro);
                java.util.List<float[]> falas = new java.util.ArrayList<>();
                java.security.SecureRandom rnd = new java.security.SecureRandom();
                int tentativas = 0, total = com.josias.jarvis.cerebro.Desbloqueio.CADASTRO_FALAS;
                while (falas.size() < total && tentativas++ < total + 4) {
                    String frase = Identidade.nome() + ", código " + rnd.nextInt(10) + " " + rnd.nextInt(10) + " " + rnd.nextInt(10);
                    int n = falas.size() + 1;
                    runOnUiThread(() -> avisar(aviso, "(" + n + "/" + total + ") Fale em voz normal: \"" + frase + "\"", true));
                    SystemClock.sleep(900);
                    short[] pcm = Gravador.gravarFala(6000, 700, 600);
                    if (pcm == null) { runOnUiThread(() -> avisar(aviso, "Não ouvi. Vamos de novo.", false)); SystemClock.sleep(1200); continue; }
                    falas.add(com.josias.jarvis.cerebro.VozDono.embedding(pcm));
                }
                String e2 = falas.size() < total ? "Não consegui gravar as " + total + " falas." : com.josias.jarvis.cerebro.Desbloqueio.salvarVoz(falas);
                fim = e2 == null ? "Voz cadastrada." : e2;
            } catch (Throwable e) {
                fim = "Cadastro falhou: " + e.getMessage();
            }
            if (s != null) s.soltarMicrofone(false);
            final String msg = fim;
            runOnUiThread(() -> {
                botao.setEnabled(true);
                avisar(aviso, msg, msg.equals("Voz cadastrada."));
                if (msg.equals("Voz cadastrada.") && com.josias.jarvis.cerebro.Desbloqueio.codigo() == null) primeiroCodigo(aviso);
            });
        }, "cadastro-voz").start();
    }

    private void mostrarResultado(String t, int cor) {
        resultadoTeste.setText(t);
        resultadoTeste.setTextColor(cor);
    }

    // ------------------------------------------------------------------ visual
    private int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    private TextView texto(String t, float sp, int cor) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(cor);
        return v;
    }

    private void montarPersonalidade(LinearLayout raiz) {
        com.josias.jarvis.cerebro.Armazem.iniciar(this);
        LinearLayout c = cartao(raiz, "Personalidade");
        boolean ehSafira = Identidade.safira();
        c.addView(texto("Quem responde", 12, SUAVE), cheio(dp(2)));
        LinearLayout escolha = new LinearLayout(this);
        Button bJarvis = botao("Jarvis original", !ehSafira);
        Button bSafira = botao("Safira", ehSafira);
        bJarvis.setOnClickListener(v -> { if (Identidade.safira()) trocarQuem(Identidade.JARVIS); });
        bSafira.setOnClickListener(v -> { if (!Identidade.safira()) trocarQuem(Identidade.SAFIRA); });
        LinearLayout.LayoutParams meioQ = new LinearLayout.LayoutParams(0, -2, 1);
        meioQ.rightMargin = dp(8);
        escolha.addView(bJarvis, meioQ);
        escolha.addView(bSafira, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(escolha, cheio(dp(6)));
        if (!ehSafira) { montarJarvisOriginal(c); return; }
        c.addView(texto("Quem responde é " + Identidade.oNome() + ", com qualquer provedor (Luna ou outro) e nos modelos do celular. "
                + "Edite o jeito dela aqui; vale na próxima pergunta. Frases curtas, sem listas e sem emojis continuam valendo sempre.",
                13, SUAVE), cheio(dp(6)));
        BarraAfinidade barraAf = new BarraAfinidade(this);
        c.addView(barraAf, cheio(dp(10)));
        TextView sente = texto("", 14, TEXTO);
        c.addView(sente, cheio(dp(6)));
        Runnable mostrarSente = () -> {
            barraAf.mostrar(com.josias.jarvis.cerebro.Personalidade.afeto(), com.josias.jarvis.cerebro.Personalidade.intimidade());
            String marca = com.josias.jarvis.cerebro.Personalidade.resumoMarca();
            sente.setText("O que ela sente por você: " + com.josias.jarvis.cerebro.Personalidade.resumoAfeto()
                    + "\nIntimidade: " + com.josias.jarvis.cerebro.Personalidade.resumoIntimidade()
                    + (marca.isEmpty() ? "" : "\n" + marca.substring(0, 1).toUpperCase() + marca.substring(1)));
        };
        mostrarSente.run();
        // conversando com o cartão aberto, a barra e os números acompanham
        Runnable olharSente = new Runnable() {
            public void run() {
                if (!barraAf.isAttachedToWindow()) return;
                mostrarSente.run();
                barraAf.postDelayed(this, 2000);
            }
        };
        barraAf.postDelayed(olharSente, 2000);
        // os números à mão: só ele mexe aqui; depois ela continua mudando sozinha a partir deles
        int tipoNum = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED;
        LinearLayout numeros = new LinearLayout(this);
        LinearLayout colA = new LinearLayout(this), colI = new LinearLayout(this);
        colA.setOrientation(LinearLayout.VERTICAL);
        colI.setOrientation(LinearLayout.VERTICAL);
        EditText campoAfeto = campo(colA, "Afeto (-500 a 500)", tipoNum);
        EditText campoIntimidade = campo(colI, "Intimidade (-300 a 1000)", tipoNum);
        LinearLayout.LayoutParams metadeN = new LinearLayout.LayoutParams(0, -2, 1);
        metadeN.rightMargin = dp(8);
        numeros.addView(colA, metadeN);
        numeros.addView(colI, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(numeros, cheio(0));
        Runnable preencherNumeros = () -> {
            campoAfeto.setText(String.valueOf(com.josias.jarvis.cerebro.Personalidade.afeto()));
            campoIntimidade.setText(String.valueOf(com.josias.jarvis.cerebro.Personalidade.intimidade()));
        };
        preencherNumeros.run();
        TextView resultadoN = texto("", 13, SUAVE);
        LinearLayout linhaN = new LinearLayout(this);
        Button salvarN = botao("Salvar números", true);
        salvarN.setOnClickListener(v -> {
            int novoA, novoI;
            try {
                novoA = Integer.parseInt(campoAfeto.getText().toString().trim());
                novoI = Integer.parseInt(campoIntimidade.getText().toString().trim());
            } catch (NumberFormatException e) {
                resultadoN.setText("Escreva só números inteiros, como -120 ou 300.");
                resultadoN.setTextColor(VERMELHO);
                return;
            }
            int[] ficou = com.josias.jarvis.cerebro.Personalidade.ajustar(novoA, novoI);
            boolean cortou = ficou[0] != novoA || ficou[1] != novoI;
            preencherNumeros.run();
            mostrarSente.run();
            resultadoN.setText((cortou ? "Ajustado para o limite: " : "Salvo: ") + "afeto " + ficou[0] + ", intimidade " + ficou[1]
                    + ". Daqui ela continua mudando sozinha.");
            resultadoN.setTextColor(VERDE);
        });
        Button voltarN = botao("Mostrar os atuais", false);
        voltarN.setOnClickListener(v -> { preencherNumeros.run(); resultadoN.setText(""); });
        LinearLayout.LayoutParams metadeB = new LinearLayout.LayoutParams(0, -2, 1);
        metadeB.rightMargin = dp(8);
        linhaN.addView(salvarN, metadeB);
        linhaN.addView(voltarN, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(linhaN, cheio(dp(8)));
        c.addView(resultadoN, cheio(dp(4)));
        EditText campoP = campo(c, "Texto da personalidade", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        campoP.setSingleLine(false);
        campoP.setMinLines(6);
        campoP.setMaxLines(14);
        campoP.setTextSize(14);
        campoP.setText(com.josias.jarvis.cerebro.Personalidade.lerArquivo());
        TextView resultado = texto("", 13, SUAVE);
        LinearLayout linha = new LinearLayout(this);
        Button salvarP = botao("Salvar", true);
        salvarP.setOnClickListener(v -> {
            boolean ok = com.josias.jarvis.cerebro.Personalidade.salvar(campoP.getText().toString());
            resultado.setText(ok ? "Salvo. Vale na próxima pergunta." : "Não consegui salvar.");
            resultado.setTextColor(ok ? VERDE : VERMELHO);
        });
        Button restaurarP = botao("Voltar ao original", false);
        restaurarP.setOnClickListener(v -> {
            boolean ok = com.josias.jarvis.cerebro.Personalidade.restaurar();
            if (ok) campoP.setText(com.josias.jarvis.cerebro.Personalidade.lerArquivo());
            resultado.setText(ok ? Identidade.ONome() + " original voltou." : "Não consegui restaurar.");
            resultado.setTextColor(ok ? VERDE : VERMELHO);
        });
        LinearLayout.LayoutParams metade = new LinearLayout.LayoutParams(0, -2, 1);
        metade.rightMargin = dp(8);
        linha.addView(salvarP, metade);
        linha.addView(restaurarP, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(linha, cheio(dp(12)));
        Button zerar = botao("Começar do zero com ela", false);
        LinearLayout lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        TextView tituloL = texto("", 13, CIAN);
        LinearLayout mudancas = new LinearLayout(this);
        mudancas.setOrientation(LinearLayout.VERTICAL);
        Runnable[] mostrarMudancas = new Runnable[1];
        mostrarMudancas[0] = () -> {
            mudancas.removeAllViews();
            java.util.List<com.josias.jarvis.cerebro.Influencia.Tema> ts = com.josias.jarvis.cerebro.Influencia.mudancas();
            if (ts.isEmpty()) mudancas.addView(texto("Nada ainda. Defenda uma música, uma comida ou um jeito com ela: "
                    + "se ela gostar de você e te conhecer, muda devagar, em semanas ou meses. Se te odiar, faz o contrário.", 13, SUAVE), cheio(dp(4)));
            for (com.josias.jarvis.cerebro.Influencia.Tema t : ts) {
                TextView item = texto(com.josias.jarvis.cerebro.Influencia.resumo(t), 14, TEXTO);
                item.setPadding(0, dp(6), 0, dp(6));
                item.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                        .setMessage("Desfazer essa mudança? Ela volta a ser como era em \"" + t.nome + "\".")
                        .setPositiveButton("Desfazer", (d, w) -> { com.josias.jarvis.cerebro.Influencia.desfazer(t.chave); mostrarMudancas[0].run(); })
                        .setNegativeButton("Cancelar", null).show());
                mudancas.addView(item, cheio(0));
            }
        };
        Runnable[] mostrarLembrancas = new Runnable[1];
        mostrarLembrancas[0] = () -> {
            mostrarSente.run();
            mostrarMudancas[0].run();
            lista.removeAllViews();
            java.util.List<com.josias.jarvis.cerebro.Lembrancas.Lembranca> todas = com.josias.jarvis.cerebro.Lembrancas.todas();
            tituloL.setText("O que ela lembra de você (" + todas.size() + ")");
            if (todas.isEmpty()) lista.addView(texto("Nada ainda. Ela guarda o que você conta conversando: gostos, pessoas, rotina, planos.", 13, SUAVE), cheio(dp(4)));
            for (com.josias.jarvis.cerebro.Lembrancas.Lembranca l : todas) {
                TextView item = texto(l.texto + "  · " + l.tipo + ", " + com.josias.jarvis.cerebro.Lembrancas.quando(l.dia), 14, TEXTO);
                item.setPadding(0, dp(6), 0, dp(6));
                item.setOnClickListener(v -> editarLembranca(l, mostrarLembrancas[0]));
                lista.addView(item, cheio(0));
            }
        };
        zerar.setOnClickListener(v -> {
            com.josias.jarvis.cerebro.Personalidade.zerarAfeto();
            mostrarLembrancas[0].run();
            resultado.setText("Ela esqueceu o que sentia, o que sabia de você e o que mudou por sua causa. Começa do zero.");
            resultado.setTextColor(VERDE);
        });
        c.addView(zerar, cheio(dp(8)));
        c.addView(resultado, cheio(dp(8)));

        TextView tituloM = texto("Mudando por sua causa", 13, CIAN);
        tituloM.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(tituloM, cheio(dp(16)));
        c.addView(texto("Gostos e jeitos dela que você está mudando. Toque num para desfazer.", 12, SUAVE), cheio(dp(2)));
        c.addView(mudancas, cheio(dp(6)));

        tituloL.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(tituloL, cheio(dp(16)));
        c.addView(texto("Toque numa lembrança para corrigir ou apagar. Só ela e este app leem (fica cifrado no celular).", 12, SUAVE), cheio(dp(2)));
        c.addView(lista, cheio(dp(6)));
        LinearLayout linhaL = new LinearLayout(this);
        Button anotar = botao("Contar uma coisa", false);
        anotar.setOnClickListener(v -> editarLembranca(null, mostrarLembrancas[0]));
        Button esquecer = botao("Esquecer tudo", false);
        esquecer.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setMessage("Ela esquece tudo o que você contou? O que ela sente e a intimidade ficam como estão.")
                .setPositiveButton("Esquecer", (d, w) -> { com.josias.jarvis.cerebro.Lembrancas.esquecerTudo(); mostrarLembrancas[0].run(); })
                .setNegativeButton("Cancelar", null).show());
        LinearLayout.LayoutParams metadeL = new LinearLayout.LayoutParams(0, -2, 1);
        metadeL.rightMargin = dp(8);
        linhaL.addView(anotar, metadeL);
        linhaL.addView(esquecer, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(linhaL, cheio(dp(8)));
        mostrarLembrancas[0].run();
    }

    // ------------------------------------------------------------------ memórias de execução (pedido do Jorge 26/12)
    private Runnable mostrarMemorias;

    /** Os caminhos que ela sabe fazer: os prontos, os da autoanálise, os seus e os que o agente aprendeu. Ver, editar,
     *  acrescentar e apagar; o que você salva vale por cima do que ela aprendeu. */
    private void montarMemorias(LinearLayout raiz) {
        com.josias.jarvis.cerebro.Armazem.iniciar(this);
        LinearLayout c = cartao(raiz, "Memórias de execução");
        c.addView(texto("Os caminhos que " + Identidade.ela() + " segue para cada pedido: o gatilho (as palavras do pedido) e os passos. "
                + "Toque num para mudar ou apagar. O que você salva vira seu e vale por cima do que " + Identidade.ela() + " aprendeu; "
                + "a autoanálise não troca nem recria um caminho seu.", 13, SUAVE), cheio(dp(6)));
        c.addView(texto("Por voz: \"cria um caminho abrir o banco: abre o app Nubank, depois toca em Pix\", \"muda o passo 2 da "
                + "playlist de rock para toca em Favoritos\", \"acrescenta no caminho da playlist de rock toca em Reproduzir\", "
                + "\"tira o passo 3 da playlist de rock\", \"apaga o caminho X\", \"quais caminhos você sabe\".", 12, SUAVE), cheio(dp(6)));
        LinearLayout lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        c.addView(lista, cheio(dp(8)));
        LinearLayout linha = new LinearLayout(this);
        Button novo = botao("Novo caminho", true);
        novo.setOnClickListener(v -> editarMemoria(null));
        Button prontos = botao("Trazer os prontos", false);
        prontos.setOnClickListener(v -> {
            int n = com.josias.jarvis.cerebro.MemoriaExecucao.restaurarProntos();
            android.widget.Toast.makeText(this, n == 0 ? "Os prontos já estão todos aqui, como vieram." : "Voltaram " + n + " como vieram.",
                    android.widget.Toast.LENGTH_SHORT).show();
            mostrarMemorias.run();
        });
        LinearLayout.LayoutParams metade = new LinearLayout.LayoutParams(0, -2, 1);
        metade.rightMargin = dp(8);
        linha.addView(novo, metade);
        linha.addView(prontos, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(linha, cheio(dp(10)));
        mostrarMemorias = () -> {
            lista.removeAllViews();
            java.util.List<com.josias.jarvis.cerebro.MemoriaExecucao.Item> todos = com.josias.jarvis.cerebro.MemoriaExecucao.todos();
            if (todos.isEmpty()) lista.addView(texto("Nenhum caminho ainda.", 13, SUAVE), cheio(0));
            for (com.josias.jarvis.cerebro.MemoriaExecucao.Item it : todos) {
                TextView nome = texto(it.nome, 15, TEXTO);
                nome.setTypeface(Typeface.DEFAULT_BOLD);
                StringBuilder sb = new StringBuilder(it.origemTexto() + " · " + it.passos.size() + (it.passos.size() == 1 ? " passo" : " passos"));
                if (it.usos > 0) sb.append(" · usado ").append(it.usos).append(it.usos == 1 ? " vez" : " vezes");
                sb.append("\nGatilho: ").append(it.gatilhos.isEmpty() ? "(nenhum)" : it.gatilhos);
                for (int i = 0; i < it.passos.size(); i++) sb.append("\n").append(i + 1).append(". ").append(it.passos.get(i));
                TextView det = texto(sb.toString(), 13, SUAVE);
                LinearLayout bloco = new LinearLayout(this);
                bloco.setOrientation(LinearLayout.VERTICAL);
                bloco.setPadding(0, dp(8), 0, dp(8));
                bloco.addView(nome, cheio(0));
                bloco.addView(det, cheio(dp(2)));
                bloco.setOnClickListener(v -> editarMemoria(it));
                lista.addView(bloco, cheio(0));
            }
        };
        mostrarMemorias.run();
    }

    /** Edita (ou, com it null, cria) um caminho: nome, gatilho e passos, um por linha. */
    private void editarMemoria(com.josias.jarvis.cerebro.MemoriaExecucao.Item it) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(20), dp(8), dp(20), 0);
        if (it != null) v.addView(texto("Origem: " + it.origemTexto() + (com.josias.jarvis.cerebro.MemoriaExecucao.ORIGEM_APRENDIDO.equals(it.origem)
                ? ". Ao salvar, vira um caminho fixo seu (sem IA), e o aprendido sai da lista." : "."), 12, SUAVE), cheio(0));
        EditText nome = campo(v, "Nome", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        EditText gat = campo(v, "Gatilho: as palavras do pedido (vários? separe por vírgula)", InputType.TYPE_CLASS_TEXT);
        EditText passos = campo(v, "Passos, um por linha", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        passos.setSingleLine(false);
        passos.setMinLines(5);
        passos.setMaxLines(14);
        passos.setTextSize(14);
        if (it != null) { nome.setText(it.nome); gat.setText(it.gatilhos); passos.setText(String.join("\n", it.passos)); }
        else { nome.setHint("Ex.: Abrir o banco"); gat.setHint("Ex.: banco, nubank"); passos.setHint("abre o app Nubank\ntocar Pix"); }
        v.addView(texto(com.josias.jarvis.cerebro.MemoriaExecucao.AJUDA, 12, SUAVE), cheio(dp(8)));
        TextView erro = texto("", 13, VERMELHO);
        v.addView(erro, cheio(dp(6)));
        android.app.AlertDialog[] d = new android.app.AlertDialog[1];
        if (it != null && it.temOriginal) {
            Button original = botao("Voltar ao original", false);
            original.setOnClickListener(x -> {
                com.josias.jarvis.cerebro.MemoriaExecucao.restaurar(it.chave);
                if (d[0] != null) d[0].dismiss();
                mostrarMemorias.run();
            });
            v.addView(original, cheio(dp(8)));
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(v);
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this)
                .setTitle(it == null ? "Novo caminho" : "Caminho")
                .setView(sv)
                .setPositiveButton("Salvar", null)
                .setNegativeButton("Cancelar", null);
        if (it != null) b.setNeutralButton("Apagar", (x, w) -> new android.app.AlertDialog.Builder(this)
                .setMessage("Apagar o caminho \"" + it.nome + "\"? " + (it.padrao() ? "A autoanálise não recria ele." : "Se " + Identidade.ela() + " fizer de novo, pode aprender de novo."))
                .setPositiveButton("Apagar", (y, z) -> { com.josias.jarvis.cerebro.MemoriaExecucao.apagar(it.chave); mostrarMemorias.run(); })
                .setNegativeButton("Cancelar", null).show());
        d[0] = b.create();
        d[0].setOnShowListener(x -> d[0].getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(y -> {
            String e = com.josias.jarvis.cerebro.MemoriaExecucao.salvar(it == null ? null : it.chave,
                    nome.getText().toString(), gat.getText().toString(), passos.getText().toString());
            if (e != null) { erro.setText(e); return; }  // fica aberto para corrigir
            d[0].dismiss();
            mostrarMemorias.run();
        }));
        d[0].show();
    }

    /** Troca quem responde (confirma antes). Nada é apagado: a Safira volta como estava. Refaz a tela, que diz o nome. */
    private void trocarQuem(String modo) {
        boolean paraJarvis = Identidade.JARVIS.equals(modo);
        String msg = paraJarvis
                ? "Trocar para o Jarvis original? Ele responde neutro: sem afeto, sem apelidos, sem palavrão e sem nada do que a Safira "
                + "sabe de você. A Safira, as lembranças dela e o que ela sente ficam guardados: é só voltar aqui. "
                + "Depois grave a chamada de novo dizendo \"Jarvis\" (cartão Chamar o Jarvis)."
                : "Voltar para a Safira? Ela volta como estava, com o que sentia e o que lembrava. "
                + "Depois grave a chamada de novo dizendo \"Safira\" (cartão Chamar a Safira).";
        new android.app.AlertDialog.Builder(this)
                .setMessage(msg)
                .setPositiveButton(paraJarvis ? "Trocar" : "Voltar", (d, w) -> {
                    if (!Identidade.escolher(modo)) { android.widget.Toast.makeText(this, "Não consegui trocar.", android.widget.Toast.LENGTH_SHORT).show(); return; }
                    irDepois = "Personalidade";
                    recreate();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** O cartão no Jarvis original: o nome do dono (opcional) e o texto dele. Sem afeto, intimidade, influência nem lembranças. */
    private void montarJarvisOriginal(LinearLayout c) {
        c.addView(texto("Quem responde é o Jarvis original, com qualquer provedor (Luna ou outro) e nos modelos do celular: "
                + "neutro, sem afeto, sem apelidos e sem palavrão, e não guarda o que você conta. "
                + "Frases curtas, sem listas e sem emojis valem sempre.", 13, SUAVE), cheio(dp(10)));
        EditText campoDono = campo(c, "Como ele te chama (opcional)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        campoDono.setHint("Seu nome");
        campoDono.setText(Identidade.nomeDono());
        EditText campoJ = campo(c, "Texto do Jarvis", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        campoJ.setSingleLine(false);
        campoJ.setMinLines(4);
        campoJ.setMaxLines(12);
        campoJ.setTextSize(14);
        campoJ.setText(com.josias.jarvis.cerebro.Personalidade.lerArquivo());
        TextView resultado = texto("", 13, SUAVE);
        LinearLayout linha = new LinearLayout(this);
        Button salvarJ = botao("Salvar", true);
        salvarJ.setOnClickListener(v -> {
            boolean ok = Identidade.salvarDono(campoDono.getText().toString())
                    && com.josias.jarvis.cerebro.Personalidade.salvar(campoJ.getText().toString());
            campoDono.setText(Identidade.nomeDono());
            resultado.setText(ok ? "Salvo. Vale na próxima pergunta." : "Não consegui salvar.");
            resultado.setTextColor(ok ? VERDE : VERMELHO);
        });
        Button restaurarJ = botao("Voltar ao original", false);
        restaurarJ.setOnClickListener(v -> {
            boolean ok = com.josias.jarvis.cerebro.Personalidade.restaurar();
            if (ok) campoJ.setText(com.josias.jarvis.cerebro.Personalidade.lerArquivo());
            resultado.setText(ok ? "O Jarvis original voltou." : "Não consegui restaurar.");
            resultado.setTextColor(ok ? VERDE : VERMELHO);
        });
        LinearLayout.LayoutParams metade = new LinearLayout.LayoutParams(0, -2, 1);
        metade.rightMargin = dp(8);
        linha.addView(salvarJ, metade);
        linha.addView(restaurarJ, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(linha, cheio(dp(12)));
        c.addView(resultado, cheio(dp(8)));
    }

    /** Corrige, apaga ou (com l null) anota uma lembrança à mão. */
    private void editarLembranca(com.josias.jarvis.cerebro.Lembrancas.Lembranca l, Runnable depois) {
        EditText e = new EditText(this);
        e.setSingleLine(false);
        e.setMinLines(2);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        if (l != null) e.setText(l.texto);
        else e.setHint("Ex.: Josias toca violão desde os 15 anos.");
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this)
                .setTitle(l == null ? "Contar uma coisa para ela" : "Lembrança (" + com.josias.jarvis.cerebro.Lembrancas.quando(l.dia) + ")")
                .setView(e)
                .setPositiveButton("Salvar", (d, w) -> {
                    if (l == null) com.josias.jarvis.cerebro.Lembrancas.anotar(e.getText().toString());
                    else com.josias.jarvis.cerebro.Lembrancas.editar(l.id, e.getText().toString());
                    depois.run();
                })
                .setNegativeButton("Cancelar", null);
        if (l != null) b.setNeutralButton("Apagar", (d, w) -> { com.josias.jarvis.cerebro.Lembrancas.apagar(l.id); depois.run(); });
        b.show();
    }

    // ------------------------------------------------------------------ visão da tela (a Luna não enxerga imagem)
    private static final String[][] VISAO_PRESETS = {
            {"Gemini", com.josias.jarvis.cerebro.VisaoTela.URL_GEMINI, com.josias.jarvis.cerebro.VisaoTela.MODELO_GEMINI},
            {"Groq", "https://api.groq.com/openai/v1", com.josias.jarvis.cerebro.VisaoTela.MODELO_GROQ},
    };

    private void montarVisao(LinearLayout raiz) {
        LinearLayout c = cartao(raiz, "Visão da tela");
        c.addView(texto("A Luna não enxerga imagens. Quando uma tela não tem texto (jogo, foto, ícones sem nome) ou ela precisa "
                + "ver uma imagem, outro modelo com visão descreve o print e a Luna decide o que tocar. O Gemini (aistudio.google.com) "
                + "e o Groq (console.groq.com) dão chave grátis: escolha um, cole a chave e salve. A chave fica cifrada no celular. "
                + "Precisa da depuração sem fio pareada para tirar o print.", 13, SUAVE), cheio(dp(6)));
        TextView situacao = texto(com.josias.jarvis.cerebro.VisaoTela.situacao(), 14, TEXTO);
        c.addView(situacao, cheio(dp(8)));
        String[] salvo = com.josias.jarvis.cerebro.VisaoTela.salvo(this);
        EditText[] campos = new EditText[4];
        LinearLayout chips = new LinearLayout(this);
        c.addView(chips, cheio(dp(8)));
        campos[0] = campo(c, "Nome (ex.: Gemini)", InputType.TYPE_CLASS_TEXT);
        campos[1] = campo(c, "URL da API (a do Gemini ou outra compatível com a OpenAI)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        campos[2] = campo(c, "Modelo com visão (vazio = o padrão do Gemini ou do Groq)", InputType.TYPE_CLASS_TEXT);
        campos[3] = campo(c, "Chave da API", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        for (int i = 0; i < 4; i++) campos[i].setText(salvo[i]);
        for (String[] p : VISAO_PRESETS) {
            Button chip = botao(p[0], false);
            chip.setOnClickListener(v -> {
                boolean outro = !p[0].equals(campos[0].getText().toString().trim());
                campos[0].setText(p[0]); campos[1].setText(p[1]); campos[2].setText(p[2]);
                if (outro) campos[3].setText("");
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            chips.addView(chip, lp);
        }
        TextView resultado = texto("", 13, SUAVE);
        LinearLayout linha = new LinearLayout(this);
        Button salvar = botao("Salvar", true);
        salvar.setOnClickListener(v -> {
            com.josias.jarvis.cerebro.VisaoTela.salvar(this, campos[0].getText().toString(), campos[1].getText().toString(),
                    campos[2].getText().toString(), campos[3].getText().toString());
            situacao.setText(com.josias.jarvis.cerebro.VisaoTela.situacao());
            resultado.setText(campos[1].getText().toString().trim().isEmpty() ? "Apagado." : "Salvo. Toque em Testar para conferir a chave.");
            resultado.setTextColor(VERDE);
        });
        Button testar = botao("Testar", false);
        testar.setOnClickListener(v -> {
            String url = campos[1].getText().toString().trim();
            if (url.isEmpty()) { resultado.setText("Escolha o Gemini ou o Groq e cole a chave."); resultado.setTextColor(VERMELHO); return; }
            String modelo = campos[2].getText().toString().trim();
            com.josias.jarvis.cerebro.Provedor p = new com.josias.jarvis.cerebro.Provedor(campos[0].getText().toString(), url,
                    modelo.isEmpty() ? com.josias.jarvis.cerebro.VisaoTela.modeloPadrao(url, "") : modelo, campos[3].getText().toString(), "", "", "");
            resultado.setText("Mandando uma imagem de teste…");
            resultado.setTextColor(SUAVE);
            new Thread(() -> {
                String d = com.josias.jarvis.cerebro.VisaoTela.descrever(p, "teste do cartão: o que tem nesta tela?", imagemDeTeste());
                String falha = com.josias.jarvis.cerebro.VisaoTela.ultimaFalha;
                ui.post(() -> {
                    boolean ok = d != null;
                    resultado.setText(ok ? "Funcionou (" + com.josias.jarvis.cerebro.VisaoTela.modeloUsado(p) + "). Ela viu:\n" + (d.length() > 300 ? d.substring(0, 300) + "…" : d)
                            : "Não funcionou" + (falha == null ? "." : ": " + (falha.length() > 200 ? falha.substring(0, 200) : falha)));
                    resultado.setTextColor(ok ? VERDE : VERMELHO);
                });
            }, "visao-teste").start();
        });
        LinearLayout.LayoutParams metade = new LinearLayout.LayoutParams(0, -2, 1);
        metade.rightMargin = dp(8);
        linha.addView(salvar, metade);
        linha.addView(testar, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(linha, cheio(dp(12)));
        c.addView(resultado, cheio(dp(8)));
    }

    /** Uma tela de mentira (barra com título e um botão azul "Entrar") em JPEG base64, para o Testar do cartão de visão. */
    private static String imagemDeTeste() {
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(b);
        cv.drawColor(Color.WHITE);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF1E88E5);
        cv.drawRect(0, 0, 540, 110, p);
        cv.drawRoundRect(new android.graphics.RectF(120, 700, 420, 800), 30, 30, p);
        p.setColor(Color.WHITE);
        p.setTextSize(44);
        cv.drawText("Minha Loja", 30, 72, p);
        cv.drawText("Entrar", 205, 765, p);
        p.setColor(Color.BLACK);
        p.setTextSize(36);
        cv.drawText("Bem-vindo, Jorge!", 110, 400, p);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out);
        b.recycle();
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
    }

    private LinearLayout.LayoutParams cheio(int margemTopo) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = margemTopo;
        return lp;
    }

    private LinearLayout cartao(LinearLayout raiz, String titulo) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARTAO);
        g.setCornerRadius(dp(18));
        c.setBackground(g);
        TextView t = texto(titulo, 13, CIAN);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setAllCaps(true);
        t.setLetterSpacing(0.08f);
        c.addView(t, cheio(0));
        raiz.addView(c, cheio(dp(16)));
        cartoes.put(titulo, c);
        return c;
    }

    private Button botao(String t, boolean principal) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(principal ? FUNDO : CIAN);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(24));
        if (principal) g.setColor(CIAN); else { g.setColor(Color.TRANSPARENT); g.setStroke(dp(1), CIAN); }
        b.setBackground(g);
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private RadioButton radio(String tag, String rotulo) {
        RadioButton r = new RadioButton(this);
        r.setId(View.generateViewId());
        r.setTag(tag);
        r.setText(rotulo);
        r.setTextColor(TEXTO);
        r.setTextSize(15);
        return r;
    }

    private EditText campo(LinearLayout pai, String rotulo, int tipo) {
        pai.addView(texto(rotulo, 12, SUAVE), cheio(dp(10)));
        EditText e = new EditText(this);
        e.setInputType(tipo);
        e.setSingleLine(true);
        e.setTextColor(TEXTO);
        e.setHintTextColor(0xFF5A6B7D);
        e.setTextSize(15);
        pai.addView(e, cheio(0));
        return e;
    }
}
