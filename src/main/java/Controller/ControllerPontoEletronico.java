package Controller;

import Model.Dao.*;
import Model.Model.*;
import Service.FolhaCalculoService;
import Util.EmailUtil;
import Util.PostgresConnection;
import com.google.gson.*;
import com.google.gson.reflect.TypeToken;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import jakarta.servlet.*;

import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;

@WebServlet("/ControllerPontoEletronico")
public class ControllerPontoEletronico extends HttpServlet {

    private static final DateTimeFormatter FMT_DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter FMT_TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final Gson gson = new GsonBuilder()
            .registerTypeAdapter(LocalDate.class,
                    (JsonSerializer<LocalDate>) (s, t, ctx) -> new JsonPrimitive(s.toString()))
            .registerTypeAdapter(LocalTime.class,
                    (JsonSerializer<LocalTime>) (s, t, ctx) -> new JsonPrimitive(
                            s.format(FMT_TIME)))
            .create();

    private final PontoEletronicoDAO pontoDAO  = new PontoEletronicoDAO();
    private final FaltaFuncionarioDAO faltaDAO = new FaltaFuncionarioDAO();
    private final ValeFuncionarioDAO  valeDAO  = new ValeFuncionarioDAO();
    private final FolhaCalculoService svc      = new FolhaCalculoService();
    private final Service.PontoValidacaoService validacao = new Service.PontoValidacaoService();

    // ── GET — retorna JSON para o frontend ───────────────────────────────────
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-cache");

        String tipo      = req.getParameter("tipo");
        String idStr     = req.getParameter("idfuncionario");
        String periodo   = req.getParameter("periodo");
        PrintWriter out  = resp.getWriter();

