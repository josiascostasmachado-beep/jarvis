package com.josias.jarvis.cerebro;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/** Motor genérico de "aprender o caminho e repetir rápido". Porta de core/aprendizado.py.
 *  Receita (em mapas_apps.json): passos esperar/rolar e um toque final com confirmação pelo foco. */
public final class Aprendizado {
    static final String TAG = "Aprendizado";
    static final String NAO_VOLTOU = "Não consegui voltar à tela inicial do app; busca cancelada.";

    /** Como reconhecer, na recuperação, o ponto de partida de uma receita. */
    public static final class TelaBase {
        final String pacote; final Function<List<Controle.Elemento>, Boolean> reconhecer;
        final Function<List<Controle.Elemento>, Controle.Elemento> atalho; final int maxVoltas; final String mensagemCancelado;
        public TelaBase(String pacote, Function<List<Controle.Elemento>, Boolean> reconhecer,
                        Function<List<Controle.Elemento>, Controle.Elemento> atalho, String mensagemCancelado) {
            this.pacote = pacote; this.reconhecer = reconhecer; this.atalho = atalho; this.maxVoltas = 5;
            this.mensagemCancelado = mensagemCancelado != null ? mensagemCancelado : NAO_VOLTOU;
        }
    }

    private final Ponte p;

    public Aprendizado(Ponte p) { this.p = p; }

    private List<Runnable> passosParaAcoes(JSONArray passos, int ate) throws JSONException {
        List<Runnable> out = new ArrayList<>();
        for (int i = 0; i < ate; i++) {
            JSONObject passo = passos.getJSONObject(i);
            String acao = passo.getString("acao");
            if (acao.equals("esperar")) {
                long ms = (long) (passo.getDouble("segundos") * 1000);
                out.add(() -> Ponte.dormir(ms));
            } else if (acao.equals("rolar")) {
                String dir = passo.getString("direcao");
                int vezes = passo.getInt("vezes");
                long pausa = (long) (passo.getDouble("pausa") * 1000);
                out.add(() -> { for (int k = 0; k < vezes; k++) { p.rolar1(dir); Ponte.dormir(pausa); } });
            } else throw new JSONException("ação desconhecida na receita: " + acao);
        }
        return out;
    }

    private boolean receitaValida(JSONObject r) {
        try {
            JSONArray passos = r.getJSONArray("passos");
            JSONObject toque = passos.getJSONObject(passos.length() - 1);
            passosParaAcoes(passos, passos.length() - 1);
            return toque.getString("acao").equals("tocar") && toque.has("x") && toque.has("y")
                    && r.getJSONObject("confirmacao").getString("tipo").equals("foco_contem");
        } catch (Exception e) { return false; }
    }

    private int totalRolagens(JSONObject r, String direcao) {
        int t = 0;
        JSONArray ps = r.optJSONArray("passos");
        for (int i = 0; ps != null && i < ps.length(); i++) {
            JSONObject o = ps.optJSONObject(i);
            if ("rolar".equals(o.optString("acao")) && direcao.equals(o.optString("direcao"))) t += o.optInt("vezes");
        }
        return t;
    }

    private Ponte.Toque tocar(JSONObject r, String nome, int x, int y, List<Runnable> antes) throws JSONException {
        JSONObject c = r.getJSONObject("confirmacao");
        return p.tocarEEsperarFoco(nome, x, y, antes, c.getString("valor"), c.getInt("limite"), c.getString("sucesso"), c.getString("falha"));
    }

    /** Aperta voltar até a tela base aparecer. Devolve os elementos da base, ou null se não chegou. */
    List<Controle.Elemento> voltarParaBase(TelaBase base, String foco, JSONObject confirmacao) {
        String destino = confirmacao != null && "foco_contem".equals(confirmacao.optString("tipo")) ? confirmacao.optString("valor") : null;
        for (int volta = 0; volta <= base.maxVoltas; volta++) {
            if (foco.isEmpty()) foco = p.c.foco();
            if (!foco.isEmpty() && !foco.startsWith(base.pacote + "/")) return null;  // saiu do app
            if (!(destino != null && foco.contains(destino))) {
                List<Controle.Elemento> els;
                try { els = p.lerTela(); } catch (RuntimeException e) { els = new ArrayList<>(); }
                if (base.reconhecer.apply(els)) return els;
            }
            if (volta < base.maxVoltas) { p.c.voltar(); Ponte.dormir(1000); }
            foco = "";
        }
        return null;
    }

    /** {estado "ok"|"buscar"|"cancelar", mensagem, receita nova ou null} */
    private Object[] repetir(JSONObject receita, TelaBase base) throws JSONException {
        JSONArray passos = receita.getJSONArray("passos");
        JSONObject toque = passos.getJSONObject(passos.length() - 1);
        List<Runnable> antes = passosParaAcoes(passos, passos.length() - 1);
        Ponte.Toque t = tocar(receita, "posição salva no mapa", toque.getInt("x"), toque.getInt("y"), antes);
        if (t.ok) return new Object[]{"ok", t.mensagem, receita};
        Log.i(TAG, "mapa: " + t.mensagem);
        if (base == null) return new Object[]{"buscar", t.mensagem, null};
        List<Controle.Elemento> els = voltarParaBase(base, t.foco, receita.getJSONObject("confirmacao"));
        if (els != null) {
            Controle.Elemento visivel = base.atalho != null ? base.atalho.apply(els) : null;
            if (visivel == null) return new Object[]{"buscar", t.mensagem, null};
            Ponte.Toque t2 = tocar(receita, visivel.texto, visivel.x, visivel.y, new ArrayList<>());
            if (t2.ok) {
                JSONObject nova = new JSONObject(receita.toString());
                JSONArray ps = nova.getJSONArray("passos");
                ps.put(ps.length() - 1, new JSONObject().put("acao", "tocar").put("x", visivel.x).put("y", visivel.y));
                return new Object[]{"ok", t2.mensagem, nova};
            }
            Log.i(TAG, "mapa: " + t2.mensagem);
            if (voltarParaBase(base, t2.foco, receita.getJSONObject("confirmacao")) != null) return new Object[]{"buscar", t2.mensagem, null};
        }
        return new Object[]{"cancelar", base.mensagemCancelado, null};
    }

    /** Repete a receita salva; sem ela, ou se falhar, usa a busca lenta e aprende. {deu certo, mensagem} */
    public Object[] executarReceita(String chave, Supplier<Object[]> passosLentos, TelaBase base) {
        JSONObject receita = Mapas.carregar(chave);
        if (receita != null && !receitaValida(receita)) { Log.i(TAG, "receita inválida em " + chave + "; ignorada"); receita = null; }
        try {
            if (receita != null) {
                Object[] r = repetir(receita, base);
                String estado = (String) r[0];
                if (estado.equals("ok")) {
                    JSONObject nova = (JSONObject) r[2];
                    if (!nova.toString().equals(receita.toString())) Mapas.salvar(chave, nova);
                    return new Object[]{true, r[1]};
                }
                if (estado.equals("cancelar")) return new Object[]{false, r[1]};
                int subir = totalRolagens(receita, "baixo");
                Log.i(TAG, "o alvo não está onde o mapa indica; voltando ao topo e buscando");
                if (subir > 0) p.rolarVarias("cima", subir + 1);
            }
        } catch (JSONException e) {
            Log.w(TAG, "receita com erro: " + e);
        }
        Object[] lento = passosLentos.get();
        if (lento[1] == null) return new Object[]{false, lento[0]};
        Mapas.salvar(chave, (JSONObject) lento[1]);
        return new Object[]{true, lento[0]};
    }
}
