package Model.Dao;

import Util.PostgresConnection;

import java.sql.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Chaves de cálculo do módulo CLT (parametro_folha_chave, V41). Cache curto: troca vale sem reiniciar. */
public class ParametroFolhaChaveDAO {

    public static final Map<String, String> PADRAO = Map.of(
            "domingo_regra", "ESCALA", "divisor_modo", "DIA", "validacao_sem_escala", "SIM");
    public static final Map<String, Set<String>> PERMITIDOS = Map.of(
            "domingo_regra", Set.of("ESCALA", "LEGADO"),
            "divisor_modo", Set.of("DIA", "FIM_MES"),
            "validacao_sem_escala", Set.of("SIM", "NAO"));

    private static final long TTL_MS = 15_000L;
    private static volatile Map<String, String> cache;
    private static volatile long expira;

    /** Valor da chave; sem banco ou sem linha, o padrão. */
    public static String valor(String chave) {
        Map<String, String> m = cache;
        if (m == null || System.currentTimeMillis() > expira) {
            try {
                m = new ParametroFolhaChaveDAO().listarValores();
                cache = m;
                expira = System.currentTimeMillis() + TTL_MS;
            } catch (SQLException e) {
                Util.LogUtil.aviso(ParametroFolhaChaveDAO.class, "Não foi possível ler parametro_folha_chave; usando padrões.", e);
                m = Map.of();
            }
        }
        String v = m.get(chave);
        return v != null ? v : PADRAO.get(chave);
    }

    public Map<String, String> listarValores() throws SQLException {
        Map<String, String> m = new LinkedHashMap<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT chave, valor FROM parametro_folha_chave");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) m.put(rs.getString(1), rs.getString(2));
        }
        return m;
    }

    public java.util.List<Map<String, Object>> listar() throws SQLException {
        java.util.List<Map<String, Object>> l = new java.util.ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT chave, valor, descricao, atualizado_em FROM parametro_folha_chave ORDER BY chave");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("chave", rs.getString(1));
                m.put("valor", rs.getString(2));
                m.put("descricao", rs.getString(3));
                m.put("atualizadoEm", String.valueOf(rs.getTimestamp(4)));
                m.put("permitidos", PERMITIDOS.get(rs.getString(1)));
                l.add(m);
            }
        }
        return l;
    }

    public void salvar(String chave, String valor, Integer usuario) throws SQLException {
        if (!PERMITIDOS.containsKey(chave) || !PERMITIDOS.get(chave).contains(valor)) {
            throw new IllegalArgumentException("Chave/valor inválido: " + chave + " = " + valor);
        }
        String sql = "INSERT INTO parametro_folha_chave (chave, valor, atualizado_por) VALUES (?,?,?) "
                   + "ON CONFLICT (chave) DO UPDATE SET valor = EXCLUDED.valor, atualizado_em = now(), atualizado_por = EXCLUDED.atualizado_por";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, chave);
            ps.setString(2, valor);
            if (usuario != null) ps.setInt(3, usuario); else ps.setNull(3, Types.INTEGER);
            ps.executeUpdate();
        }
        cache = null;
    }
}
