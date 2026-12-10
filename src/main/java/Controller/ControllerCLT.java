package Controller;

import Model.Dao.*;
import Model.Model.*;
import Model.Model.FuncionarioCLT.StatusEmprego;
import Model.Model.ValeFuncionario.TipoVale;
import Service.FolhaCalculoRuralService;
import com.google.gson.*;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;

import java.io.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * Servlet unificado do módulo CLT.
 * URL: /ControllerCLT
 *
 * GET  ?acao=listar[&status=ATIVO|DESLIGADO|AFASTADO]
 * GET  ?acao=perfil&id={idFuncionario}&periodo={YYYY-MM}
 * POST acao=atualizarSalario | atualizarStatus | registrarVale |
 *           excluirVale | marcarValeDescontado | registrarFalta |
 *           excluirFalta | calcularFechamento
 */
public class ControllerCLT extends HttpServlet {

    private static final long serialVersionUID = 1L;
    /** Tipo de funcionário deste perfil (vales só de CLT — bug 9). */
    private static final String TIPO = "CLT";

    private FuncionarioCLTDAO  cltDAO;
    private ValeFuncionarioDAO valeDAO;
    private FaltaFuncionarioDAO faltaDAO;
    private PontoEletronicoDAO  pontoDAO;
    private FechamentoFolhaDAO  fechamentoDAO;
    private VinculoDAO          vinculoDAO;
    private FuncionarioDAO      funcDAO;

    private final Gson gson = new GsonBuilder()
        .registerTypeAdapter(LocalDate.class,
            (JsonSerializer<LocalDate>) (src, t, ctx) -> new JsonPrimitive(src.toString()))
        .registerTypeAdapter(java.time.LocalTime.class,
            (JsonSerializer<java.time.LocalTime>) (src, t, ctx) ->
                new JsonPrimitive(src.toString())) // "HH:mm" / "HH:mm:ss"
        .create();

    @Override
    public void init() {
        cltDAO       = new FuncionarioCLTDAO();
        valeDAO      = new ValeFuncionarioDAO();
        faltaDAO     = new FaltaFuncionarioDAO();
        pontoDAO     = new PontoEletronicoDAO();
        fechamentoDAO = new FechamentoFolhaDAO();
        vinculoDAO   = new VinculoDAO();
        funcDAO      = new FuncionarioDAO();
    }

