package Model.Dao;

import Model.Model.FuncionarioCLT;
import Model.Model.FuncionarioCLT.StatusEmprego;
import Model.Model.TipoAtividadeRural;
import Model.Model.TipoFuncionario;
import Util.PostgresConnection;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class FuncionarioCLTDAO {

    private static final String COLS =
        // P0-2: senhapessoa foi retirada da lista — nenhuma consulta de leitura traz o hash.
        "idpessoa, nomepessoa, usuariopessoa, nivelpessoa, situacaopessoa, "
      + "emailpessoa, telefonepessoa, cpfpf, datanascimentopf, numero, complemento, cep, "
      + "matriculafuncionario, tipofuncionario, cargofuncionario, "
      + "datainiciofuncionario, datafimfuncionario, "
      // Bug 29 (E2E 09/12/2026): o vínculo ativo é a fonte da verdade dos termos. Havendo vínculo
      // ativo com salário, salário/hora extra/carga vêm dele; a coluna de funcionarioclt fica de
      // reserva (pessoa sem vínculo, ou vínculo com salário 0). A coluna também é sincronizada na
      // readmissão e no reajuste (sincronizarComVinculoAtivo) para quem ainda a lê direto.
      + "CASE WHEN va.salario_mensal > 0 THEN va.salario_mensal ELSE c.salariomensal END AS salariomensal, "
      + "CASE WHEN va.salario_mensal > 0 THEN va.valor_hora_extra ELSE c.valorhoraextra END AS valorhoraextra, "
      + "statusemprego, "
      + "CASE WHEN va.salario_mensal > 0 AND va.carga_horaria_diaria > 0 THEN va.carga_horaria_diaria "
      + "     ELSE c.cargahorariadiaria END AS cargahorariadiaria, "
      + "tipo_atividade_rural";

    /** funcionarioclt + vínculo ativo (o mais recente sem desligamento). */
    private static final String FROM =
        " FROM funcionarioclt c LEFT JOIN LATERAL ("
      + "SELECT salario_mensal, valor_hora_extra, carga_horaria_diaria FROM vinculo_empregaticio ve "
      + "WHERE ve.idpessoa = c.idpessoa AND ve.data_desligamento IS NULL "
      + "ORDER BY ve.id_vinculo DESC LIMIT 1) va ON true ";

    public FuncionarioCLT getCLTById(int id) throws SQLException {
        String sql = "SELECT " + COLS + FROM + "WHERE c.idpessoa=?";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapear(rs) : null;
            }
        }
    }

    public List<FuncionarioCLT> listTodos() throws SQLException {
        return listarPorStatus(null);
    }

    public List<FuncionarioCLT> listarAtivos() throws SQLException {
        return listarPorStatus(StatusEmprego.ATIVO);
    }

    public List<FuncionarioCLT> listarPorStatus(StatusEmprego status) throws SQLException {
        String sql = "SELECT " + COLS + FROM
            + (status != null ? " WHERE c.statusemprego=?" : "")
            + " ORDER BY c.nomepessoa";
        List<FuncionarioCLT> lista = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            if (status != null) ps.setString(1, status.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) lista.add(mapear(rs));
            }
        }
        return lista;
    }

    public void updateSalario(int idFuncionario, java.math.BigDecimal salario,
                              java.math.BigDecimal valorHoraExtra,
                              int cargaHorariaDiaria,
                              TipoAtividadeRural tipoAtividade) throws SQLException {
        String sql = "UPDATE funcionarioclt SET salariomensal=?, valorhoraextra=?, "
                   + "cargahorariadiaria=?, tipo_atividade_rural=CAST(? AS tipo_atividade_rural) "
                   + "WHERE idpessoa=?";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setBigDecimal(1, salario);
            ps.setBigDecimal(2, valorHoraExtra);
            ps.setInt(3, cargaHorariaDiaria);
            ps.setString(4, (tipoAtividade != null ? tipoAtividade : TipoAtividadeRural.LAVOURA).name());
            ps.setInt(5, idFuncionario);
            ps.executeUpdate();
        }
    }

    /**
     * Bug 29: copia salário, hora extra, carga e atividade do vínculo ativo para funcionarioclt
     * (a coluna ficava 0,00 depois da readmissão). Sem vínculo ativo, não mexe.
     */
    public void sincronizarComVinculoAtivo(int idPessoa) throws SQLException {
        String sql = "UPDATE funcionarioclt c SET salariomensal=v.salario_mensal, "
                   + "valorhoraextra=v.valor_hora_extra, cargahorariadiaria=v.carga_horaria_diaria, "
                   + "tipo_atividade_rural=v.tipo_atividade_rural "
                   + "FROM (SELECT salario_mensal, valor_hora_extra, carga_horaria_diaria, tipo_atividade_rural "
                   + "      FROM vinculo_empregaticio WHERE idpessoa=? AND data_desligamento IS NULL "
                   + "      ORDER BY id_vinculo DESC LIMIT 1) v "
                   + "WHERE c.idpessoa=?";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idPessoa);
            ps.setInt(2, idPessoa);
            ps.executeUpdate();
        }
    }

    public void updateStatusEmprego(int idFuncionario, StatusEmprego status) throws SQLException {
        String sql = "UPDATE funcionarioclt SET statusemprego=? WHERE idpessoa=?";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, status.name());
            ps.setInt(2, idFuncionario);
            ps.executeUpdate();
        }
    }

    private FuncionarioCLT mapear(ResultSet rs) throws SQLException {
        FuncionarioCLT f = new FuncionarioCLT(
            rs.getInt("idpessoa"),
            rs.getString("nomepessoa"),
            rs.getString("usuariopessoa"),
            null /* P0-2: a senha nunca sai do banco */,
            rs.getString("nivelpessoa"),
            rs.getBoolean("situacaopessoa"),
            rs.getString("emailpessoa"),
            rs.getString("telefonepessoa"),
            Security.SensitiveData.abrir(rs.getString("cep"), Security.SensitiveData.CTX_PESSOA_CEP),
            rs.getInt("numero"),
            Security.SensitiveData.abrir(rs.getString("complemento"), Security.SensitiveData.CTX_PESSOA_COMPLEMENTO),
            rs.getString("cpfpf"),
            rs.getDate("datanascimentopf") != null
                ? rs.getDate("datanascimentopf").toLocalDate() : null,
            rs.getString("matriculafuncionario"),
            TipoFuncionario.CLT,
            rs.getString("cargofuncionario"),
            rs.getDate("datafimfuncionario") != null
                ? rs.getDate("datafimfuncionario").toLocalDate() : null,
            rs.getDate("datainiciofuncionario") != null
                ? rs.getDate("datainiciofuncionario").toLocalDate() : null
        );
        f.setSalarioMensal(rs.getBigDecimal("salariomensal"));
        f.setValorHoraExtra(rs.getBigDecimal("valorhoraextra"));
        f.setCargaHorariaDiaria(rs.getInt("cargahorariadiaria"));
        String statusStr = rs.getString("statusemprego");
        try {
            f.setStatusEmprego(StatusEmprego.valueOf(statusStr));
        } catch (Exception e) {
            f.setStatusEmprego(StatusEmprego.ATIVO);
        }
        try {
            f.setTipoAtividadeRural(TipoAtividadeRural.valueOf(rs.getString("tipo_atividade_rural")));
        } catch (Exception e) {
            f.setTipoAtividadeRural(TipoAtividadeRural.LAVOURA);
        }
        return f;
    }
}
