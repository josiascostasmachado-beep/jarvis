package com.josias.jarvis.cerebro;

import org.json.JSONObject;

/**
 * Uma ação que o modelo devolve ao agente de tela, em JSON. {@link #interpretar} aceita o JSON puro, dentro de
 * cercas de código (```json) ou no meio de texto, e confere os campos; o que vier errado vira {@link #erro}
 * (o agente devolve o erro ao modelo em vez de executar um palpite).
 */
public final class Acao {
    public static final String ABRIR_APP = "abrir_app", TOCAR = "tocar", TOCAR_XY = "tocar_xy", DIGITAR = "digitar", ROLAR = "rolar",
            VOLTAR = "voltar", INICIO = "inicio", ESPERAR = "esperar", ENTER = "enter", CONCLUIR = "concluir",
            LER = "ler", SEGURAR = "segurar", VER = "ver";

    public String tipo = "";
    public int indice = -1;              // tocar, segurar, ler, digitar (campo opcional)
    public String texto = "";            // digitar
    public boolean substituir = false;   // digitar: apaga o que está no campo antes (editar em vez de acrescentar)
    public String app = "";              // abrir_app
    public String direcao = "";          // rolar: "baixo", "cima", "esquerda" ou "direita"
    public int segundos = 2;             // esperar (1 a 10)
    public String resposta = "";         // concluir
    public boolean sucesso = true;       // concluir
    public boolean sensivel = false;     // o modelo marcou: manda, paga, apaga ou posta
    public String alvo = "";             // tocar_xy: o que está sendo tocado (obrigatório, para a confirmação)
    public int x = -1, y = -1;           // tocar_xy: 0 a 1000 na imagem
    /** Não nulo: a resposta do modelo não vale; é o motivo, em português. */
    public String erro;

    Acao() { }

    static Acao invalida(String motivo) { Acao a = new Acao(); a.erro = motivo; return a; }

    /** O primeiro objeto JSON de {@code s} (chaves dentro de textos não contam), ou null. */
    static String primeiroObjeto(String s) {
        int ini = s.indexOf('{');
        while (ini >= 0) {
            int nivel = 0; boolean dentro = false, escape = false;
            for (int i = ini; i < s.length(); i++) {
                char c = s.charAt(i);
                if (dentro) {
                    if (escape) escape = false;
                    else if (c == '\\') escape = true;
                    else if (c == '"') dentro = false;
                } else if (c == '"') dentro = true;
                else if (c == '{') nivel++;
                else if (c == '}' && --nivel == 0) return s.substring(ini, i + 1);
            }
            ini = s.indexOf('{', ini + 1);  // objeto que não fechou: tenta o próximo
        }
        return null;
    }

    private static String nome(String bruto) {
        String t = Texto.normalizar(bruto).replace(' ', '_');
        switch (t) {
            case "abrir_app": case "abrir": case "open_app": case "open": case "abre_app": return ABRIR_APP;
            case "tocar": case "toque": case "clicar": case "clique": case "tap": case "click": return TOCAR;
            case "tocar_xy": case "tocar_coordenada": case "tap_xy": return TOCAR_XY;
            case "digitar": case "escrever": case "type": case "digite": return DIGITAR;
            case "rolar": case "role": case "scroll": case "deslizar": return ROLAR;
            case "voltar": case "back": case "volte": return VOLTAR;
            case "inicio": case "home": case "tela_inicial": return INICIO;
            case "esperar": case "aguardar": case "wait": case "espere": return ESPERAR;
            case "enter": case "buscar": case "pesquisar": case "submit": return ENTER;
            case "concluir": case "fim": case "done": case "finish": case "finalizar": case "terminar": return CONCLUIR;
            case "ler": case "ler_texto": case "leia": case "read": return LER;
            case "ver": case "olhar": case "ver_tela": case "olhar_tela": case "print": case "screenshot": case "look": return VER;
            case "segurar": case "toque_longo": case "tocar_e_segurar": case "pressionar": case "long_press": case "long_click": return SEGURAR;
            default: return "";
        }
    }

    private static int inteiro(Object v, int padrao) {
        if (v == null || JSONObject.NULL.equals(v)) return padrao;
        if (v instanceof Number) return ((Number) v).intValue();
        String s = v.toString().replaceAll("[^0-9-]", "");
        try { return s.isEmpty() ? padrao : Integer.parseInt(s); } catch (NumberFormatException e) { return padrao; }
    }