    /* ── GET ─────────────────────────────────────────────────────────────── */

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());

        String acao = req.getParameter("acao");
        try (PrintWriter out = resp.getWriter()) {
            if ("perfil".equals(acao)) {
                handleGetPerfil(req, resp, out);
            } else {
                // listar (padrão)
                String statusParam = req.getParameter("status");
                List<FuncionarioCLT> lista;
                if (statusParam != null && !statusParam.isBlank()) {
                    StatusEmprego st = StatusEmprego.valueOf(statusParam.toUpperCase());
                    lista = cltDAO.listarPorStatus(st);
                } else {
                    lista = cltDAO.listTodos();
                }
                out.print(gson.toJson(lista));
            }
        } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerCLT.class, "Falha tratada em ControllerCLT.", e);
            writeJson(resp, 500, false, "Erro: " + cod);
        }
    }

    private void handleGetPerfil(HttpServletRequest req, HttpServletResponse resp,
                                  PrintWriter out) throws Exception {
        String idStr     = req.getParameter("id");
        String periodo   = req.getParameter("periodo");

        if (idStr == null || idStr.isBlank()) {
            writeJson(resp, 400, false, "ID do funcionário obrigatório.");
            return;
        }
        int id;
        try { id = Integer.parseInt(idStr.trim()); }
        catch (NumberFormatException e) { writeJson(resp, 400, false, "ID do funcionário inválido."); return; }
        if (periodo == null || periodo.isBlank()) {
            periodo = LocalDate.now().toString().substring(0, 7); // YYYY-MM
        }
        // Bug 25: 'undefined' (ou outro texto) estourava YearMonth.parse → 500
        if (!PeriodoMes.valido(periodo)) {
            writeJson(resp, 400, false, "Período inválido: use AAAA-MM.");
            return;
        }

        FuncionarioCLT f = cltDAO.getCLTById(id);
        if (f == null) {
            writeJson(resp, 404, false, "Funcionário CLT não encontrado.");
            return;
        }

        List<PontoEletronico> pontos  = pontoDAO.listarPorMes(id, periodo);
        List<FaltaFuncionario> faltas = faltaDAO.listarPorMes(id, periodo);
        List<ValeFuncionario>  vales  = valeDAO.listarPorMes(id, periodo);

        int totalMinExtras = pontoDAO.somarMinutosExtras(id, periodo);
        int diasUteisPeriodo = contarDiasUteis(YearMonth.parse(periodo));

        // Vínculo (período de trabalho) que cobre o mês selecionado; se não
        // houver, usa o vínculo ativo. Os termos do header vêm dele.
        Vinculo vinc = vinculoDAO.buscarPorData(id, YearMonth.parse(periodo).atDay(1));
        if (vinc == null) vinc = vinculoDAO.buscarAtivo(id);

        BigDecimal salarioRef = vinc != null ? vinc.getSalarioMensal() : f.getSalarioMensal();
        BigDecimal vheRef      = vinc != null ? vinc.getValorHoraExtra() : f.getValorHoraExtra();
        int jornadaRef         = vinc != null ? vinc.getCargaHorariaDiaria() : f.getCargaHorariaDiaria();
        // V41: hora extra do perfil alinhada à folha — divisor da vigência (220/210/200) na data de referência
        // (último dia do período), em vez de salário ÷ (jornada × dias úteis). O Diário de Campo NÃO muda.
        BigDecimal vheEfetivo  = valorHoraExtraEfetivo(salarioRef, jornadaRef, vheRef, YearMonth.parse(periodo).atEndOfMonth());

        Map<String, Object> perfil = new LinkedHashMap<>();
        perfil.put("funcionario", f);
        perfil.put("vinculo", vinc);
        perfil.put("vinculos", vinculoDAO.listarPorPessoa(id));
        perfil.put("periodo", periodo);
        perfil.put("valorHoraExtraEfetivo", vheEfetivo);
        perfil.put("pontos", pontos);
        perfil.put("faltas", faltas);
        perfil.put("vales", vales);
        perfil.put("totalMinutosExtras", totalMinExtras);
        perfil.put("horasExtrasFormatado", formatarMinutos(totalMinExtras));
        perfil.put("totalVales", valeDAO.somarPorMes(id, periodo));
        perfil.put("faltasInjustificadas", faltaDAO.contarInjustificadas(id, periodo));
        perfil.put("diasComPonto", pontos.size());

        // fechamento já salvo para o período (se existir)
        perfil.put("fechamento", fechamentoDAO.buscarPorPeriodo(id, periodo));

        out.print(gson.toJson(perfil));
    }

    /* ── POST ────────────────────────────────────────────────────────────── */

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        req.setCharacterEncoding(StandardCharsets.UTF_8.name());
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = req.getReader()) {
            String linha;
            while ((linha = reader.readLine()) != null) sb.append(linha);
        }
        JsonObject jo = gson.fromJson(sb.toString(), JsonObject.class);
        if (jo == null || !jo.has("acao")) {
            writeJson(resp, 400, false, "Ação não informada.");
            return;
        }

        String acao = jo.get("acao").getAsString();
        try {
            switch (acao.toLowerCase()) {
                case "atualizarsalario"       -> handleAtualizarSalario(jo, resp);
                case "atualizarstatus"        -> handleAtualizarStatus(jo, resp);
                case "registrarvale"          -> handleRegistrarVale(jo, resp);
                case "excluirvale"            -> handleExcluirVale(jo, resp);
                case "marcarvaledescontado"   -> handleMarcarValeDescontado(jo, resp);
                case "registrarfalta"         -> handleRegistrarFalta(jo, resp);
                case "excluirfalta"           -> handleExcluirFalta(jo, resp);
                case "calcularfechamento"     -> handleCalcularFechamento(jo, resp);
                case "desligarvinculo"        -> handleDesligarVinculo(jo, resp);
                case "readmitir"              -> handleReadmitir(jo, resp);
                default -> writeJson(resp, 400, false, "Ação inválida: " + acao);
            }
        } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerCLT.class, "Falha tratada em ControllerCLT.", e);
            writeJson(resp, 500, false, "Erro interno: " + cod);
        }
    }

    private void handleAtualizarSalario(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int    id              = getInt(jo, "idpessoa");
        BigDecimal salario     = getBD(jo, "salariomensal");
        BigDecimal horaExtra   = getBD(jo, "valorhoraextra");
        int    cargaHoraria    = jo.has("cargahorariadiaria") && !jo.get("cargahorariadiaria").isJsonNull()
                                 ? getInt(jo, "cargahorariadiaria") : 8;
        String tipoAtivStr     = getString(jo, "tipoatividaderural");
        Model.Model.TipoAtividadeRural tipoAtividade = Model.Model.TipoAtividadeRural.LAVOURA;
        if (tipoAtivStr != null) {
            try { tipoAtividade = Model.Model.TipoAtividadeRural.valueOf(tipoAtivStr.toUpperCase()); }
            catch (IllegalArgumentException ignored) { }
        }

        if (id == 0 || salario == null || salario.compareTo(BigDecimal.ZERO) <= 0) {
            writeJson(resp, 400, false, "ID e salário válido são obrigatórios.");
            return;
        }
        String erroTermos = validarTermos(salario, horaExtra, cargaHoraria);
        if (erroTermos != null) { writeJson(resp, 400, false, erroTermos); return; }
        // Grava no VÍNCULO ativo (fonte da verdade). Permite também editar um
        // vínculo específico se "idvinculo" for informado.
        int idVinculo = getInt(jo, "idvinculo");
        Vinculo alvo = idVinculo != 0 ? vinculoDAO.buscarPorId(idVinculo) : vinculoDAO.buscarAtivo(id);
        if (alvo != null) {
            alvo.setSalarioMensal(salario);
            alvo.setValorHoraExtra(horaExtra != null ? horaExtra : BigDecimal.ZERO);
            alvo.setCargaHorariaDiaria(cargaHoraria);
            alvo.setTipoAtividadeRural(tipoAtividade);
            vinculoDAO.atualizarTermos(alvo);
            // Bug 29: funcionarioclt espelha o vínculo ATIVO (editar um vínculo antigo não o sobrescreve)
            cltDAO.sincronizarComVinculoAtivo(id);
        } else {
            // Sem vínculo: a coluna de funcionarioclt é a única fonte
            cltDAO.updateSalario(id, salario,
                    horaExtra != null ? horaExtra : BigDecimal.ZERO, cargaHoraria, tipoAtividade);
        }
        writeJson(resp, 200, true, "Salário atualizado com sucesso!");
    }

    private void handleAtualizarStatus(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int    id     = getInt(jo, "idpessoa");
        String status = getString(jo, "statusemprego");
        if (id == 0 || status == null) {
            writeJson(resp, 400, false, "ID e status são obrigatórios.");
            return;
        }
        StatusEmprego st;
        try { st = StatusEmprego.valueOf(status.toUpperCase()); }
        catch (IllegalArgumentException e) {
            writeJson(resp, 400, false, "Status inválido: " + status);
            return;
        }
        cltDAO.updateStatusEmprego(id, st);
        writeJson(resp, 200, true, "Status atualizado para " + st.name() + ".");
    }

    private void handleRegistrarVale(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int        id    = getInt(jo, "idpessoa");
        BigDecimal valor = getBD(jo, "valor");
        String     data  = getString(jo, "datavale");
        String     desc  = getString(jo, "descricao");
        String     tipo  = getString(jo, "tipovale");

        if (id == 0 || valor == null || valor.compareTo(BigDecimal.ZERO) <= 0 || data == null) {
            writeJson(resp, 400, false, "Funcionário, valor e data são obrigatórios.");
            return;
        }
        ValeFuncionario v = new ValeFuncionario();
        v.setIdFuncionario(id);
        v.setValor(valor);
        try { v.setDataVale(LocalDate.parse(data)); }
        catch (java.time.format.DateTimeParseException e) { writeJson(resp, 400, false, "Data do vale inválida."); return; }
        v.setDescricao(desc != null ? desc : "");
        try {
            // Bug 9: tipovale da lista fechada (antes, inválido virava OUTROS); pessoa existe e é CLT
            v.setTipoVale(Service.ValeRegras.tipo(tipo));
            Service.ValeRegras.conferirPessoa(valeDAO, id, TIPO);
        } catch (Service.ValeRegras.Recusa r) { writeJson(resp, r.status, false, r.getMessage()); return; }
        valeDAO.registrar(v);
        writeJson(resp, 200, true, "Vale registrado com sucesso!");
    }

    private void handleExcluirVale(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int id = getInt(jo, "idvale");
        if (id == 0) { writeJson(resp, 400, false, "ID do vale obrigatório."); return; }
        // Bug 9: só vale de CLT e só PENDENTE (DESCONTADO não sai)
        try { Service.ValeRegras.excluir(valeDAO, id, TIPO); }
        catch (Service.ValeRegras.Recusa r) { writeJson(resp, r.status, false, r.getMessage()); return; }
        writeJson(resp, 200, true, "Vale excluído.");
    }

    private void handleMarcarValeDescontado(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int id = getInt(jo, "idvale");
        if (id == 0) { writeJson(resp, 400, false, "ID do vale obrigatório."); return; }
        try { Service.ValeRegras.conferirVale(valeDAO, id, TIPO); }
        catch (Service.ValeRegras.Recusa r) { writeJson(resp, r.status, false, r.getMessage()); return; }
        valeDAO.marcarDescontado(id);
        writeJson(resp, 200, true, "Vale marcado como descontado.");
    }

    private void handleRegistrarFalta(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int    id          = getInt(jo, "idpessoa");
        String dataStr     = getString(jo, "datafalta");
        boolean justificada = jo.has("justificada") && jo.get("justificada").getAsBoolean();
        String motivo      = getString(jo, "motivo");

        if (id == 0 || dataStr == null) {
            writeJson(resp, 400, false, "Funcionário e data são obrigatórios.");
            return;
        }
        LocalDate dataFalta;
        try { dataFalta = LocalDate.parse(dataStr); }
        catch (java.time.format.DateTimeParseException e) { writeJson(resp, 400, false, "Data da falta inválida."); return; }
        // Bug 6: falta e ponto no mesmo dia se contradizem (id 126 ficou com 22 dias em 21 úteis + 2 faltas)
        if (pontoDAO.buscarPorDia(id, dataFalta) != null) {
            writeJson(resp, 400, false, "Há registro de ponto em " + dataFalta
                    + " para este funcionário. Exclua o ponto do dia antes de lançar a falta.");
            return;
        }
        FaltaFuncionario f = new FaltaFuncionario();
        f.setIdFuncionario(id);
        f.setDataFalta(dataFalta);
        f.setJustificada(justificada);
        f.setMotivo(motivo != null ? motivo : "");
        faltaDAO.registrar(f);
        writeJson(resp, 200, true, "Falta registrada.");
    }

    private void handleExcluirFalta(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int id = getInt(jo, "idfalta");
        if (id == 0) { writeJson(resp, 400, false, "ID da falta obrigatório."); return; }
        faltaDAO.excluir(id);
        writeJson(resp, 200, true, "Falta excluída.");
    }

    private void handleCalcularFechamento(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int    id      = getInt(jo, "idpessoa");
        String periodo = getString(jo, "periodo");

        if (id == 0 || periodo == null) {
            writeJson(resp, 400, false, "ID e período (YYYY-MM) são obrigatórios.");
            return;
        }

        FuncionarioCLT f = cltDAO.getCLTById(id);
        if (f == null) {
            writeJson(resp, 404, false, "Funcionário CLT não encontrado.");
            return;
        }

        // Cálculo rural (DSR, domingo 100%, adicional noturno, tolerância)
        FechamentoFolha fechamento = new FolhaCalculoRuralService().calcularFechamento(f, periodo);

        fechamentoDAO.salvar(fechamento);

        // Marca os vales do mês como descontados
        valeDAO.marcarDescontadosPorMes(id, periodo);

        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.setStatus(200);
        try (PrintWriter out = resp.getWriter()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("ok", true);
            payload.put("msg", "Fechamento calculado com sucesso!");
            payload.put("fechamento", fechamento);
            out.print(gson.toJson(payload));
        }
    }

    /** Desliga o vínculo ativo da pessoa (encerra o período de trabalho). */
    private void handleDesligarVinculo(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int idPessoa = getInt(jo, "idpessoa");
        if (idPessoa == 0) { writeJson(resp, 400, false, "ID obrigatório."); return; }
        Vinculo ativo = vinculoDAO.buscarAtivo(idPessoa);
        if (ativo == null) {
            writeJson(resp, 400, false, "Não há vínculo ativo para desligar.");
            return;
        }
        String dataFimStr = getString(jo, "datafim");
        LocalDate dataFim;
        try {
            dataFim = (dataFimStr != null && !dataFimStr.isBlank())
                    ? LocalDate.parse(dataFimStr) : LocalDate.now();
        } catch (java.time.format.DateTimeParseException e) {
            writeJson(resp, 400, false, "Data de desligamento inválida. Use AAAA-MM-DD.");
            return;
        }
        // Reteste E2E 10/12/2026: antes caía na ck_vinculo_periodo e virava 500.
        if (ativo.getDataAdmissao() != null && dataFim.isBefore(ativo.getDataAdmissao())) {
            writeJson(resp, 400, false, "A data de desligamento (" + dataFim
                    + ") não pode ser anterior à admissão (" + ativo.getDataAdmissao() + ").");
            return;
        }
        vinculoDAO.desligar(ativo.getIdVinculo(), dataFim, getString(jo, "motivo"));
        cltDAO.updateStatusEmprego(idPessoa, StatusEmprego.DESLIGADO);
        funcDAO.deleteFuncionario(idPessoa, false); // situação inativa
        writeJson(resp, 200, true, "Vínculo desligado em " + dataFim + ".");
    }

    /** Readmite a pessoa: abre um novo vínculo, se não houver vínculo ativo. */
    private void handleReadmitir(JsonObject jo, HttpServletResponse resp)
            throws IOException, SQLException {
        int idPessoa = getInt(jo, "idpessoa");
        if (idPessoa == 0) { writeJson(resp, 400, false, "ID obrigatório."); return; }
        if (vinculoDAO.buscarAtivo(idPessoa) != null) {
            writeJson(resp, 400, false, "Já existe um vínculo ativo. Desligue-o antes de readmitir.");
            return;
        }
        String dataAdmStr = getString(jo, "dataadmissao");
        LocalDate dataAdm;
        try {
            dataAdm = (dataAdmStr != null && !dataAdmStr.isBlank()) ? LocalDate.parse(dataAdmStr) : LocalDate.now();
        } catch (java.time.format.DateTimeParseException e) {
            writeJson(resp, 400, false, "Data de admissão inválida.");
            return;
        }

        // Bug 5: antes o vínculo novo nascia com salário 0 e carga 0 (folha e custo/hora zerados).
        // Termos: o que vier da tela; o que faltar é copiado do vínculo anterior (o mais recente).
        Vinculo anterior = null;
        for (Vinculo x : vinculoDAO.listarPorPessoa(idPessoa)) {   // ordem: admissão mais recente primeiro
            if (x.getTipoFuncionario() == null || x.getTipoFuncionario() == TipoFuncionario.CLT) { anterior = x; break; }
        }
        if (anterior != null && anterior.getDataDesligamento() != null
                && !dataAdm.isAfter(anterior.getDataDesligamento())) {
            writeJson(resp, 400, false, "A readmissão deve ser depois do desligamento anterior ("
                    + anterior.getDataDesligamento() + ").");
            return;
        }
        BigDecimal salario  = getBD(jo, "salariomensal");
        BigDecimal horaExtra = getBD(jo, "valorhoraextra");
        Integer carga = jo.has("cargahorariadiaria") && !jo.get("cargahorariadiaria").isJsonNull()
                ? Integer.valueOf(getInt(jo, "cargahorariadiaria")) : null;
        String tipoAtivStr = getString(jo, "tipoatividaderural");
        Model.Model.TipoAtividadeRural tipoAtiv = null;
        if (tipoAtivStr != null && !tipoAtivStr.isBlank()) {
            try { tipoAtiv = Model.Model.TipoAtividadeRural.valueOf(tipoAtivStr.trim().toUpperCase()); }
            catch (IllegalArgumentException e) {
                writeJson(resp, 400, false, "Tipo de atividade rural inválido: " + tipoAtivStr + ".");
                return;
            }
        }
        if (anterior != null) {
            if (salario == null)   salario   = anterior.getSalarioMensal();
            if (horaExtra == null) horaExtra = anterior.getValorHoraExtra();
            if (carga == null)     carga     = anterior.getCargaHorariaDiaria();
            if (tipoAtiv == null)  tipoAtiv  = anterior.getTipoAtividadeRural();
        }
        if (horaExtra == null) horaExtra = BigDecimal.ZERO;
        if (tipoAtiv == null)  tipoAtiv  = Model.Model.TipoAtividadeRural.LAVOURA;
        if (salario == null || salario.compareTo(BigDecimal.ZERO) <= 0 || carga == null || carga <= 0) {
            writeJson(resp, 400, false, "Informe o salário mensal e a carga horária diária do novo vínculo"
                    + (anterior != null ? " (o vínculo anterior também está sem esses valores)." : "."));
            return;
        }
        String erroTermos = validarTermos(salario, horaExtra, carga);
        if (erroTermos != null) { writeJson(resp, 400, false, erroTermos); return; }

        String cargo = getString(jo, "cargo");
        if ((cargo == null || cargo.isBlank()) && anterior != null) cargo = anterior.getCargo();

        Vinculo v = new Vinculo();
        v.setIdPessoa(idPessoa);
        v.setTipoFuncionario(TipoFuncionario.CLT);
        v.setCargo(cargo);
        v.setDataAdmissao(dataAdm);
        v.setStatus("ATIVO");
        v.setSalarioMensal(salario);
        v.setValorHoraExtra(horaExtra);
        v.setCargaHorariaDiaria(carga);
        v.setTipoAtividadeRural(tipoAtiv);
        vinculoDAO.inserir(v);
        cltDAO.sincronizarComVinculoAtivo(idPessoa);   // bug 29
        cltDAO.updateStatusEmprego(idPessoa, StatusEmprego.ATIVO);
        funcDAO.deleteFuncionario(idPessoa, true); // reativa situação
        writeJson(resp, 200, true, "Funcionário readmitido. Novo vínculo aberto em " + dataAdm
                + " (salário R$ " + salario.setScale(2, RoundingMode.HALF_UP).toPlainString()
                + ", " + carga + " h/dia).");
    }

    /** Faixas aceitas para os termos do vínculo CLT (bug 5): salário &gt; 0, hora extra ≥ 0, carga 1–12 h. */
    private String validarTermos(BigDecimal salario, BigDecimal horaExtra, int carga) {
        if (salario == null || salario.compareTo(BigDecimal.ZERO) <= 0) return "Salário mensal deve ser maior que zero.";
        if (horaExtra != null && horaExtra.compareTo(BigDecimal.ZERO) < 0) return "Valor da hora extra não pode ser negativo.";
        if (carga < 1 || carga > 12) return "Carga horária diária deve ficar entre 1 e 12 horas.";
        return null;
    }

    /* ── helpers ─────────────────────────────────────────────────────────── */

    /**
     * Valor efetivo da hora extra. Se o funcionário tem um valor cadastrado
     * (&gt; 0), usa-o; caso contrário calcula a partir do salário:
     *   valorHora = salário / (diasUteis × jornada);  extra = valorHora × 1,50
     */
    /** Hora extra exibida: valor cadastrado, senão hora da folha (divisor da vigência na data) × 1,5. */
    BigDecimal valorHoraExtraEfetivo(BigDecimal salario, int jornada, BigDecimal manual, LocalDate ref) {
        return Service.RegrasFolhaClt.horaExtraPerfil(salario, jornada, manual, Service.ParametrosFolhaService.divisorMensal(ref));
    }

    private BigDecimal valorHoraExtraEfetivo(FuncionarioCLT f, int diasUteis) {
        return valorHoraExtraEfetivo(f.getSalarioMensal(), f.getCargaHorariaDiaria(),
                f.getValorHoraExtra(), diasUteis);
    }

    private BigDecimal valorHoraExtraEfetivo(BigDecimal salario, int jornada,
                                             BigDecimal manual, int diasUteis) {
        if (manual != null && manual.compareTo(BigDecimal.ZERO) > 0) {
            return manual;
        }
        if (salario == null || salario.compareTo(BigDecimal.ZERO) <= 0
                || diasUteis <= 0 || jornada <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal horasMes = BigDecimal.valueOf((long) diasUteis * jornada);
        return salario.divide(horasMes, 4, RoundingMode.HALF_UP)
                      .multiply(new BigDecimal("1.50"))
                      .setScale(2, RoundingMode.HALF_UP);
    }

    private int contarDiasUteis(YearMonth ym) {
        int count = 0;
        LocalDate d = ym.atDay(1);
        LocalDate fim = ym.atEndOfMonth();
        while (!d.isAfter(fim)) {
            int dow = d.getDayOfWeek().getValue(); // 1=Seg … 7=Dom
            if (dow >= 1 && dow <= 5) count++;
            d = d.plusDays(1);
        }
        return count;
    }

    private String formatarMinutos(int minutos) {
        return String.format("%02d:%02d", minutos / 60, minutos % 60);
    }

    private void writeJson(HttpServletResponse resp, int status, boolean ok, String msg)
            throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.setStatus(status);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", ok);
        m.put("msg", msg);
        try (PrintWriter out = resp.getWriter()) {
            out.print(gson.toJson(m));
        }
    }

    private int getString_asInt(JsonObject jo, String key) {
        return jo.has(key) && !jo.get(key).isJsonNull() ? jo.get(key).getAsInt() : 0;
    }
    private int getInt(JsonObject jo, String key) {
        try { return jo.has(key) && !jo.get(key).isJsonNull() ? jo.get(key).getAsInt() : 0; }
        catch (Exception e) { return 0; }
    }
    private BigDecimal getBD(JsonObject jo, String key) {
        try { return jo.has(key) && !jo.get(key).isJsonNull()
                ? jo.get(key).getAsBigDecimal() : null; }
        catch (Exception e) { return null; }
    }
    private String getString(JsonObject jo, String key) {
        return jo.has(key) && !jo.get(key).isJsonNull()
                ? jo.get(key).getAsString() : null;
    }
}
