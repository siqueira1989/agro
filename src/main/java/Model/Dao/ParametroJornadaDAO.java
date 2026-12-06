package Model.Dao;

import Model.Model.ParametroJornada;
import Service.JornadaVigente;
import Util.PostgresConnection;

import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Vigências de jornada (tabela parametro_jornada, V40). Só lista e inclui — nunca apaga. */
public class ParametroJornadaDAO {

    private static final long TTL_MS = 30_000L;
    private static volatile List<ParametroJornada> cache;
    private static volatile long expira;

    public List<ParametroJornada> listar() throws SQLException {
        String sql = "SELECT vigencia_inicio, horas_semanais, divisor_mensal, max_dias_consecutivos, "
                   + "domingo_folga_a_cada_semanas, descricao FROM parametro_jornada ORDER BY vigencia_inicio";
        List<ParametroJornada> l = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                l.add(new ParametroJornada(rs.getDate(1).toLocalDate(), rs.getBigDecimal(2), rs.getBigDecimal(3),
                        rs.getInt(4), rs.getInt(5), rs.getString(6)));
            }
        }
        return l;
    }

    /** Vigência da data: a mais recente com início &lt;= data (cache curto; sem banco, usa 44 h/220). */
    public ParametroJornada vigenteEm(LocalDate data) throws SQLException {
        List<ParametroJornada> l = cache;
        if (l == null || System.currentTimeMillis() > expira) {
            l = listar();
            cache = l;
            expira = System.currentTimeMillis() + TTL_MS;
        }
        return JornadaVigente.em(l, data);
    }

    /** Inclui uma vigência nova; data já existente é recusada (não sobrescreve). */
    public void incluir(ParametroJornada p) throws SQLException {
        String sql = "INSERT INTO parametro_jornada (vigencia_inicio, horas_semanais, divisor_mensal, "
                   + "max_dias_consecutivos, domingo_folga_a_cada_semanas, descricao) VALUES (?,?,?,?,?,?)";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(p.vigenciaInicio()));
            ps.setBigDecimal(2, p.horasSemanais());
            ps.setBigDecimal(3, p.divisorMensal());
            ps.setInt(4, p.maxDiasConsecutivos());
            ps.setInt(5, p.domingoFolgaACadaSemanas());
            ps.setString(6, p.descricao());
            ps.executeUpdate();
        }
        cache = null;
    }

    public static void limparCache() { cache = null; }
}
