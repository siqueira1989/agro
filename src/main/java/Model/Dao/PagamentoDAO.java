package Model.Dao;

import Model.Model.Vinculo;
import Security.FieldCrypto;
import Security.SensitiveData;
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
 * Registro de pagamentos (forma + dados bancários).
 *
 * LGPD / integridade:
 *  - banco, agência, conta e chave PIX são gravados cifrados (AES-256-GCM);
 *  - cada registro recebe um selo de integridade (GMAC, coluna selo_integridade)
 *    sobre favorecido, período, valor, forma, dados bancários e data; a
 *    listagem informa "integridade" = OK | AUSENTE | ADULTERADO para que uma
 *    alteração direta no banco não passe despercebida;
 *  - a listagem devolve conta/chave PIX mascaradas (minimização).
 */
public class PagamentoDAO {

    private final VinculoDAO vinculoDAO = new VinculoDAO();

    public void registrar(int idpessoa, String periodo, String tipoFunc, BigDecimal valor,
                          String forma, String banco, String agencia, String conta,
                          String chavePix, LocalDate dataPagamento, String obs) throws SQLException {
        Integer idVinc = null;
        try {
            Vinculo v = vinculoDAO.buscarPorData(idpessoa, LocalDate.parse(periodo + "-01"));
            if (v != null) idVinc = v.getIdVinculo();
        } catch (Exception ignored) { }

        // Mesmo arredondamento que o NUMERIC(12,2) do banco, para o selo bater na leitura.
        BigDecimal valorFinal = (valor != null ? valor : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        LocalDate data = dataPagamento != null ? dataPagamento : LocalDate.now();
        String selo = SensitiveData.selarPagamento(SensitiveData.canonicoPagamento(
                idpessoa, periodo, tipoFunc, valorFinal, forma, banco, agencia, conta, chavePix, data, obs));

        String sql = "INSERT INTO pagamento (idpessoa, id_vinculo, periodo, tipo_funcionario, valor, "
                + "forma_pagamento, banco, agencia, conta, chave_pix, data_pagamento, observacao, selo_integridade) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idpessoa);
            if (idVinc != null) ps.setInt(2, idVinc); else ps.setNull(2, Types.INTEGER);
            ps.setString(3, periodo);
            ps.setString(4, tipoFunc);
            ps.setBigDecimal(5, valorFinal);
            ps.setString(6, forma);
            ps.setString(7, SensitiveData.proteger(banco, SensitiveData.CTX_PAG_BANCO));
            ps.setString(8, SensitiveData.proteger(agencia, SensitiveData.CTX_PAG_AGENCIA));
            ps.setString(9, SensitiveData.proteger(conta, SensitiveData.CTX_PAG_CONTA));
            ps.setString(10, SensitiveData.proteger(chavePix, SensitiveData.CTX_PAG_CHAVE_PIX));
            ps.setDate(11, Date.valueOf(data));
            ps.setString(12, obs);
            ps.setString(13, selo);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listar(int idpessoa, String periodo) throws SQLException {
        String sql = "SELECT * FROM pagamento WHERE idpessoa=?"
                + (periodo != null && !periodo.isBlank() ? " AND periodo=?" : "")
                + " ORDER BY data_pagamento DESC, idpagamento DESC";
        List<Map<String, Object>> lista = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idpessoa);
            if (periodo != null && !periodo.isBlank()) ps.setString(2, periodo);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String banco   = SensitiveData.abrir(rs.getString("banco"), SensitiveData.CTX_PAG_BANCO);
                    String agencia = SensitiveData.abrir(rs.getString("agencia"), SensitiveData.CTX_PAG_AGENCIA);
                    String conta   = SensitiveData.abrir(rs.getString("conta"), SensitiveData.CTX_PAG_CONTA);
                    String pix     = SensitiveData.abrir(rs.getString("chave_pix"), SensitiveData.CTX_PAG_CHAVE_PIX);
                    LocalDate data = rs.getDate("data_pagamento").toLocalDate();
                    FieldCrypto.SealStatus integridade = SensitiveData.verificarPagamento(
                            SensitiveData.canonicoPagamento(rs.getInt("idpessoa"), rs.getString("periodo"),
                                    rs.getString("tipo_funcionario"), rs.getBigDecimal("valor"),
                                    rs.getString("forma_pagamento"), banco, agencia, conta, pix, data,
                                    rs.getString("observacao")),
                            rs.getString("selo_integridade"));

                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("idPagamento", rs.getInt("idpagamento"));
                    m.put("periodo", rs.getString("periodo"));
                    m.put("valor", rs.getBigDecimal("valor"));
                    m.put("formaPagamento", rs.getString("forma_pagamento"));
                    m.put("banco", banco);
                    m.put("agencia", agencia);
                    m.put("conta", SensitiveData.mascararFinal(conta, 4));
                    m.put("chavePix", SensitiveData.mascararChavePix(pix));
                    m.put("dataPagamento", data.toString());
                    m.put("observacao", rs.getString("observacao"));
                    m.put("integridade", integridade.name());
                    lista.add(m);
                }
            }
        }
        return lista;
    }

    /** Bug 8: total já pago à pessoa no período (base do teto: líquido − já pago). */
    public BigDecimal somarPago(int idpessoa, String periodo) throws SQLException {
        String sql = "SELECT COALESCE(SUM(valor),0) FROM pagamento WHERE idpessoa=? AND periodo=?";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idpessoa);
            ps.setString(2, periodo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO;
            }
        }
    }

    public void excluir(int idPagamento) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM pagamento WHERE idpagamento=?")) {
            ps.setInt(1, idPagamento);
            ps.executeUpdate();
        }
    }
}
