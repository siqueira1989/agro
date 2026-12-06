package Controller;

import Model.Dao.EscalaCltDAO;
import Model.Dao.ParametroJornadaDAO;
import Model.Model.ParametroJornada;
import Service.EscalaRegras;
import Service.EscalaRegras.Cabecalho;
import Util.LogUtil;
import Util.PostgresConnection;
import com.google.gson.*;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;

import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Escalas CLT 5x2 (EC 141/2026) e vigências de jornada. URL: /ControllerEscalaCLT
 *
 * GET  acao=parametros | resumo[&id=] | colaboradores | turmas | grade&semana=&turma= | alertas
 * POST acao=criarFixa | gerarRevezamento | salvarDias | incluirVigencia
 * Escala 6x1 (ou qualquer padrão sem 2 folgas por semana) é recusada com HTTP 400.
 */
public class ControllerEscalaCLT extends HttpServlet {

    private static final long serialVersionUID = 1L;

    private final EscalaCltDAO escalaDAO = new EscalaCltDAO();
    private final ParametroJornadaDAO paramDAO = new ParametroJornadaDAO();
    private final Gson gson = new GsonBuilder()
            .registerTypeAdapter(LocalDate.class,
                    (JsonSerializer<LocalDate>) (s, t, c) -> new JsonPrimitive(s.toString()))
            .serializeNulls().create();

