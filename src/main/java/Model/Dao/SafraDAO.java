package Model.Dao;

import Model.Model.Safra;
import Model.Model.SafraTalhao;
import Util.PostgresConnection;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Safra: persistência (com vínculo N:N de talhões), resolução da safra ativa
 * por talhão+data (trava do Diário) e apuração de custos (COE — SEBRAE/CONAB):
 * consolidação por componente, rateio proporcional por talhão e indicadores.
 */
public class SafraDAO {

    /** Erro de negócio na validação de área. */
    public static class AreaInvalidaException extends Exception {
        public AreaInvalidaException(String m) { super(m); }
    }

    /**
     * Erro de negócio: um talhão da safra já está em outra safra (não FINALIZADA) com período
     * sobreposto. A mensagem cita o talhão, a outra safra e as datas — vai direto ao usuário.
     */
    public static class SobreposicaoException extends Exception {
        public SobreposicaoException(String m) { super(m); }
    }

    /* ======================= CRUD ======================= */

    public int inserirCompleto(Safra s) throws SQLException, AreaInvalidaException, SobreposicaoException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                travarSobreposicao(c);
                validarSobreposicao(c, 0, s.getStatus(), idsQuadras(s.getTalhoes()), s.getDataInicial(), s.getDataFinal());
                int id;
                String sql = "INSERT INTO safra (nome, id_cultura_principal, data_inicial, data_final, status, "
                        + "estimativa_producao, unidade_producao, despesas_fixas, id_area_producao) VALUES (?,?,?,?,?,?,?,?,?) RETURNING idsafra";
                try (PreparedStatement st = c.prepareStatement(sql)) {
                    preencherSafra(st, s);
                    ResultSet rs = st.executeQuery(); rs.next(); id = rs.getInt(1);
                }
                for (SafraTalhao t : s.getTalhoes()) inserirTalhao(c, id, s.getIdAreaProducao(), t);
                c.commit();
                s.setIdSafra(id);
                return id;
            } catch (SQLException | AreaInvalidaException | SobreposicaoException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    public void atualizarCompleto(Safra s) throws SQLException, AreaInvalidaException, SobreposicaoException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                travarSobreposicao(c);
                validarSobreposicao(c, s.getIdSafra(), s.getStatus(), idsQuadras(s.getTalhoes()), s.getDataInicial(), s.getDataFinal());
                String sql = "UPDATE safra SET nome=?, id_cultura_principal=?, data_inicial=?, data_final=?, status=?, "
                        + "estimativa_producao=?, unidade_producao=?, despesas_fixas=?, id_area_producao=? WHERE idsafra=?";
                try (PreparedStatement st = c.prepareStatement(sql)) {
                    preencherSafra(st, s);
                    st.setInt(10, s.getIdSafra());
                    st.executeUpdate();
                }
                try (PreparedStatement d = c.prepareStatement("DELETE FROM safra_talhao WHERE id_safra=?")) {
                    d.setInt(1, s.getIdSafra()); d.executeUpdate();
                }
                for (SafraTalhao t : s.getTalhoes()) inserirTalhao(c, s.getIdSafra(), s.getIdAreaProducao(), t);
                c.commit();
            } catch (SQLException | AreaInvalidaException | SobreposicaoException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    /**
     * Serializa as gravações de safra na transação corrente (lock consultivo liberado no
     * commit/rollback): duas gravações simultâneas não passam juntas pela validação de sobreposição.
     */
    private void travarSobreposicao(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT pg_advisory_xact_lock(hashtext('safra_sobreposicao'))")) {
            ps.execute();
        }
    }

    private static List<Integer> idsQuadras(List<SafraTalhao> talhoes) {
        List<Integer> l = new ArrayList<>();
        if (talhoes != null) for (SafraTalhao t : talhoes) l.add(t.getIdQuadra());
        return l;
    }

    /**
     * Regra de sobreposição: um talhão não pode estar em duas safras com períodos que se cruzam
     * (inicio ≤ fim da outra E fim ≥ início da outra). Só contam safras PLANEJADA/EM_ANDAMENTO:
     * uma FINALIZADA está encerrada (trava lançamentos e o resolverSafra já prefere as abertas),
     * então pode haver uma safra nova começando antes do fim nominal de uma já finalizada. Pelo
     * mesmo motivo, gravar uma safra como FINALIZADA não é bloqueado. idSafraAtual = 0 no create;
     * no update, a própria safra não conta.
     */
    private void validarSobreposicao(Connection c, int idSafraAtual, String status, List<Integer> quadras,
                                     LocalDate ini, LocalDate fim) throws SQLException, SobreposicaoException {
        if ("FINALIZADA".equals(status) || quadras.isEmpty() || ini == null || fim == null) return;
        String sql = "SELECT q.nome_quadra, o.nome, o.data_inicial, o.data_final FROM safra o "
                + "JOIN safra_talhao ot ON ot.id_safra=o.idsafra JOIN quadra q ON q.idquadra=ot.id_quadra "
                + "WHERE ot.id_quadra = ANY(?) AND o.idsafra <> ? AND o.status <> 'FINALIZADA' "
                + "AND o.data_inicial <= ? AND o.data_final >= ? ORDER BY q.nome_quadra, o.data_inicial";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setArray(1, c.createArrayOf("integer", quadras.toArray()));
            ps.setInt(2, idSafraAtual);
            ps.setDate(3, Date.valueOf(fim)); ps.setDate(4, Date.valueOf(ini));
            ResultSet rs = ps.executeQuery();
            if (!rs.next()) return;
            java.time.format.DateTimeFormatter br = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
            String msg = "O talhão " + rs.getString(1) + " já está na safra '" + rs.getString(2) + "' ("
                    + rs.getDate(3).toLocalDate().format(br) + " a " + rs.getDate(4).toLocalDate().format(br) + ").";
            int outros = 0;
            while (rs.next()) outros++;
            if (outros > 0) msg += " Há mais " + outros + " conflito(s) de talhão nesse período.";
            throw new SobreposicaoException(msg + " Ajuste o período ou retire o talhão.");
        }
    }

    private void preencherSafra(PreparedStatement st, Safra s) throws SQLException {
        st.setString(1, s.getNome());
        if (s.getIdCulturaPrincipal() != null) st.setInt(2, s.getIdCulturaPrincipal()); else st.setNull(2, Types.INTEGER);
        st.setDate(3, Date.valueOf(s.getDataInicial()));
        st.setDate(4, Date.valueOf(s.getDataFinal()));
        st.setString(5, s.getStatus() != null ? s.getStatus() : "PLANEJADA");
        st.setBigDecimal(6, nz(s.getEstimativaProducao()));
        st.setString(7, s.getUnidadeProducao() != null ? s.getUnidadeProducao() : "SACA");
        st.setBigDecimal(8, nz(s.getDespesasFixas()));
        if (s.getIdAreaProducao() != null) st.setInt(9, s.getIdAreaProducao()); else st.setNull(9, Types.INTEGER);
    }

    /**
     * Insere um vínculo talhão, validando a área destinada contra a área real do talhão e (bug 19
     * do E2E 09/12) que o talhão existe e pertence à Área de Produção da safra.
     */
    private void inserirTalhao(Connection c, int idSafra, Integer idArea, SafraTalhao t) throws SQLException, AreaInvalidaException {
        BigDecimal areaReal = BigDecimal.ZERO; String nomeQ = "talhão"; Integer areaDoTalhao = null; boolean existe = false;
        try (PreparedStatement q = c.prepareStatement("SELECT nome_quadra, area_ha, idareaproducao FROM quadra WHERE idquadra=?")) {
            q.setInt(1, t.getIdQuadra());
            try (ResultSet rs = q.executeQuery()) {
                if (rs.next()) {
                    existe = true; nomeQ = rs.getString(1); areaReal = nz(rs.getBigDecimal(2));
                    areaDoTalhao = (Integer) rs.getObject(3);
                }
            }
        }
        if (!existe) throw new AreaInvalidaException("Talhão #" + t.getIdQuadra() + " não encontrado.");
        if (idArea == null || !idArea.equals(areaDoTalhao)) {
            throw new AreaInvalidaException("O talhão \"" + nomeQ + "\" não pertence à Área de Produção da safra.");
        }
        if (areaReal.signum() > 0 && nz(t.getAreaDestinadaHa()).compareTo(areaReal) > 0) {
            throw new AreaInvalidaException("Área destinada (" + t.getAreaDestinadaHa().toPlainString()
                    + " ha) excede a área real do talhão \"" + nomeQ + "\" (" + areaReal.toPlainString() + " ha).");
        }
        try (PreparedStatement st = c.prepareStatement(
                "INSERT INTO safra_talhao (id_safra, id_quadra, area_destinada_ha) VALUES (?,?,?)")) {
            st.setInt(1, idSafra); st.setInt(2, t.getIdQuadra()); st.setBigDecimal(3, nz(t.getAreaDestinadaHa()));
            st.executeUpdate();
        }
    }

    /** Muda o status; voltar a PLANEJADA/EM_ANDAMENTO passa pela mesma regra de sobreposição. */
    public void definirStatus(int idSafra, String status) throws SQLException, SobreposicaoException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                travarSobreposicao(c);
                Safra s = buscarPorId2(c, idSafra);
                if (s != null) {
                    validarSobreposicao(c, idSafra, status, idsQuadras(listarTalhoes(c, idSafra)),
                            s.getDataInicial(), s.getDataFinal());
                }
                try (PreparedStatement st = c.prepareStatement("UPDATE safra SET status=? WHERE idsafra=?")) {
                    st.setString(1, status); st.setInt(2, idSafra); st.executeUpdate();
                }
                c.commit();
            } catch (SQLException | SobreposicaoException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    public Safra buscarPorId(int id) throws SQLException {
        String sql = "SELECT s.*, al.nomeproduto AS cultura_nome, ar.propriedadeareaproducao AS area_nome FROM safra s "
                + "LEFT JOIN alimento al ON al.idproduto=s.id_cultura_principal "
                + "LEFT JOIN areaproducao ar ON ar.idareaproducao=s.id_area_producao WHERE s.idsafra=?";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, id);
            ResultSet rs = st.executeQuery();
            if (!rs.next()) return null;
            Safra s = map(rs);
            s.setTalhoes(listarTalhoes(c, id));
            return s;
        }
    }

    public List<Safra> listar() throws SQLException {
        String sql = "SELECT s.*, al.nomeproduto AS cultura_nome, ar.propriedadeareaproducao AS area_nome FROM safra s "
                + "LEFT JOIN alimento al ON al.idproduto=s.id_cultura_principal "
                + "LEFT JOIN areaproducao ar ON ar.idareaproducao=s.id_area_producao ORDER BY s.data_inicial DESC";
        List<Safra> l = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql); ResultSet rs = st.executeQuery()) {
            while (rs.next()) l.add(map(rs));
        }
        return l;
    }

    private List<SafraTalhao> listarTalhoes(Connection c, int idSafra) throws SQLException {
        List<SafraTalhao> l = new ArrayList<>();
        String sql = "SELECT st.*, q.nome_quadra, q.numero_plantas, q.area_ha, a.nomeproduto AS alimento_nome "
                + "FROM safra_talhao st JOIN quadra q ON q.idquadra=st.id_quadra "
                + "LEFT JOIN alimento a ON a.idproduto=q.id_alimento WHERE st.id_safra=? ORDER BY st.id";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idSafra);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                SafraTalhao t = new SafraTalhao();
                t.setId(rs.getInt("id")); t.setIdSafra(idSafra); t.setIdQuadra(rs.getInt("id_quadra"));
                t.setQuadraNome(rs.getString("nome_quadra")); t.setNumeroPlantas(rs.getInt("numero_plantas"));
                t.setAreaHa(rs.getBigDecimal("area_ha")); t.setAreaDestinadaHa(rs.getBigDecimal("area_destinada_ha"));
                t.setAlimentoNome(rs.getString("alimento_nome"));
                l.add(t);
            }
        }
        return l;
    }

    /* ======================= TRAVA / RESOLUÇÃO ======================= */

    /**
     * Resolve a safra de um talhão numa data (talhão ∈ safra_talhao e data no
     * período). Prioriza EM_ANDAMENTO; retorna [idsafra, nome, status] ou null.
     */
    public String[] resolverSafra(int idQuadra, LocalDate data) throws SQLException {
        String sql = "SELECT s.idsafra, s.nome, s.status FROM safra s "
                + "JOIN safra_talhao st ON st.id_safra=s.idsafra "
                + "WHERE st.id_quadra=? AND ? BETWEEN s.data_inicial AND s.data_final "
                + "ORDER BY CASE s.status WHEN 'EM_ANDAMENTO' THEN 0 WHEN 'PLANEJADA' THEN 1 ELSE 2 END, s.idsafra LIMIT 1";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idQuadra); st.setDate(2, Date.valueOf(data));
            ResultSet rs = st.executeQuery();
            if (rs.next()) return new String[]{ String.valueOf(rs.getInt(1)), rs.getString(2), rs.getString(3) };
        }
        return null;
    }

    /* ======================= APURAÇÃO DE CUSTOS ======================= */

    /**
     * Painel de custos da safra (COE + rateio + indicadores). Considera apenas
     * as atividades CONCLUÍDAS dos talhões da safra dentro do período — ou seja,
     * o custo efetivamente realizado. Atividades PLANEJADA/EM_ANDAMENTO são
     * pré-agendamentos e não entram no consolidado (a baixa de estoque também só
     * ocorre ao finalizar). Coerente com o card da Área e os relatórios.
     */
    public Map<String, Object> resumoFinanceiro(int idSafra) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection c = new PostgresConnection().getConnection()) {
            Safra s = buscarPorId2(c, idSafra);
            if (s == null) return out;

            // COE por componente (só atividades CONCLUÍDAS: custo efetivamente realizado.
            // PLANEJADA/EM_ANDAMENTO são pré-agendamentos e não entram no custo consolidado —
            // coerente com o card da Área e com os relatórios de agregação.)
            BigDecimal cInsumos = BigDecimal.ZERO, cMaq = BigDecimal.ZERO, cMo = BigDecimal.ZERO, cDesp = BigDecimal.ZERO;
            String sqlCoe = "SELECT COALESCE(SUM(d.custo_insumos),0) i, COALESCE(SUM(d.custo_maquinas),0) m, "
                    + "COALESCE(SUM(d.custo_mao_obra),0) mo, COALESCE(SUM(d.custo_despesas),0) desp, COUNT(*) n FROM diario_campo d "
                    + "JOIN safra_talhao st ON st.id_quadra=d.id_quadra AND st.id_safra=? "
                    + "WHERE d.data BETWEEN ? AND ? AND d.status = 'CONCLUIDA'";
            int nAtiv = 0;
            try (PreparedStatement ps = c.prepareStatement(sqlCoe)) {
                ps.setInt(1, idSafra); ps.setDate(2, Date.valueOf(s.getDataInicial())); ps.setDate(3, Date.valueOf(s.getDataFinal()));
                ResultSet rs = ps.executeQuery();
                if (rs.next()) { cInsumos = rs.getBigDecimal("i"); cMaq = rs.getBigDecimal("m"); cMo = rs.getBigDecimal("mo"); cDesp = rs.getBigDecimal("desp"); nAtiv = rs.getInt("n"); }
            }
            // Despesas lançadas por execução no Diário (ex.: marmita comprada no dia) — distintas
            // das "despesas fixas" da própria Safra (custo administrativo fixo por safra).
            BigDecimal coe = cInsumos.add(cMaq).add(cMo).add(cDesp);
            BigDecimal despFixas = nz(s.getDespesasFixas());
            BigDecimal custoTotal = coe.add(despFixas);

            // Bases: total de plantas e área destinada
            int totalPlantas = 0; BigDecimal totalArea = BigDecimal.ZERO;
            List<SafraTalhao> talhoes = listarTalhoes(c, idSafra);
            for (SafraTalhao t : talhoes) { totalPlantas += t.getNumeroPlantas(); totalArea = totalArea.add(nz(t.getAreaDestinadaHa())); }

            BigDecimal custoPorPlanta = totalPlantas > 0 ? custoTotal.divide(new BigDecimal(totalPlantas), 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            BigDecimal custoPorHa = totalArea.signum() > 0 ? custoTotal.divide(totalArea, 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            BigDecimal custoPorSaca = nz(s.getEstimativaProducao()).signum() > 0 ? custoTotal.divide(s.getEstimativaProducao(), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;

            // Receitas de venda (romaneios da safra, exceto CANCELADO), por talhão. Vazio se a
            // tabela romaneio ainda não existir — o resumo de custos não depende dela.
            boolean temRomaneio = tabelaExiste(c, "romaneio");
            Map<Integer, BigDecimal[]> recPorQuadra = temRomaneio ? receitasPorQuadra(c, idSafra) : new LinkedHashMap<>();
            BigDecimal[] recTotal = novaReceita();
            for (BigDecimal[] v : recPorQuadra.values()) somarReceita(recTotal, v);

            // Rateio proporcional por talhão (base: numero de plantas)
            List<Map<String, Object>> rateio = new ArrayList<>();
            for (SafraTalhao t : talhoes) {
                BigDecimal part = totalPlantas > 0 ? new BigDecimal(t.getNumeroPlantas()).divide(new BigDecimal(totalPlantas), 6, RoundingMode.HALF_UP) : BigDecimal.ZERO;
                BigDecimal custoRateado = custoTotal.multiply(part).setScale(2, RoundingMode.HALF_UP);
                BigDecimal custoReal = custoRealTalhao(c, idSafra, t.getIdQuadra(), s.getDataInicial(), s.getDataFinal());
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("talhao", t.getQuadraNome()); r.put("alimento", t.getAlimentoNome());
                r.put("numeroPlantas", t.getNumeroPlantas());
                r.put("areaDestinadaHa", t.getAreaDestinadaHa());
                r.put("participacaoPct", part.multiply(new BigDecimal(100)).setScale(2, RoundingMode.HALF_UP));
                r.put("custoRateado", custoRateado); r.put("custoReal", custoReal);
                // Pendências (PLANEJADA/EM_ANDAMENTO): só informativas — não entram no custo.
                Object[] pend = pendenciasTalhao(c, t.getIdQuadra(), s.getDataInicial(), s.getDataFinal());
                r.put("qtdPendentes", pend[0]); r.put("valorPendente", pend[1]);
                // Receita do talhão e resultado = receita líquida − custo lançado no Diário.
                BigDecimal[] rec = recPorQuadra.getOrDefault(t.getIdQuadra(), novaReceita());
                putReceita(r, rec);
                r.put("resultadoTalhao", rec[R_LIQ].subtract(custoReal));
                rateio.add(r);
            }

            out.put("safra", s);
            out.put("qtdAtividades", nAtiv);
            out.put("custoInsumos", cInsumos); out.put("custoMaquinas", cMaq); out.put("custoMaoObra", cMo);
            out.put("custoDespesas", cDesp);
            out.put("coe", coe); out.put("despesasFixas", despFixas); out.put("custoTotal", custoTotal);
            out.put("totalPlantas", totalPlantas); out.put("totalAreaHa", totalArea);
            out.put("custoPorPlanta", custoPorPlanta); out.put("custoPorHa", custoPorHa);
            out.put("custoPorUnidade", custoPorSaca);
            out.put("pctInsumos", pct(cInsumos, custoTotal)); out.put("pctMaquinas", pct(cMaq, custoTotal));
            out.put("pctMaoObra", pct(cMo, custoTotal)); out.put("pctDespesasFixas", pct(despFixas, custoTotal));
            out.put("pctDespesas", pct(cDesp, custoTotal));
            out.put("rateio", rateio);
            // Receitas (romaneios): campos novos, os de custo acima não mudam.
            out.put("temRomaneio", temRomaneio);
            putReceita(out, recTotal);
            out.put("aReceber", recTotal[R_LIQ].subtract(recTotal[R_PAGO]));
            BigDecimal resultado = recTotal[R_LIQ].subtract(custoTotal);
            out.put("resultado", resultado);
            out.put("margemPct", pct(resultado, recTotal[R_LIQ]));
            // Romaneios sem talhão (ou de talhão fora da safra) entram no total, não no rateio.
            BigDecimal recNosTalhoes = BigDecimal.ZERO;
            for (SafraTalhao t : talhoes) {
                BigDecimal[] v = recPorQuadra.get(t.getIdQuadra());
                if (v != null) recNosTalhoes = recNosTalhoes.add(v[R_LIQ]);
            }
            out.put("receitaLiquidaSemTalhao", recTotal[R_LIQ].subtract(recNosTalhoes));
        }
        return out;
    }

    // Índices do vetor de receita: bruta, despesas de venda, líquida, recebido, qtd, caixas.
    private static final int R_BRUTA = 0, R_DESP = 1, R_LIQ = 2, R_PAGO = 3, R_QTD = 4, R_CX = 5;

    private static BigDecimal[] novaReceita() {
        BigDecimal[] v = new BigDecimal[6];
        java.util.Arrays.fill(v, BigDecimal.ZERO);
        return v;
    }

    private static void somarReceita(BigDecimal[] acc, BigDecimal[] v) {
        for (int i = 0; i < acc.length; i++) acc[i] = acc[i].add(v[i]);
    }

    private static void putReceita(Map<String, Object> m, BigDecimal[] v) {
        m.put("receitaBruta", v[R_BRUTA]); m.put("despesasVenda", v[R_DESP]);
        m.put("receitaLiquida", v[R_LIQ]); m.put("recebido", v[R_PAGO]);
        m.put("qtdRomaneios", v[R_QTD].intValue()); m.put("caixasVendidas", v[R_CX]);
    }

    /** Somas dos romaneios não cancelados da safra, por id_quadra (chave null = sem talhão). */
    private Map<Integer, BigDecimal[]> receitasPorQuadra(Connection c, int idSafra) throws SQLException {
        Map<Integer, BigDecimal[]> m = new LinkedHashMap<>();
        String sql = "SELECT id_quadra, COALESCE(SUM(valor_bruto),0), COALESCE(SUM(total_despesas),0), "
                + "COALESCE(SUM(valor_liquido),0), COALESCE(SUM(valor_pago),0), COUNT(*), COALESCE(SUM(total_caixas),0) "
                + "FROM romaneio WHERE id_safra=? AND status <> 'CANCELADO' GROUP BY id_quadra";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idSafra);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                BigDecimal[] v = novaReceita();
                for (int i = 0; i < 6; i++) v[i] = nz(rs.getBigDecimal(i + 2));
                int q = rs.getInt(1);
                m.put(rs.wasNull() ? null : q, v);
            }
        }
        return m;
    }

    private static boolean tabelaExiste(Connection c, String tabela) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT to_regclass(?) IS NOT NULL")) {
            ps.setString(1, "public." + tabela);
            ResultSet rs = ps.executeQuery();
            return rs.next() && rs.getBoolean(1);
        }
    }

    private BigDecimal custoRealTalhao(Connection c, int idSafra, int idQuadra, LocalDate ini, LocalDate fim) throws SQLException {
        String sql = "SELECT COALESCE(SUM(custo_total),0) FROM diario_campo WHERE id_quadra=? AND data BETWEEN ? AND ? AND status = 'CONCLUIDA'";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idQuadra); ps.setDate(2, Date.valueOf(ini)); ps.setDate(3, Date.valueOf(fim));
            ResultSet rs = ps.executeQuery();
            return rs.next() ? nz(rs.getBigDecimal(1)) : BigDecimal.ZERO;
        }
    }

    /** Qtd e soma de custo_total das atividades PLANEJADA/EM_ANDAMENTO do talhão no período: {Integer, BigDecimal}. */
    private Object[] pendenciasTalhao(Connection c, int idQuadra, LocalDate ini, LocalDate fim) throws SQLException {
        String sql = "SELECT COUNT(*), COALESCE(SUM(custo_total),0) FROM diario_campo WHERE id_quadra=? AND data BETWEEN ? AND ? "
                + "AND status IN ('PLANEJADA','EM_ANDAMENTO')";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idQuadra); ps.setDate(2, Date.valueOf(ini)); ps.setDate(3, Date.valueOf(fim));
            ResultSet rs = ps.executeQuery();
            return rs.next() ? new Object[]{ rs.getInt(1), nz(rs.getBigDecimal(2)) } : new Object[]{ 0, BigDecimal.ZERO };
        }
    }

    private Safra buscarPorId2(Connection c, int id) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(
                "SELECT s.*, al.nomeproduto AS cultura_nome, ar.propriedadeareaproducao AS area_nome FROM safra s "
                + "LEFT JOIN alimento al ON al.idproduto=s.id_cultura_principal "
                + "LEFT JOIN areaproducao ar ON ar.idareaproducao=s.id_area_producao WHERE s.idsafra=?")) {
            st.setInt(1, id);
            ResultSet rs = st.executeQuery();
            return rs.next() ? map(rs) : null;
        }
    }

    private static BigDecimal pct(BigDecimal parte, BigDecimal total) {
        if (total == null || total.signum() == 0) return BigDecimal.ZERO;
        return parte.multiply(new BigDecimal(100)).divide(total, 2, RoundingMode.HALF_UP);
    }

    private Safra map(ResultSet rs) throws SQLException {
        Safra s = new Safra();
        s.setIdSafra(rs.getInt("idsafra")); s.setNome(rs.getString("nome"));
        s.setIdCulturaPrincipal((Integer) rs.getObject("id_cultura_principal")); s.setCulturaNome(rs.getString("cultura_nome"));
        Date di = rs.getDate("data_inicial"); s.setDataInicial(di != null ? di.toLocalDate() : null);
        Date df = rs.getDate("data_final"); s.setDataFinal(df != null ? df.toLocalDate() : null);
        s.setStatus(rs.getString("status")); s.setEstimativaProducao(rs.getBigDecimal("estimativa_producao"));
        s.setUnidadeProducao(rs.getString("unidade_producao")); s.setDespesasFixas(rs.getBigDecimal("despesas_fixas"));
        s.setIdAreaProducao((Integer) rs.getObject("id_area_producao")); s.setAreaProducaoNome(rs.getString("area_nome"));
        return s;
    }

    private static BigDecimal nz(BigDecimal v) { return v != null ? v : BigDecimal.ZERO; }
}