        try {
            if ("funcionarios".equals(tipo)) {
                out.write(gson.toJson(listarFuncionariosAtivos()));
                return;
            }

            int id = (idStr != null && !idStr.isBlank()) ? Integer.parseInt(idStr) : 0;
            if (periodo == null || periodo.isBlank())
                periodo = YearMonth.now().toString();  // YYYY-MM
            // Bug 25: período fora de AAAA-MM estourava YearMonth.parse → 500
            if (!PeriodoMes.valido(periodo)) {
                resp.setStatus(400);
                out.write("{\"ok\":false,\"msg\":\"Período inválido: use AAAA-MM.\"}");
                return;
            }

            switch (String.valueOf(tipo)) {
                case "pontos"     -> out.write(gson.toJson(pontoDAO.listarPorMes(id, periodo)));
                case "faltas"     -> out.write(gson.toJson(faltaDAO.listarPorMes(id, periodo)));
                case "vales"      -> out.write(gson.toJson(valeDAO.listarPorMes(id, periodo)));
                case "fechamento" -> {
                    FechamentoFolha f = svc.buscar(id, periodo);
                    out.write(f != null ? gson.toJson(f) : "null");
                }
                default -> {
                    resp.setStatus(400);
                    out.write("{\"ok\":false,\"msg\":\"Parâmetro tipo inválido.\"}");
                }
            }
        } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerPontoEletronico.class, "Falha tratada em ControllerPontoEletronico.", e);
            resp.setStatus(500);
            out.write("{\"ok\":false,\"msg\":\"Erro interno: " + esc(cod) + "\"}");
        }
    }

    // ── POST — ações de escrita ───────────────────────────────────────────────
    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        resp.setContentType("application/json;charset=UTF-8");
        PrintWriter out = resp.getWriter();

        try {
            JsonObject body = JsonParser.parseReader(req.getReader()).getAsJsonObject();
            String acao = body.get("acao").getAsString();

            switch (acao) {
                case "registrar_ponto"    -> out.write(gson.toJson(registrarPonto(body)));
                case "salvar_ponto_manual"-> out.write(gson.toJson(salvarPontoManual(body, req)));
                case "editar_ponto"       -> out.write(gson.toJson(editarPonto(body, req)));
                case "excluir_ponto"      -> out.write(gson.toJson(excluirPonto(body)));
                case "registrar_falta"    -> out.write(gson.toJson(registrarFalta(body)));
                case "excluir_falta"      -> out.write(gson.toJson(excluirFalta(body)));
                case "registrar_vale"     -> out.write(gson.toJson(registrarVale(body)));
                case "excluir_vale"       -> out.write(gson.toJson(excluirVale(body)));
                case "fechar_folha"       -> out.write(gson.toJson(fecharFolha(body)));
                default -> {
                    resp.setStatus(400);
                    out.write("{\"ok\":false,\"msg\":\"Ação desconhecida: " + esc(acao) + "\"}");
                }
            }
        } catch (EntradaInvalida ei) {
            // Bugs 6, 22 e 26 (E2E 09/12/2026): regra de negócio → 400 com a mensagem, nada gravado.
            resp.setStatus(ei.status);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ok", false);
            r.put("msg", ei.getMessage());
            r.put("requerNoturno", ei.requerNoturno);
            out.write(gson.toJson(r));
        } catch (Service.ValeRegras.Recusa rv) {
            resp.setStatus(rv.status);
            out.write(gson.toJson(Map.of("ok", false, "msg", rv.getMessage())));
        } catch (Service.PontoValidacaoService.Bloqueio bl) {
            // V40: falta motivo (dia de folga, 400) ou há alertas a confirmar (409) — nada foi gravado.
            resp.setStatus(bl.status);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ok", false);
            r.put("msg", bl.getMessage());
            r.put("requerMotivo", bl.requerMotivo);
            r.put("requerConfirmacao", bl.status == 409);
            r.put("avisos", bl.avisos);
            out.write(gson.toJson(r));
        } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerPontoEletronico.class, "Falha tratada em ControllerPontoEletronico.", e);
            resp.setStatus(500);
            out.write("{\"ok\":false,\"msg\":\"Erro: " + esc(cod) + "\"}");
        }
    }

    // ── handlers ─────────────────────────────────────────────────────────────

    /**
     * Registra uma marcação usando o horário ATUAL do servidor.
     * campo: entrada1 | saida1 | entrada2 | saida2
     */
    private Map<String, Object> registrarPonto(JsonObject b) throws Exception {
        int       id    = b.get("idfuncionario").getAsInt();
        String    campo = b.get("campo").getAsString();
        LocalDate data  = b.has("dataregistro")
                ? LocalDate.parse(b.get("dataregistro").getAsString())
                : LocalDate.now();
        LocalTime hora  = b.has("hora") && !b.get("hora").isJsonNull()
                ? LocalTime.parse(b.get("hora").getAsString())
                : LocalTime.now().withSecond(0).withNano(0);

        // V40: escala 5x2 / jornada vigente (só CLT com escala; sem escala não valida)
        PontoEletronico hip = pontoDAO.buscarPorDia(id, data);
        if (hip == null) { hip = new PontoEletronico(); hip.setIdFuncionario(id); hip.setDataRegistro(data); }
        hip = copia(hip);
        switch (campo) {
            case "entrada1" -> hip.setEntrada1(hora);
            case "saida1"   -> hip.setSaida1(hora);
            case "entrada2" -> hip.setEntrada2(hora);
            case "saida2"   -> hip.setSaida2(hora);
            default -> throw new EntradaInvalida(400, "Campo de marcação inválido: " + campo + ".", false);
        }
        recusarSeFalta(id, data);
        conferirHorarios(hip, b);
        Service.PontoValidacaoService.Resultado v = validar(hip, b);

        pontoDAO.registrarMarcacao(id, data, campo, hora);
        aplicarFolga(v, id, data);
        PontoEletronico p = pontoDAO.buscarPorDia(id, data);

        // e-mail de comprovante (assíncrono — não bloqueia resposta)
        new Thread(() -> EmailUtil.enviarComprovantePonto(
                p.getEmailFuncionario(), p.getNomeFuncionario(),
                labelCampo(campo), hora, data)).start();

        return Map.of("ok", true,
                "msg", "Ponto registrado: " + labelCampo(campo) + " às " + hora.format(FMT_TIME) + avisoEscala(v),
                "ponto", p);
    }

    /** Salva registro completo (lançamento manual pelo gestor/admin). */
    private Map<String, Object> salvarPontoManual(JsonObject b, HttpServletRequest req) throws Exception {
        PontoEletronico p = new PontoEletronico();
        p.setIdFuncionario(b.get("idfuncionario").getAsInt());
        p.setDataRegistro(LocalDate.parse(b.get("dataregistro").getAsString()));
        p.setEntrada1(parseTime(b, "entrada1"));
        p.setSaida1(parseTime(b, "saida1"));
        p.setEntrada2(parseTime(b, "entrada2"));
        p.setSaida2(parseTime(b, "saida2"));
        p.setObservacao(strOr(b, "observacao", ""));
        preencherAuditoria(p, req);
        recusarSeFalta(p.getIdFuncionario(), p.getDataRegistro());
        conferirHorarios(p, b);
        Service.PontoValidacaoService.Resultado v = validar(copia(p), b);
        pontoDAO.salvarRegistroCompleto(p);
        aplicarFolga(v, p.getIdFuncionario(), p.getDataRegistro());
        return Map.of("ok", true, "msg", "Registro salvo com sucesso." + avisoEscala(v));
    }

    /** Preenche os dados de auditoria (Portaria 671) da ação do gestor. */
    private void preencherAuditoria(PontoEletronico p, HttpServletRequest req) {
        String ip = req.getHeader("X-Forwarded-For");
        if (ip == null || ip.isBlank()) ip = req.getRemoteAddr();
        else ip = ip.split(",")[0].trim();
        p.setIpOrigem(ip);

        String ua = req.getHeader("User-Agent");
        if (ua != null && ua.length() > 255) ua = ua.substring(0, 255);
        p.setUserAgent(ua);

        // P2-27: antes, sem sessao, registradoPor ficava nulo e o ponto era
        // gravado assim mesmo. O projeto cita a Portaria 671 do MTE (ver
        // Util.HashUtil), que exige rastreabilidade — um registro de ponto sem
        // autor nao sustenta a auditoria que o hash pretende garantir.
        // Com o AuthFilter cobrindo /* (P0-1) chegar aqui sem sessao ja nao
        // deveria acontecer; esta verificacao e a segunda barreira.
        jakarta.servlet.http.HttpSession session = req.getSession(false);
        Object u = session != null ? session.getAttribute("usuarioLogado") : null;
        if (!(u instanceof Model.Model.Pessoa)) {
            throw new IllegalStateException(
                "Registro de ponto exige usuario autenticado: a Portaria 671 do MTE "
              + "requer identificacao de quem efetuou o lancamento.");
        }
        p.setRegistradoPor(((Model.Model.Pessoa) u).getIdPessoa());
    }

    /** Edita um registro de ponto existente (correção de horários/data). */
    private Map<String, Object> editarPonto(JsonObject b, HttpServletRequest req) throws Exception {
        PontoEletronico p = new PontoEletronico();
        p.setIdPonto(b.get("idponto").getAsInt());
        p.setIdFuncionario(b.get("idfuncionario").getAsInt());
        p.setDataRegistro(LocalDate.parse(b.get("dataregistro").getAsString()));
        p.setEntrada1(parseTime(b, "entrada1"));
        p.setSaida1(parseTime(b, "saida1"));
        p.setEntrada2(parseTime(b, "entrada2"));
        p.setSaida2(parseTime(b, "saida2"));
        p.setObservacao(strOr(b, "observacao", ""));
        preencherAuditoria(p, req);
        recusarSeFalta(p.getIdFuncionario(), p.getDataRegistro());
        conferirHorarios(p, b);
        Service.PontoValidacaoService.Resultado v = validar(copia(p), b);
        try {
            pontoDAO.atualizarPorId(p);
            aplicarFolga(v, p.getIdFuncionario(), p.getDataRegistro());
        } catch (SQLException e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerPontoEletronico.class, "Falha tratada em ControllerPontoEletronico.", e);
            if (cod != null && cod.contains("uk_ponto_funcionario_dia")) {
                return Map.of("ok", false,
                        "msg", "Já existe um registro de ponto nessa data para este funcionário.");
            }
            throw e;
        }
        return Map.of("ok", true, "msg", "Registro atualizado com sucesso." + avisoEscala(v));
    }

    private Map<String, Object> excluirPonto(JsonObject b) throws Exception {
        pontoDAO.excluir(b.get("idponto").getAsInt());
        return Map.of("ok", true, "msg", "Registro excluído.");
    }

    private Map<String, Object> registrarFalta(JsonObject b) throws Exception {
        FaltaFuncionario f = new FaltaFuncionario();
        f.setIdFuncionario(b.get("idfuncionario").getAsInt());
        f.setDataFalta(LocalDate.parse(b.get("datafalta").getAsString()));
        f.setJustificada(b.has("justificada") && b.get("justificada").getAsBoolean());
        f.setMotivo(strOr(b, "motivo", ""));
        // Bug 6: falta não convive com ponto no mesmo dia
        if (pontoDAO.buscarPorDia(f.getIdFuncionario(), f.getDataFalta()) != null) {
            throw new EntradaInvalida(400, "Há registro de ponto em " + f.getDataFalta()
                    + " para este funcionário. Exclua o ponto do dia antes de lançar a falta.", false);
        }
        faltaDAO.registrar(f);
        String tipo = f.isJustificada() ? "justificada" : "injustificada";
        return Map.of("ok", true, "msg", "Falta " + tipo + " registrada em " + f.getDataFalta() + ".");
    }

    private Map<String, Object> excluirFalta(JsonObject b) throws Exception {
        faltaDAO.excluir(b.get("idfalta").getAsInt());
        return Map.of("ok", true, "msg", "Falta removida.");
    }

    private Map<String, Object> registrarVale(JsonObject b) throws Exception {
        ValeFuncionario v = new ValeFuncionario();
        v.setIdFuncionario(b.get("idfuncionario").getAsInt());
        v.setDataVale(LocalDate.parse(b.get("datavale").getAsString()));
        v.setValor(b.get("valor").getAsBigDecimal());
        v.setDescricao(strOr(b, "descricao", ""));
        if (v.getValor() == null || v.getValor().signum() <= 0) {
            throw new EntradaInvalida(400, "Valor do vale deve ser maior que zero.", false);
        }
        // Bug 9: tipovale da lista fechada; a pessoa tem de existir (antes, inexistente → 500)
        v.setTipoVale(Service.ValeRegras.tipo(strOr(b, "tipovale", null)));
        Service.ValeRegras.conferirPessoa(valeDAO, v.getIdFuncionario(), null);
        valeDAO.registrar(v);
        return Map.of("ok", true, "msg", "Vale de R$ " + v.getValor() + " registrado.");
    }

    private Map<String, Object> excluirVale(JsonObject b) throws Exception {
        // Bug 9: vale DESCONTADO não sai
        Service.ValeRegras.excluir(valeDAO, b.get("idvale").getAsInt(), null);
        return Map.of("ok", true, "msg", "Vale removido.");
    }

    private Map<String, Object> fecharFolha(JsonObject b) throws Exception {
        int        id          = b.get("idfuncionario").getAsInt();
        String     periodo     = b.get("periodo").getAsString();
        BigDecimal salarioBase = b.get("salario_base").getAsBigDecimal();
        int        jornada     = b.has("jornada_horas") ? b.get("jornada_horas").getAsInt() : 8;

        FechamentoFolha f = svc.calcularEPersistir(id, periodo, salarioBase, jornada);

        // busca e-mail do funcionário para envio do resumo
        String email = buscarEmail(id);
        String nome  = f.getNomeFuncionario() != null ? f.getNomeFuncionario() : "Funcionário";
        new Thread(() -> EmailUtil.enviarResumoFolha(
                email, nome, periodo,
                f.getSalarioBruto().toPlainString(),
                f.getSalarioLiquido().toPlainString(),
                f.getValorHorasExtras().toPlainString(),
                f.getTotalVales().toPlainString(),
                f.getDescontoFaltas().toPlainString())).start();

        return Map.of("ok", true,
                "msg", "Folha fechada com sucesso! Resumo enviado por e-mail.",
                "fechamento", f);
    }

    // ── V40: gancho de escala 5x2 / jornada ────────────────────────────────────

    /** Cópia do ponto com o total calculado, para validar sem mexer no objeto que será gravado. */
    private PontoEletronico copia(PontoEletronico o) {
        PontoEletronico c = new PontoEletronico();
        c.setIdPonto(o.getIdPonto()); c.setIdFuncionario(o.getIdFuncionario()); c.setDataRegistro(o.getDataRegistro());
        c.setEntrada1(o.getEntrada1()); c.setSaida1(o.getSaida1()); c.setEntrada2(o.getEntrada2()); c.setSaida2(o.getSaida2());
        return c;
    }

    /** Valida contra escala e jornada vigente; lança Bloqueio (motivo/confirmação). Entrada inválida segue o caminho antigo. */
    private Service.PontoValidacaoService.Resultado validar(PontoEletronico hip, JsonObject b) throws SQLException {
        try {
            Service.CalculoPontoRural.calcular(hip, TipoAtividadeRural.LAVOURA, 480);
        } catch (IllegalArgumentException e) {
            return new Service.PontoValidacaoService.Resultado();   // horários inválidos: o DAO recusa como antes
        }
        boolean confirmar = b.has("confirmar") && !b.get("confirmar").isJsonNull() && b.get("confirmar").getAsBoolean();
        String motivo = b.has("motivo_folga") && !b.get("motivo_folga").isJsonNull() ? b.get("motivo_folga").getAsString() : null;
        return validacao.avaliar(hip, motivo, confirmar);
    }

    // ── Bugs 6, 22 e 26 (teste E2E 09/12/2026) ────────────────────────────────

    /** Recusa de regra de negócio do ponto: vira HTTP {@code status} com a mensagem (antes, 500). */
    static final class EntradaInvalida extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int status;
        final boolean requerNoturno;
        EntradaInvalida(int status, String msg, boolean requerNoturno) {
            super(msg); this.status = status; this.requerNoturno = requerNoturno;
        }
    }

    /** Bug 6: ponto em dia com falta lançada é recusado. */
    private void recusarSeFalta(int idFuncionario, LocalDate data) throws SQLException {
        if (faltaDAO.existeNoDia(idFuncionario, data)) {
            throw new EntradaInvalida(400, "Há falta lançada em " + data
                    + " para este funcionário. Exclua a falta antes de lançar o ponto do dia.", false);
        }
    }

    /**
     * Bug 26: saída antes da entrada era tratada como virada de dia em silêncio (17:00→08:00 virava
     * 15 h). Agora exige {@code noturno:true} explícito; sem ele, 400 com {@code requerNoturno:true}.
     * Bug 22: jornada acima de 16 h (e demais erros de sequência) lançava IllegalArgumentException
     * e virava 500; agora é 400 com a mensagem.
     */
    private void conferirHorarios(PontoEletronico p, JsonObject b) {
        boolean noturno = b.has("noturno") && !b.get("noturno").isJsonNull() && b.get("noturno").getAsBoolean();
        String virada = virada(p.getEntrada1(), p.getSaida1(), "1º");
        if (virada == null) virada = virada(p.getEntrada2(), p.getSaida2(), "2º");
        if (virada != null && !noturno) {
            throw new EntradaInvalida(400, virada + " Se a jornada passa da meia-noite, confirme a jornada noturna; "
                    + "senão, corrija os horários.", true);
        }
        try {
            Service.CalculoPontoRural.calcular(copia(p), TipoAtividadeRural.LAVOURA, 480);
        } catch (IllegalArgumentException e) {
            throw new EntradaInvalida(400, e.getMessage(), false);
        }
    }

    private String virada(LocalTime entrada, LocalTime saida, String periodo) {
        if (entrada == null || saida == null || !saida.isBefore(entrada)) return null;
        return "No " + periodo + " período a saída (" + saida.format(FMT_TIME) + ") é anterior à entrada ("
                + entrada.format(FMT_TIME) + ").";
    }

    private void aplicarFolga(Service.PontoValidacaoService.Resultado v, int id, LocalDate data) throws SQLException {
        if (v.semEscala) return;
        pontoDAO.definirTrabalhoEmFolga(id, data, v.folga ? v.motivo : null);
    }

    private String avisoEscala(Service.PontoValidacaoService.Resultado v) {
        return v.semEscala ? " Atenção: colaborador SEM ESCALA — cadastre a escala 5x2 (nenhuma validação de folga/jornada foi aplicada)." : "";
    }

    // ── utilidades ────────────────────────────────────────────────────────────

    private List<Map<String, Object>> listarFuncionariosAtivos() throws SQLException {
        String sql = "SELECT f.idpessoa, p.nomepessoa, p.emailpessoa, f.tipofuncionario "
                + "FROM funcionario f "
                + "JOIN pessoafisica pf ON pf.idpessoa = f.idpessoa "
                + "JOIN pessoa p ON p.idpessoa = f.idpessoa "
                + "WHERE p.situacaopessoa = true "
                + "ORDER BY p.nomepessoa";
        List<Map<String, Object>> lista = new ArrayList<>();
        PostgresConnection pc = new PostgresConnection();
        try (Connection c = pc.getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("idPessoa",        rs.getInt("idpessoa"));
                m.put("nomePessoa",      rs.getString("nomepessoa"));
                m.put("emailPessoa",     rs.getString("emailpessoa"));
                m.put("tipoFuncionario", rs.getString("tipofuncionario"));
                lista.add(m);
            }
        }
        return lista;
    }

    private String buscarEmail(int id) throws SQLException {
        String sql = "SELECT emailpessoa FROM pessoa WHERE idpessoa = ?";
        PostgresConnection pc = new PostgresConnection();
        try (Connection c = pc.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getString(1);
            }
        }
        return "";
    }

    private LocalTime parseTime(JsonObject b, String key) {
        if (!b.has(key) || b.get(key).isJsonNull()) return null;
        String v = b.get(key).getAsString().trim();
        return v.isBlank() ? null : LocalTime.parse(v);
    }

    private String strOr(JsonObject b, String key, String def) {
        return (b.has(key) && !b.get(key).isJsonNull()) ? b.get(key).getAsString() : def;
    }

    private String labelCampo(String campo) {
        return switch (campo) {
            case "entrada1" -> "Entrada 1";
            case "saida1"   -> "Saída 1";
            case "entrada2" -> "Entrada 2";
            case "saida2"   -> "Saída 2";
            default         -> campo;
        };
    }

    private String esc(String s) {
        return s == null ? "null" : s.replace("\"", "\\\"");
    }
}