    // ───────────────────────── GET ─────────────────────────

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.setHeader("Cache-Control", "no-cache");
        String acao = String.valueOf(req.getParameter("acao"));
        PrintWriter out = resp.getWriter();
        try (Connection c = new PostgresConnection().getConnection()) {
            switch (acao) {
                case "parametros" -> out.print(gson.toJson(paramDAO.listar()));
                case "chaves" -> out.print(gson.toJson(new Model.Dao.ParametroFolhaChaveDAO().listar()));
                case "resumo" -> out.print(gson.toJson(resumo(c, req.getParameter("id"))));
                case "colaboradores" -> out.print(gson.toJson(colaboradores(c)));
                case "turmas" -> out.print(gson.toJson(turmas(c)));
                case "grade" -> out.print(gson.toJson(grade(c, req.getParameter("semana"), req.getParameter("turma"))));
                case "alertas" -> out.print(gson.toJson(alertas(c)));
                default -> { resp.setStatus(400); out.print(json(false, "Ação inválida: " + acao)); }
            }
        } catch (DateTimeParseException | NumberFormatException e) {
            resp.setStatus(400);
            out.print(json(false, "Parâmetro inválido."));
        } catch (Exception e) {
            String cod = LogUtil.erro(ControllerEscalaCLT.class, "Falha tratada em ControllerEscalaCLT (GET).", e);
            resp.setStatus(500);
            out.print(json(false, "Erro interno: " + cod));
        }
    }

    /** Selo por colaborador: SEM ESCALA | FIXA | ROTATIVA. */
    private Map<Integer, Map<String, Object>> resumo(Connection c, String idStr) throws SQLException {
        LocalDate hoje = LocalDate.now();
        Map<Integer, Cabecalho> m = escalaDAO.resumo(c, hoje);
        Map<Integer, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> col : colaboradores(c)) {
            int id = (Integer) col.get("idPessoa");
            if (idStr != null && !idStr.isBlank() && Integer.parseInt(idStr.trim()) != id) continue;
            Cabecalho h = m.get(id);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("nome", col.get("nome"));
            r.put("status", h == null ? "SEM ESCALA" : h.modo());
            r.put("folgas", h != null && h.folga1() != null ? List.of(h.folga1(), h.folga2()) : List.of());
            r.put("turma", h != null ? h.turma() : null);
            r.put("inicio", h != null ? h.inicio() : null);
            r.put("vigente", h != null && h.cobre(hoje));
            out.put(id, r);
        }
        return out;
    }

    private List<Map<String, Object>> colaboradores(Connection c) throws SQLException {
        List<Map<String, Object>> l = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT idpessoa, nomepessoa FROM funcionarioclt WHERE statusemprego = 'ATIVO' "
              + "AND COALESCE(situacaopessoa, true) = true ORDER BY nomepessoa");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("idPessoa", rs.getInt(1));
                m.put("nome", rs.getString(2));
                l.add(m);
            }
        }
        return l;
    }

    private List<String> turmas(Connection c) throws SQLException {
        List<String> l = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT DISTINCT turma FROM escala_clt WHERE turma IS NOT NULL ORDER BY turma");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) l.add(rs.getString(1));
        }
        return l;
    }

    /** Grade semanal (seg–dom): uma linha por colaborador, T/F por dia, e cobertura por dia. */
    private Map<String, Object> grade(Connection c, String semana, String turma) throws SQLException {
        LocalDate seg = EscalaRegras.segundaDe(semana != null && !semana.isBlank() ? LocalDate.parse(semana) : LocalDate.now());
        LocalDate dom = seg.plusDays(6);
        Map<Integer, String> nomes = new HashMap<>();
        for (Map<String, Object> col : colaboradores(c)) nomes.put((Integer) col.get("idPessoa"), (String) col.get("nome"));
        Map<Integer, Map<LocalDate, String>> ov = escalaDAO.dias(c, null, seg, dom);
        Map<Integer, List<EscalaCltDAO.Linha>> porPessoa = new LinkedHashMap<>();
        for (EscalaCltDAO.Linha l : escalaDAO.cabecalhos(c, null, seg, dom)) {
            if (!nomes.containsKey(l.idpessoa())) continue;
            if (turma != null && !turma.isBlank() && !turma.equals(l.cab().turma())) continue;
            porPessoa.computeIfAbsent(l.idpessoa(), k -> new ArrayList<>()).add(l);
        }
        List<Map<String, Object>> linhas = new ArrayList<>();
        int[] trabalham = new int[7];
        for (Map.Entry<Integer, List<EscalaCltDAO.Linha>> e : porPessoa.entrySet()) {
            List<String> dias = new ArrayList<>();
            Cabecalho ult = null;
            for (int i = 0; i < 7; i++) {
                LocalDate d = seg.plusDays(i);
                Boolean f = null;
                for (EscalaCltDAO.Linha l : e.getValue()) {
                    if (l.cab().cobre(d)) { f = EscalaRegras.folgaNoDia(l.cab(), ov.getOrDefault(e.getKey(), Map.of()), d); ult = l.cab(); }
                }
                dias.add(f == null ? "-" : f ? "F" : "T");
                if (f != null && !f) trabalham[i]++;
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("idPessoa", e.getKey());
            r.put("nome", nomes.get(e.getKey()));
            r.put("modo", ult != null ? ult.modo() : null);
            r.put("turma", ult != null ? ult.turma() : null);
            r.put("dias", dias);
            linhas.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("segunda", seg);
        out.put("linhas", linhas);
        out.put("cobertura", trabalham);
        return out;
    }

    /** Alertas: sem escala, FIXA sem domingo e domingos trabalhados em excesso. */
    private List<Map<String, Object>> alertas(Connection c) throws SQLException {
        LocalDate hoje = LocalDate.now();
        ParametroJornada par = paramDAO.vigenteEm(hoje);
        Map<Integer, Cabecalho> resumo = escalaDAO.resumo(c, hoje);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> col : colaboradores(c)) {
            int id = (Integer) col.get("idPessoa");
            String nome = (String) col.get("nome");
            Cabecalho h = resumo.get(id);
            if (h == null) { out.add(alerta(id, nome, "SEM_ESCALA", "Colaborador SEM ESCALA — cadastre a escala 5x2.")); continue; }
            if ("FIXA".equals(h.modo())) {
                String a = EscalaRegras.alertaFixaSemDomingo(List.of(h.folga1(), h.folga2()));
                if (a != null) out.add(alerta(id, nome, "SEM_DOMINGO", a));
            }
            SortedMap<LocalDate, Boolean> ef = escalaDAO.efetivo(c, id, EscalaRegras.segundaDe(hoje), hoje.plusWeeks(12));
            int streak = EscalaRegras.maxDomingosTrabalhadosSeguidos(ef);
            int n = par.domingoFolgaACadaSemanas();
            if (streak >= n && !"FIXA".equals(h.modo())) {
                out.add(alerta(id, nome, "DOMINGOS", "Trabalha " + streak + " domingos seguidos sem folga dominical (parâmetro provisório: ao menos 1 folga a cada "
                        + n + " domingos — a validar pelo jurídico)."));
            } else if (streak >= n && "FIXA".equals(h.modo()) && h.folga1() != 7 && h.folga2() != 7) {
                out.add(alerta(id, nome, "DOMINGOS", "Escala fixa sem domingo de folga: trabalha todos os domingos (parâmetro provisório: ao menos 1 folga a cada "
                        + n + " domingos — a validar pelo jurídico)."));
            }
        }
        return out;
    }

    private Map<String, Object> alerta(int id, String nome, String tipo, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("idPessoa", id); m.put("nome", nome); m.put("tipo", tipo); m.put("msg", msg);
        return m;
    }

    // ───────────────────────── POST ─────────────────────────

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        req.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        PrintWriter out = resp.getWriter();
        try {
            JsonObject b = JsonParser.parseReader(req.getReader()).getAsJsonObject();
            String acao = b.has("acao") ? b.get("acao").getAsString() : "";
            Integer usuario = usuarioId(req);
            String msg;
            switch (acao) {
                case "criarFixa" -> msg = criarFixa(b, usuario);
                case "gerarRevezamento" -> msg = gerarRevezamento(b, usuario);
                case "salvarDias" -> msg = salvarDias(b, usuario);
                case "incluirVigencia" -> msg = incluirVigencia(b);
                case "salvarChave" -> {
                    new Model.Dao.ParametroFolhaChaveDAO().salvar(str(b, "chave"), str(b, "valor"), usuario);
                    msg = "Chave " + str(b, "chave") + " = " + str(b, "valor") + " salva (vale em até 15 s, sem reiniciar).";
                }
                default -> { resp.setStatus(400); out.print(json(false, "Ação inválida: " + acao)); return; }
            }
            out.print(json(true, msg));
        } catch (IllegalArgumentException | DateTimeParseException | JsonParseException
                 | IllegalStateException | NullPointerException e) {
            // regra de negócio / entrada inválida → 400 com mensagem clara (nunca a pilha)
            resp.setStatus(400);
            out.print(json(false, e instanceof NullPointerException ? "Campos obrigatórios não informados." : e.getMessage()));
        } catch (SQLException e) {
            String cod = LogUtil.erro(ControllerEscalaCLT.class, "Falha tratada em ControllerEscalaCLT (POST).", e);
            resp.setStatus(500);
            out.print(json(false, "Erro interno: " + cod));
        }
    }

    private String criarFixa(JsonObject b, Integer usuario) throws SQLException {
        int id = b.get("idpessoa").getAsInt();
        List<Integer> folgas = new ArrayList<>();
        if (b.has("folgas") && b.get("folgas").isJsonArray()) b.getAsJsonArray("folgas").forEach(x -> folgas.add(x.getAsInt()));
        List<Integer> par = EscalaRegras.validarFolgasFixa(str(b, "padrao"), folgas);
        LocalDate inicio = LocalDate.parse(b.get("inicio").getAsString());
        escalaDAO.criarFixa(id, par, str(b, "turma"), inicio, usuario);
        String aviso = EscalaRegras.alertaFixaSemDomingo(par);
        return "Escala FIXA 5x2 cadastrada (folgas: " + nomeDia(par.get(0)) + " e " + nomeDia(par.get(1)) + ")."
                + (aviso != null ? " Atenção: " + aviso : "");
    }

    private String gerarRevezamento(JsonObject b, Integer usuario) throws SQLException {
        List<Integer> pessoas = new ArrayList<>();
        b.getAsJsonArray("pessoas").forEach(x -> pessoas.add(x.getAsInt()));
        LocalDate ini = LocalDate.parse(b.get("inicio").getAsString());
        LocalDate fim = LocalDate.parse(b.get("fim").getAsString());
        if (b.has("folgasPorSemana") && b.get("folgasPorSemana").getAsInt() != 2) {
            throw new EscalaRegras.EscalaInvalidaException(b.get("folgasPorSemana").getAsInt() == 1
                    ? "Escala 6x1 não é aceita: são obrigatórias 2 folgas por semana (5x2)."
                    : "Regime 5x2: exatamente 2 folgas por semana.");
        }
        int minPorDia = b.has("minPorDia") ? b.get("minPorDia").getAsInt() : 1;
        String turma = str(b, "turma");
        if (turma == null) throw new EscalaRegras.EscalaInvalidaException("Informe o nome da turma.");
        ParametroJornada par = paramDAO.vigenteEm(EscalaRegras.segundaDe(ini));
        Map<Integer, Integer> corrida = new HashMap<>();
        try (Connection c = new PostgresConnection().getConnection()) {
            for (Integer p : pessoas) corrida.put(p, escalaDAO.corridaAntes(c, p, EscalaRegras.segundaDe(ini), par.maxDiasConsecutivos()));
        }
        Map<Integer, SortedMap<LocalDate, Boolean>> g = EscalaRegras.gerarRevezamento(pessoas, ini, fim,
                par.maxDiasConsecutivos(), par.domingoFolgaACadaSemanas(), minPorDia, corrida);
        escalaDAO.salvarRevezamento(g, turma, usuario);
        int semanas = g.values().iterator().next().size() / 7;
        return "Revezamento gerado para " + pessoas.size() + " colaborador(es), " + semanas + " semana(s), turma " + turma + ".";
    }

    private String salvarDias(JsonObject b, Integer usuario) throws SQLException {
        int id = b.get("idpessoa").getAsInt();
        Map<LocalDate, String> dias = new TreeMap<>();
        for (Map.Entry<String, JsonElement> e : b.getAsJsonObject("dias").entrySet()) {
            String t = e.getValue().getAsString().toUpperCase(Locale.ROOT);
            if (!t.equals("TRABALHO") && !t.equals("FOLGA")) throw new EscalaRegras.EscalaInvalidaException("Tipo de dia inválido: " + t);
            dias.put(LocalDate.parse(e.getKey()), t);
        }
        ParametroJornada par = paramDAO.vigenteEm(Collections.min(dias.keySet()));
        escalaDAO.salvarDias(id, dias, par.maxDiasConsecutivos(), usuario);
        return "Escala ajustada (" + dias.size() + " dia(s)).";
    }

    private String incluirVigencia(JsonObject b) throws SQLException {
        LocalDate ini = LocalDate.parse(b.get("vigenciaInicio").getAsString());
        BigDecimal horas = b.get("horasSemanais").getAsBigDecimal();
        BigDecimal divisor = b.get("divisorMensal").getAsBigDecimal();
        int max = b.has("maxDiasConsecutivos") && !b.get("maxDiasConsecutivos").isJsonNull() ? b.get("maxDiasConsecutivos").getAsInt() : 5;
        int dom = b.has("domingoFolgaACadaSemanas") && !b.get("domingoFolgaACadaSemanas").isJsonNull() ? b.get("domingoFolgaACadaSemanas").getAsInt() : 3;
        if (horas.signum() <= 0 || horas.compareTo(new BigDecimal("44")) > 0)
            throw new IllegalArgumentException("Horas semanais devem estar entre 0 e 44.");
        if (divisor.signum() <= 0) throw new IllegalArgumentException("Divisor mensal deve ser maior que zero.");
        if (max < 1 || max > 6) throw new IllegalArgumentException("Máximo de dias consecutivos deve ficar entre 1 e 6.");
        if (dom < 1 || dom > 52) throw new IllegalArgumentException("Periodicidade da folga dominical deve ficar entre 1 e 52 semanas.");
        for (ParametroJornada p : paramDAO.listar()) {
            if (p.vigenciaInicio().equals(ini)) throw new IllegalArgumentException("Já existe uma vigência iniciando em " + ini + ". Vigências não são alteradas nem apagadas: inclua outra data.");
        }
        paramDAO.incluir(new ParametroJornada(ini, horas, divisor, max, dom, str(b, "descricao")));
        return "Vigência de jornada incluída (a partir de " + ini + ").";
    }

    // ───────────────────────── util ─────────────────────────

    private static String nomeDia(int iso) {
        return switch (iso) { case 1 -> "segunda"; case 2 -> "terça"; case 3 -> "quarta"; case 4 -> "quinta";
            case 5 -> "sexta"; case 6 -> "sábado"; default -> "domingo"; };
    }

    private static String str(JsonObject b, String k) {
        if (!b.has(k) || b.get(k).isJsonNull()) return null;
        String v = b.get(k).getAsString().trim();
        return v.isEmpty() ? null : v;
    }

    private static Integer usuarioId(HttpServletRequest req) {
        HttpSession s = req.getSession(false);
        Object u = s != null ? s.getAttribute("usuarioLogado") : null;
        return u instanceof Model.Model.Pessoa ? ((Model.Model.Pessoa) u).getIdPessoa() : null;
    }

    private String json(boolean ok, String msg) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", ok);
        o.addProperty("msg", msg);
        o.addProperty("target", "#alerta");
        return o.toString();
    }
}
