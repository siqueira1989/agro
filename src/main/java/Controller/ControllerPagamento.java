package Controller;

import Model.Dao.PagamentoDAO;
import Util.DataUtil;
import com.google.gson.*;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;

/**
 * Servlet de PAGAMENTOS (comum a todos os tipos de funcionário).
 * URL: /ControllerPagamento
 *
 * GET  ?acao=listar&id={idpessoa}&periodo={YYYY-MM}
 * GET  ?acao=prazoclt&periodo={YYYY-MM}  → data-limite (5º dia útil do mês seguinte)
 * POST acao=registrar | excluir
 */
public class ControllerPagamento extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private PagamentoDAO dao;
    private final Gson gson = new Gson();

    @Override public void init() { dao = new PagamentoDAO(); }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        try (PrintWriter out = resp.getWriter()) {
            String acao = req.getParameter("acao");
            if ("prazoclt".equals(acao)) {
                String periodo = req.getParameter("periodo");
                if (!Model.Dao.PeriodoMes.valido(periodo)) { writeJson(resp, 400, false, "Período inválido: use AAAA-MM."); return; }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("ok", true);
                m.put("prazo", DataUtil.quintoDiaUtilProximoMes(periodo).toString());
                out.print(gson.toJson(m));
                return;
            }
            if ("listar".equals(acao)) {
                int id;
                try { id = Integer.parseInt(req.getParameter("id")); }
                catch (NumberFormatException e) { writeJson(resp, 400, false, "ID inválido."); return; }
                String periodo = req.getParameter("periodo");
                if (periodo != null && !periodo.isBlank() && !Model.Dao.PeriodoMes.valido(periodo)) {
                    writeJson(resp, 400, false, "Período inválido: use AAAA-MM."); return;
                }
                out.print(gson.toJson(dao.listar(id, periodo)));
                return;
            }
            writeJson(resp, 400, false, "Ação inválida.");
        } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerPagamento.class, "Falha tratada em ControllerPagamento.", e);
            writeJson(resp, 500, false, "Erro: " + cod);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        req.setCharacterEncoding(StandardCharsets.UTF_8.name());
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = req.getReader()) { String l; while ((l = r.readLine()) != null) sb.append(l); }
        JsonObject jo = gson.fromJson(sb.toString(), JsonObject.class);
        if (jo == null || !jo.has("acao")) { writeJson(resp, 400, false, "Ação não informada."); return; }
        try {
            switch (jo.get("acao").getAsString().toLowerCase()) {
                case "registrar" -> handleRegistrar(jo, resp);
                case "excluir"   -> handleExcluir(jo, resp);
                default -> writeJson(resp, 400, false, "Ação inválida.");
            }
        } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerPagamento.class, "Falha tratada em ControllerPagamento.", e);
            writeJson(resp, 500, false, "Erro interno: " + cod);
        }
    }

    private void handleRegistrar(JsonObject jo, HttpServletResponse resp) throws IOException, SQLException {
        int id = getInt(jo, "idpessoa");
        String periodo = getString(jo, "periodo");
        BigDecimal valor = getBD(jo, "valor");
        String forma = getString(jo, "forma");
        if (id == 0 || periodo == null || valor == null || valor.compareTo(BigDecimal.ZERO) <= 0 || forma == null) {
            writeJson(resp, 400, false, "Funcionário, período, valor e forma de pagamento são obrigatórios.");
            return;
        }
        forma = forma.trim().toUpperCase();
        // Bug 8: só as formas que o modal oferece (modalPagamento.jsp); antes aceitava "BITCOIN"
        if (!FORMAS.contains(forma)) {
            writeJson(resp, 400, false, "Forma de pagamento inválida: " + forma + ". Use " + String.join(", ", FORMAS) + ".");
            return;
        }
        if (!Model.Dao.PeriodoMes.valido(periodo)) {
            writeJson(resp, 400, false, "Período inválido: use AAAA-MM.");
            return;
        }
        // Tipo vem do cadastro (não da tela) e define a regra do líquido
        String tipoFunc = new Model.Dao.ValeFuncionarioDAO().tipoFuncionarioDaPessoa(id);
        if (tipoFunc == null) {
            writeJson(resp, 404, false, "Funcionário " + id + " não encontrado.");
            return;
        }
        valor = valor.setScale(2, java.math.RoundingMode.HALF_UP);
        // Bug 8: teto = líquido do período − já pago. Acima disso só como adiantamento confirmado na tela.
        boolean adiantamento = jo.has("adiantamento") && !jo.get("adiantamento").isJsonNull()
                && jo.get("adiantamento").getAsBoolean();
        BigDecimal liquido = new Service.LiquidoPagamentoService().liquido(id, periodo, tipoFunc);
        BigDecimal jaPago  = dao.somarPago(id, periodo).setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal disponivel = liquido.subtract(jaPago).max(BigDecimal.ZERO);
        if (valor.compareTo(disponivel) > 0 && !adiantamento) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", false);
            m.put("requerAdiantamento", true);
            m.put("liquido", liquido);
            m.put("jaPago", jaPago);
            m.put("disponivel", disponivel);
            m.put("msg", "Valor R$ " + brl(valor) + " acima do saldo do período: líquido R$ " + brl(liquido)
                    + " − já pago R$ " + brl(jaPago) + " = R$ " + brl(disponivel)
                    + ". Para pagar acima disso, registre como adiantamento.");
            resp.setContentType("application/json");
            resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
            resp.setStatus(409);
            try (PrintWriter out = resp.getWriter()) { out.print(gson.toJson(m)); }
            return;
        }
        String obs = getString(jo, "observacao");
        if (valor.compareTo(disponivel) > 0) {   // adiantamento confirmado: fica marcado na observação
            obs = "[ADIANTAMENTO acima do saldo de R$ " + brl(disponivel) + "]" + (isBlank(obs) ? "" : " " + obs.trim());
        }
        // Validação de dados bancários por forma
        if ("TRANSFERENCIA".equals(forma)) {
            if (isBlank(getString(jo, "banco")) || isBlank(getString(jo, "agencia")) || isBlank(getString(jo, "conta"))) {
                writeJson(resp, 400, false, "Para transferência informe banco, agência e conta.");
                return;
            }
        }
        if ("PIX".equals(forma) && isBlank(getString(jo, "chavepix"))) {
            writeJson(resp, 400, false, "Para PIX informe a chave.");
            return;
        }
        LocalDate dataPg = null;
        String dp = getString(jo, "datapagamento");
        if (dp != null && !dp.isBlank()) dataPg = LocalDate.parse(dp);

        dao.registrar(id, periodo, tipoFunc, valor, forma,
                getString(jo, "banco"), getString(jo, "agencia"), getString(jo, "conta"),
                getString(jo, "chavepix"), dataPg, obs);
        writeJson(resp, 200, true, adiantamento && obs != null && obs.startsWith("[ADIANTAMENTO")
                ? "Adiantamento registrado." : "Pagamento registrado.");
    }

    /** Formas oferecidas em modalPagamento.jsp (#pgForma). Mudou lá, mude aqui. */
    private static final List<String> FORMAS = List.of("PIX", "TRANSFERENCIA", "DINHEIRO", "CHEQUE");

    private static String brl(BigDecimal v) {
        java.text.NumberFormat nf = java.text.NumberFormat.getNumberInstance(new Locale("pt", "BR"));
        nf.setMinimumFractionDigits(2); nf.setMaximumFractionDigits(2);
        return nf.format(v != null ? v : BigDecimal.ZERO);
    }

    private void handleExcluir(JsonObject jo, HttpServletResponse resp) throws IOException, SQLException {
        int id = getInt(jo, "idpagamento");
        if (id == 0) { writeJson(resp, 400, false, "ID obrigatório."); return; }
        dao.excluir(id);
        writeJson(resp, 200, true, "Pagamento excluído.");
    }

    /* helpers */
    private void writeJson(HttpServletResponse resp, int status, boolean ok, String msg) throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.setStatus(status);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", ok); m.put("msg", msg);
        try (PrintWriter out = resp.getWriter()) { out.print(gson.toJson(m)); }
    }
    private boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
    private int getInt(JsonObject jo, String k) {
        try { return jo.has(k) && !jo.get(k).isJsonNull() ? jo.get(k).getAsInt() : 0; } catch (Exception e) { return 0; }
    }
    private BigDecimal getBD(JsonObject jo, String k) {
        try { return jo.has(k) && !jo.get(k).isJsonNull() ? jo.get(k).getAsBigDecimal() : null; } catch (Exception e) { return null; }
    }
    private String getString(JsonObject jo, String k) {
        return jo.has(k) && !jo.get(k).isJsonNull() ? jo.get(k).getAsString() : null;
    }
}