    /** Lê a resposta do modelo. Nunca devolve null; confira {@link #erro}. */
    public static Acao interpretar(String resposta) {
        if (resposta == null || resposta.trim().isEmpty()) return invalida("a resposta veio vazia");
        String json = primeiroObjeto(resposta.replace("```json", "```"));
        if (json == null) return invalida("não achei um objeto JSON na resposta");
        JSONObject o;
        try { o = new JSONObject(json); } catch (org.json.JSONException e) { return invalida("JSON inválido: " + e.getMessage()); }
        Acao a = new Acao();
        a.tipo = nome(o.optString("acao", o.optString("action", o.optString("tipo", ""))));
        if (a.tipo.isEmpty()) return invalida("campo \"acao\" ausente ou desconhecido (use abrir_app, tocar, segurar, ler, ver, digitar, rolar, voltar, inicio, esperar, enter ou concluir)");
        a.sensivel = o.optBoolean("sensivel", false);
        switch (a.tipo) {
            case ABRIR_APP:
                a.app = o.optString("app", o.optString("nome", "")).trim();
                if (a.app.isEmpty()) return invalida("abrir_app precisa do campo \"app\"");
                break;
            case TOCAR: case SEGURAR: case LER:
                a.indice = inteiro(o.opt("indice"), inteiro(o.opt("index"), -1));
                if (a.indice < 1) return invalida(a.tipo + " precisa do campo \"indice\" (o número entre colchetes)");
                break;
            case TOCAR_XY:
                a.x = inteiro(o.opt("x"), -1); a.y = inteiro(o.opt("y"), -1);
                a.alvo = o.optString("alvo", "").trim();
                if (a.x < 0 || a.x > 1000 || a.y < 0 || a.y > 1000) return invalida("tocar_xy precisa de x e y entre 0 e 1000");
                if (a.alvo.isEmpty()) return invalida("tocar_xy precisa do campo \"alvo\" (o que você está tocando)");
                break;
            case DIGITAR:
                if (!o.has("texto") || JSONObject.NULL.equals(o.opt("texto"))) return invalida("digitar precisa do campo \"texto\"");
                a.texto = o.optString("texto");
                a.indice = inteiro(o.opt("indice"), -1);
                a.substituir = o.optBoolean("substituir", o.optBoolean("apagar_antes", false));
                break;
            case ROLAR: {
                String d = Texto.normalizar(o.optString("direcao", o.optString("direction", "baixo")));
                if (d.equals("baixo") || d.equals("down") || d.equals("descer") || d.equals("desce")) a.direcao = "baixo";
                else if (d.equals("cima") || d.equals("up") || d.equals("subir") || d.equals("sobe")) a.direcao = "cima";
                else if (d.equals("esquerda") || d.equals("left")) a.direcao = "esquerda";
                else if (d.equals("direita") || d.equals("right")) a.direcao = "direita";
                else return invalida("rolar precisa de \"direcao\": baixo, cima, esquerda ou direita");
                break;
            }
            case ESPERAR:
                a.segundos = Math.max(1, Math.min(10, inteiro(o.opt("segundos"), 2)));
                break;
            case CONCLUIR:
                a.resposta = o.optString("resposta", o.optString("mensagem", "")).trim();
                a.sucesso = o.optBoolean("sucesso", true);
                if (a.resposta.isEmpty()) a.resposta = a.sucesso ? "Pronto." : "Não consegui terminar.";
                break;
            default: break;  // voltar, inicio, enter, ver
        }
        return a;
    }

    /** Linha curta do que foi feito, para o histórico mandado ao modelo. */
    @Override public String toString() {
        switch (tipo) {
            case ABRIR_APP: return "abrir_app " + app;
            case TOCAR: return "tocar [" + indice + "]";
            case SEGURAR: return "segurar [" + indice + "]";
            case LER: return "ler [" + indice + "]";
            case TOCAR_XY: return "tocar_xy (" + x + "," + y + ") " + alvo;
            case DIGITAR: return (substituir ? "reescrever \"" : "digitar \"") + texto + "\"" + (indice > 0 ? " no campo [" + indice + "]" : "");
            case ROLAR: return "rolar " + direcao;
            case ESPERAR: return "esperar " + segundos + "s";
            default: return tipo;
        }
    }
}
