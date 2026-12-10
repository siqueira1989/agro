package Model.Dao;

import Model.Model.FolhaPagamento;
import Model.Model.TipoFuncionario;
import Util.PostgresConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

public class FolhaPagamentoDAO {

    public void inserirLancamento(FolhaPagamento fp, Connection conn) throws SQLException {
        Integer idVinculo = resolverVinculo(conn, fp.getIdFuncionario(), fp.getPeriodo());
        String sql = "INSERT INTO folha_pagamento (idfuncionario, periodo, tipofuncionario, valorcalculado, id_vinculo) "
                + "VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, fp.getIdFuncionario());
            stmt.setString(2, fp.getPeriodo());
            stmt.setObject(3, fp.getTipoFuncionario().name(), java.sql.Types.OTHER);
            stmt.setBigDecimal(4, fp.getValorCalculado());
            if (idVinculo != null) stmt.setInt(5, idVinculo); else stmt.setNull(5, java.sql.Types.INTEGER);
            stmt.executeUpdate();
        }
    }

    /**
     * P7 (teste E2E 09/12/2026): insere a folha inteira com {@code addBatch}. O id_vinculo é
     * resolvido por subconsulta no próprio INSERT (mesma regra de {@link #resolverVinculo}),
     * em vez de um SELECT e um INSERT por funcionário.
     */
    public void inserirLote(List<FolhaPagamento> lancamentos, Connection conn) throws SQLException {
        String sql = "INSERT INTO folha_pagamento (idfuncionario, periodo, tipofuncionario, valorcalculado, id_vinculo) "
                + "VALUES (?, ?, ?, ?, ("
                + "SELECT id_vinculo FROM vinculo_empregaticio WHERE idpessoa=? "
                + "AND (data_admissao IS NULL OR data_admissao <= to_date(?,'YYYY-MM-DD')) "
                + "AND (data_desligamento IS NULL OR data_desligamento >= to_date(?,'YYYY-MM-DD')) "
                + "ORDER BY data_admissao DESC NULLS LAST, id_vinculo DESC LIMIT 1))";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int n = 0;
            for (FolhaPagamento fp : lancamentos) {
                String dia1 = fp.getPeriodo() + "-01";
                stmt.setInt(1, fp.getIdFuncionario());
                stmt.setString(2, fp.getPeriodo());
                stmt.setObject(3, fp.getTipoFuncionario().name(), java.sql.Types.OTHER);
                stmt.setBigDecimal(4, fp.getValorCalculado());
                stmt.setInt(5, fp.getIdFuncionario());
                stmt.setString(6, dia1);
                stmt.setString(7, dia1);
                stmt.addBatch();
                if (++n % 500 == 0) stmt.executeBatch();
            }
            if (n % 500 != 0) stmt.executeBatch();
        }
    }

    /**
     * P7: base da folha de DIARISTA (diária × dias com ponto), EMPREITA (valor acordado) e
     * PRODUCAO (valor por unidade × quantidade lançada no período) numa consulta só, agregada
     * por pessoa — antes eram 1–2 SELECTs por funcionário. Mesmas regras do cálculo anterior.
     */
    public List<FolhaPagamento> calcularBaseNaoClt(String periodo) throws SQLException {
        java.time.YearMonth ym = java.time.YearMonth.parse(periodo);
        String sql =
              "SELECT 'DIARISTA' AS tipo, f.idpessoa, f.nomepessoa, "
            + "       COALESCE(MAX(d.valorpordia),0) * COUNT(p.idponto) AS valor, 1 AS ordem "
            + "FROM funcionario f "
            + "LEFT JOIN funcionariodiarista d ON d.idpessoa = f.idpessoa "
            + "LEFT JOIN ponto_eletronico p ON p.idpessoa = f.idpessoa AND p.dataregistro BETWEEN ? AND ? "
            + "WHERE f.tipofuncionario::text = 'DIARISTA' GROUP BY f.idpessoa, f.nomepessoa "
            + "UNION ALL "
            + "SELECT 'EMPREITA', f.idpessoa, f.nomepessoa, COALESCE(e.valorfixoacordado,0), 2 "
            + "FROM funcionario f LEFT JOIN funcionarioempreita e ON e.idpessoa = f.idpessoa "
            + "WHERE f.tipofuncionario::text = 'EMPREITA' "
            + "UNION ALL "
            + "SELECT 'PRODUCAO', f.idpessoa, f.nomepessoa, "
            + "       COALESCE(lp.total,0) * COALESCE(pr.valorporunidade,0), 3 "
            + "FROM funcionario f LEFT JOIN funcionarioproducao pr ON pr.idpessoa = f.idpessoa "
            + "LEFT JOIN (SELECT idfuncionario, SUM(quantidadeproduzida) AS total FROM lancamento_producao "
            + "           WHERE periodo = ? GROUP BY idfuncionario) lp ON lp.idfuncionario = f.idpessoa "
            + "WHERE f.tipofuncionario::text = 'PRODUCAO' "
            + "ORDER BY 5, 3";
        List<FolhaPagamento> lista = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, java.sql.Date.valueOf(ym.atDay(1)));
            ps.setDate(2, java.sql.Date.valueOf(ym.atEndOfMonth()));
            ps.setString(3, periodo);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    FolhaPagamento fp = new FolhaPagamento();
                    fp.setIdFuncionario(rs.getInt("idpessoa"));
                    fp.setNomeFuncionario(rs.getString("nomepessoa"));
                    fp.setPeriodo(periodo);
                    fp.setTipoFuncionario(Model.Model.TipoFuncionario.valueOf(rs.getString("tipo")));
                    java.math.BigDecimal v = rs.getBigDecimal("valor");
                    fp.setValorCalculado(v != null ? v : java.math.BigDecimal.ZERO);
                    lista.add(fp);
                }
            }
        }
        return lista;
    }

    /** Resolve o id_vinculo do período (primeiro dia do mês), na mesma conexão. */
    private Integer resolverVinculo(Connection conn, int idpessoa, String periodo) throws SQLException {
        String sql = "SELECT id_vinculo FROM vinculo_empregaticio WHERE idpessoa=? "
                + "AND (data_admissao IS NULL OR data_admissao <= to_date(?,'YYYY-MM-DD')) "
                + "AND (data_desligamento IS NULL OR data_desligamento >= to_date(?,'YYYY-MM-DD')) "
                + "ORDER BY data_admissao DESC NULLS LAST, id_vinculo DESC LIMIT 1";
        try (PreparedStatement vs = conn.prepareStatement(sql)) {
            vs.setInt(1, idpessoa);
            vs.setString(2, periodo + "-01");
            vs.setString(3, periodo + "-01");
            try (ResultSet rs = vs.executeQuery()) {
                if (rs.next()) { int id = rs.getInt(1); return rs.wasNull() ? null : id; }
            }
        }
        return null;
    }

    public List<FolhaPagamento> listByPeriodo(String periodo) throws SQLException {
        List<FolhaPagamento> lista = new ArrayList<>();
        String sql = "SELECT fp.idfolha, fp.idfuncionario, fp.periodo, fp.tipofuncionario, "
                + "fp.valorcalculado, fp.datageracao, p.nomepessoa "
                + "FROM folha_pagamento fp "
                + "JOIN pessoa p ON p.idpessoa = fp.idfuncionario "
                + "WHERE fp.periodo=? ORDER BY p.nomepessoa";
        try (Connection conn = new PostgresConnection().getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, periodo);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) lista.add(mapear(rs));
            }
        }
        return lista;
    }

    public List<FolhaPagamento> listByFuncionario(int idFuncionario) throws SQLException {
        List<FolhaPagamento> lista = new ArrayList<>();
        String sql = "SELECT fp.idfolha, fp.idfuncionario, fp.periodo, fp.tipofuncionario, "
                + "fp.valorcalculado, fp.datageracao, p.nomepessoa "
                + "FROM folha_pagamento fp "
                + "JOIN pessoa p ON p.idpessoa = fp.idfuncionario "
                + "WHERE fp.idfuncionario=? ORDER BY fp.periodo DESC";
        try (Connection conn = new PostgresConnection().getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, idFuncionario);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) lista.add(mapear(rs));
            }
        }
        return lista;
    }

    public boolean existeFolhaPeriodo(int idFuncionario, String periodo) throws SQLException {
        String sql = "SELECT 1 FROM folha_pagamento WHERE idfuncionario=? AND periodo=?";
        try (Connection conn = new PostgresConnection().getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, idFuncionario);
            stmt.setString(2, periodo);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    public void deletarPorPeriodo(String periodo, Connection conn) throws SQLException {
        String sql = "DELETE FROM folha_pagamento WHERE periodo=?";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, periodo);
            stmt.executeUpdate();
        }
    }

    private FolhaPagamento mapear(ResultSet rs) throws SQLException {
        FolhaPagamento fp = new FolhaPagamento();
        fp.setIdFolha(rs.getInt("idfolha"));
        fp.setIdFuncionario(rs.getInt("idfuncionario"));
        fp.setNomeFuncionario(rs.getString("nomepessoa"));
        fp.setPeriodo(rs.getString("periodo"));
        fp.setTipoFuncionario(TipoFuncionario.valueOf(rs.getString("tipofuncionario")));
        fp.setValorCalculado(rs.getBigDecimal("valorcalculado"));
        Timestamp ts = rs.getTimestamp("datageracao");
        if (ts != null) fp.setDataGeracao(ts.toLocalDateTime());
        return fp;
    }
}
