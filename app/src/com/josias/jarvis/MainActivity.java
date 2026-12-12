package com.josias.jarvis;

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
 * Tela do Jarvis (ícone na gaveta de apps): ligar/desligar o serviço (o Jarvis roda inteiro dentro do app,
 * sem Termux), escolher a API da conversa e liberar o que ele precisa (acessibilidade, notificações...).
 * A API escolhida fica nas preferências "api" e o cérebro (cerebro/Conversa.java) a lê a cada pergunta.
 */
public class MainActivity extends Activity {
    static final String PREFS_API = "api";
    static final long ESPERA_LIGAR_MS = 8000;

    private static final int FUNDO = 0xFF060B14, CARTAO = 0xFF0E1A2A, CIAN = 0xFF3DD9FF, TEXTO = 0xFFE6EEF6,
            SUAVE = 0xFFA9BDD1, AMBAR = 0xFFFFB547, VERDE = 0xFF7CF0B0, VERMELHO = 0xFFFF6B6B;

    /** Provedores prontos (todos com API compatível com OpenAI): nome, URL base, modelo sugerido. O modelo é editável. */
    private static final String[][] PRESETS = {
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
    private EditText campoNome, campoUrl, campoModelo, campoChave;
    private long pedidoLigarEm = 0, pedidoDesligarEm = 0;
    private boolean atualizandoEscuta = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = getSharedPreferences(PREFS_API, MODE_PRIVATE);
        getWindow().setStatusBarColor(FUNDO);
        getWindow().setNavigationBarColor(FUNDO);

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setPadding(dp(18), dp(22), dp(18), dp(28));
        ScrollView rolagem = new ScrollView(this);
        rolagem.setBackgroundColor(FUNDO);
        rolagem.addView(raiz);
        setContentView(rolagem);

        TextView titulo = texto("Jarvis", 30, TEXTO);
        titulo.setTypeface(Typeface.DEFAULT_BOLD);
        raiz.addView(titulo);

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
        escuta.setText("Escutar a palavra \"Jarvis\"");
        escuta.setTextColor(TEXTO);
        escuta.setTextSize(15);
        escuta.setOnCheckedChangeListener((v, marcado) -> {
            if (atualizandoEscuta) return;
            JarvisService s = JarvisService.instancia;
            if (s != null) s.definirEscuta(marcado);
        });
        ativ.addView(escuta, cheio(dp(10)));

        // ---- API da conversa
        LinearLayout cartaoApi = cartao(raiz, "Cérebro da conversa");
        cartaoApi.addView(texto("Ações (abrir app, wifi, mídia) continuam no celular. Isto escolhe quem responde as perguntas.", 13, SUAVE));
        uso = new RadioGroup(this);
        uso.addView(radio("local", "Só o modelo do celular (opcional, ainda não incluído)"));
        uso.addView(radio("complexas", "API só nas perguntas difíceis"));
        uso.addView(radio("nuvem", "API em todas as perguntas"));
        cartaoApi.addView(uso, cheio(dp(8)));

        cartaoApi.addView(texto("Provedor (toque para trocar; a chave de cada um fica guardada)", 13, SUAVE), cheio(dp(12)));
        LinearLayout linhaPresets = new LinearLayout(this);
        for (String[] p : PRESETS) {
            Button chip = botao(p[0], false);
            chip.setOnClickListener(v -> carregarPerfil(p[0]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            linhaPresets.addView(chip, lp);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(linhaPresets);
        cartaoApi.addView(hs, cheio(dp(6)));

        campoNome = campo(cartaoApi, "Nome", InputType.TYPE_CLASS_TEXT);
        campoUrl = campo(cartaoApi, "URL base (termina em /v1 ou /openai)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        campoModelo = campo(cartaoApi, "Modelo", InputType.TYPE_CLASS_TEXT);
        campoChave = campo(cartaoApi, "Chave da API", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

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

        // ---- configuração (uma vez)
        LinearLayout conf = cartao(raiz, "Configuração");
        permissoes = texto("", 14, TEXTO);
        conf.addView(permissoes);
        Button pedir = botao("Conceder permissões", false);
        pedir.setOnClickListener(v -> pedirPermissoes());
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

        carregarTela();
        if (getIntent() != null && getIntent().getBooleanExtra("ligar", false)) ui.post(this::ligar);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent dados) {
        super.onActivityResult(req, res, dados);
        if (req != 77 || res != RESULT_OK || dados == null || dados.getData() == null) return;
        String msg;
        try (InputStream in = getContentResolver().openInputStream(dados.getData())) {
            int n = com.josias.jarvis.cerebro.Armazem.importarZip(in);
            msg = n + " arquivo(s) importado(s).";
        } catch (Exception e) { msg = "Falha ao importar: " + e.getMessage(); }
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onNewIntent(Intent it) {
        super.onNewIntent(it);
        if (it != null && it.getBooleanExtra("ligar", false)) ui.post(this::ligar);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(atualizar);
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
                status.setText(pausada ? "● Ligado (escuta pausada)" : "● Ligado, esperando \"Jarvis\"");
                status.setTextColor(pausada ? AMBAR : VERDE);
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
            ui.postDelayed(this, 1000);
        }
    };

    /** O que ainda falta liberar para o Jarvis funcionar por inteiro ("" se está tudo certo). */
    private String faltaAlgo() {
        if (JarvisAcessibilidade.instancia == null) return "Falta ligar a acessibilidade do Jarvis (abaixo): sem ela eu não vejo nem toco na tela.";
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "Falta a permissão do microfone.";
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
            pedirPermissoes();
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

    private void pedirPermissoes() {
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
        if (!Settings.canDrawOverlays(this)) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        }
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
        campoChave.setText(api.getString("chave", ""));
        if (api.getString("nome", "").isEmpty()) carregarPerfil("Gemini");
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
        campoChave.setText(p != null ? p.optString("chave") : "");
        resultadoTeste.setText(p != null ? "Perfil salvo de " + nome + ". Toque em Salvar e usar para trocar." : "Preencha a chave de " + nome + ".");
        resultadoTeste.setTextColor(SUAVE);
    }

    private JSONObject perfis() {
        try { return new JSONObject(api.getString("perfis", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    private void salvar() {
        String u = usoEscolhido();
        String nome = campoNome.getText().toString().trim();
        String url = campoUrl.getText().toString().trim();
        String modelo = campoModelo.getText().toString().trim();
        String chave = campoChave.getText().toString().trim();
        if (!"local".equals(u) && (url.isEmpty() || modelo.isEmpty())) {
            mostrarResultado("Preencha a URL e o modelo, ou escolha \"Só o modelo do celular\".", VERMELHO);
            return;
        }
        JSONObject perfis = perfis();
        try {
            if (!nome.isEmpty()) perfis.put(nome, new JSONObject().put("url", url).put("modelo", modelo).put("chave", chave));
        } catch (Exception e) { }
        api.edit().putString("uso", u).putString("nome", nome).putString("url", url).putString("modelo", modelo)
                .putString("chave", chave).putString("perfis", perfis.toString()).apply();
        mostrarResultado("local".equals(u) ? "Salvo: conversa só no celular."
                : "Salvo: " + (nome.isEmpty() ? modelo : nome) + " vale a partir da próxima pergunta.", VERDE);
    }

    private String usoEscolhido() {
        View v = uso.findViewById(uso.getCheckedRadioButtonId());
        return v != null ? String.valueOf(v.getTag()) : "local";
    }

    /** Uma pergunta curta à API, com o que está nos campos (sem salvar). */
    private void testar() {
        String url = campoUrl.getText().toString().trim().replaceAll("/+$", "") + "/chat/completions";
        String modelo = campoModelo.getText().toString().trim();
        String chave = campoChave.getText().toString().trim();
        if (!url.startsWith("https://")) {
            mostrarResultado("O teste daqui só funciona com https. Endereço http manda a chave sem criptografia pela internet.", AMBAR);
            return;
        }
        mostrarResultado("Testando…", SUAVE);
        new Thread(() -> {
            String r;
            int cor = VERMELHO;
            long t0 = SystemClock.elapsedRealtime();
            HttpURLConnection c = null;
            try {
                JSONObject corpo = new JSONObject().put("model", modelo).put("max_tokens", 300)
                        .put("messages", new org.json.JSONArray().put(new JSONObject().put("role", "user")
                                .put("content", "Responda só: ok")));
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(30000);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                if (!chave.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + chave);
                try (OutputStream o = c.getOutputStream()) { o.write(corpo.toString().getBytes(StandardCharsets.UTF_8)); }
                int cod = c.getResponseCode();
                String resp = ler(cod < 400 ? c.getInputStream() : c.getErrorStream());
                if (cod == 200) {
                    String txt = new JSONObject(resp).getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("message").optString("content", "").trim();
                    r = "Funcionou em " + (SystemClock.elapsedRealtime() - t0) + " ms: \"" + txt + "\"";
                    cor = VERDE;
                } else {
                    r = "Erro " + cod + (cod == 401 || cod == 403 ? " (chave inválida?)" : cod == 404 ? " (URL ou modelo errado?)"
                            : cod == 429 ? " (limite da conta atingido)" : "") + ": " + resp.substring(0, Math.min(200, resp.length()));
                }
            } catch (Exception e) {
                r = "Falhou: " + e.getMessage();
            } finally {
                if (c != null) c.disconnect();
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

    private TextView statusCodigo;

    private void mostrarCodigo(String erro) {
        if (erro != null) { statusCodigo.setText(erro); statusCodigo.setTextColor(VERMELHO); return; }
        if (!com.josias.jarvis.cerebro.CodigoVoz.ativo()) { statusCodigo.setText("○ Sem código: só o toque em Confirmar"); statusCodigo.setTextColor(SUAVE); }
        else if (com.josias.jarvis.cerebro.CodigoVoz.travado()) { statusCodigo.setText("Travado depois de 3 erros: cadastre um novo"); statusCodigo.setTextColor(AMBAR); }
        else { statusCodigo.setText("● Código cadastrado"); statusCodigo.setTextColor(VERDE); }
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
