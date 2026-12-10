package Model.Dao;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import Model.Model.Parceiro;
import Security.BlindIndex;
import Security.SensitiveData;
import Util.PostgresConnection;

/**
 * DAO de parceiros.
 *
 * <p>LGPD (V42): CNPJ, inscrição estadual, CEP, complemento, logradouro e
 * bairro são gravados cifrados com AES-256-GCM ({@link SensitiveData}). A
 * busca/unicidade por CNPJ usa o índice cego {@code cnpj_bidx}
 * (HMAC-SHA256), com fallback para linhas legadas ainda em texto puro.
 * Cidade e UF continuam em claro (baixa identificabilidade, usadas em
 * relatórios).</p>
 */
public class ParceiroDAO {

	/*Cadastrar de parceiro*/

    public void addParceiro(Parceiro parceiro) throws SQLException {
        // P0-4: a conexao era aberta fora do try e NUNCA fechada.
        // P0-5: a SQLException era engolida e o servlet respondia "sucesso".
        String sql = "INSERT INTO parceiro ("
            + "nomepessoa, usuariopessoa, senhapessoa, nivelpessoa, "
            + "situacaopessoa, emailpessoa,cep ,numero, complemento, "
            + "telefonepessoa, cnpjPessoaCnpj, razaosocialpessoacnpj, "
            + "inscricaoestadualpessoacnpj, siteparceiro, tipo_parceiro, "
            + "logradouro, bairro, cidade, uf, cnpj_bidx) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = conexao.prepareStatement(sql)) {

            stmt.setString(1, parceiro.getNomePessoa());
            stmt.setString(2, parceiro.getUsuarioPessoa());
            stmt.setString(3, Util.SenhaUtil.hashOuVazio(parceiro.getSenhaPessoa()));  // P0-2
            stmt.setString(4, parceiro.getNivelPessoa());
            stmt.setBoolean(5, parceiro.isSituacaoPessoa());
            stmt.setString(6, parceiro.getEmailPessoa());
            stmt.setString(7, SensitiveData.proteger(parceiro.getCep(), SensitiveData.CTX_PESSOA_CEP));
            stmt.setInt(8, parceiro.getNumero());
            stmt.setString(9, SensitiveData.proteger(parceiro.getComplemento(), SensitiveData.CTX_PESSOA_COMPLEMENTO));
            stmt.setString(10, parceiro.getTelefonePessoa());
            stmt.setString(11, SensitiveData.proteger(parceiro.getCnpjPessoaCnpj(), SensitiveData.CTX_CNPJ));
            stmt.setString(12, parceiro.getRazaoSocialPessoaCnpj());
            stmt.setString(13, SensitiveData.proteger(parceiro.getInscricaoEstadualPessoaCnpj(), SensitiveData.CTX_INSCRICAO_ESTADUAL));
            stmt.setString(14, parceiro.getSiteparceiro());
            stmt.setString(15, Model.Model.TipoParceiro.normalizar(parceiro.getTipoParceiro()));
            stmt.setString(16, SensitiveData.proteger(parceiro.getLogradouro(), SensitiveData.CTX_PARC_LOGRADOURO));
            stmt.setString(17, SensitiveData.proteger(parceiro.getBairro(), SensitiveData.CTX_PARC_BAIRRO));
            stmt.setString(18, parceiro.getCidade());
            stmt.setString(19, parceiro.getUf());
            stmt.setString(20, SensitiveData.indiceCnpj(parceiro.getCnpjPessoaCnpj()));
            stmt.executeUpdate();
        }
    }

    /*Lista por id*/
    public Parceiro getParceiroById(int id) throws SQLException {
        String sql = "SELECT * FROM parceiro where idPessoa = ?";
        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = conexao.prepareStatement(sql)) {
            stmt.setInt(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? mapear(rs) : null;
            }
        }
    }

    /*Listar tudo*/
    public List<Parceiro> listAllParceiro() throws SQLException {
        return listarPorTipo(null);
    }

    /**
     * O CNPJ ja esta cadastrado?
     *
     * <p>P0-4/P0-5: uma falha do banco não pode virar "CNPJ inédito"; a exceção
     * sobe e o cadastro é interrompido. LGPD: compara pelo índice cego.</p>
     */
    public boolean existeCNPJ(String cnpj) throws SQLException {
        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = prepararBuscaCnpj(conexao, "SELECT 1 FROM parceiro", cnpj, " LIMIT 1");
             ResultSet rs = stmt.executeQuery()) {
            return rs.next();
        }
    }

    /**
     * E2E 2026-12-09 (bug 13): o CNPJ já pertence a <b>outro</b> parceiro? Usado no update,
     * para o próprio registro não contar como duplicado. Mesma busca de {@link #existeCNPJ}.
     */
    public boolean existeCNPJEmOutroParceiro(String cnpj, int idIgnorar) throws SQLException {
        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = prepararBuscaCnpj(conexao, "SELECT idpessoa FROM parceiro", cnpj, "");
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                if (rs.getInt(1) != idIgnorar) return true;
            }
            return false;
        }
    }

    /*Contagenm do total ativos*/
    public int contarPorSituacao(boolean ativo) throws SQLException {
        String sql = "SELECT COUNT(*) FROM parceiro WHERE situacaopessoa = ?";
        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = conexao.prepareStatement(sql)) {
            stmt.setBoolean(1, ativo);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /*Contagem de todo*/
    public int contarTodos() throws SQLException {
        String sql = "SELECT COUNT(*) FROM parceiro";
        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = conexao.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    /*Verificação id para perceiro*/
    public Integer obterIdPArceiroPorCNPJ(String cnpj) throws SQLException {
        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = prepararBuscaCnpj(conexao, "SELECT idpessoa FROM parceiro", cnpj, " LIMIT 1");
             ResultSet rs = stmt.executeQuery()) {
            return rs.next() ? rs.getInt("idpessoa") : null;
        }
    }

    public void updateParceiro(Parceiro parceiro) throws SQLException {
        String sql = "UPDATE parceiro SET "
            // P0-2: senha em branco no formulario mantem a atual.
            + "nomepessoa = ?, usuariopessoa = ?, "
            + "senhapessoa = COALESCE(NULLIF(?, ''), senhapessoa), "
            + "nivelpessoa = ?, situacaopessoa = ?, emailpessoa = ?,"
            + "numero = ?, complemento = ?, cep = ?, "
            + "telefonepessoa = ?, cnpjPessoaCnpj = ?, razaosocialpessoacnpj = ?,"
            + "inscricaoestadualpessoacnpj = ?, siteparceiro = ?, tipo_parceiro = ?, "
            + "logradouro = ?, bairro = ?, cidade = ?, uf = ?, cnpj_bidx = ? WHERE idpessoa = ?";

        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = conexao.prepareStatement(sql)) {

            stmt.setString(1, parceiro.getNomePessoa());
            stmt.setString(2, parceiro.getUsuarioPessoa());
            stmt.setString(3, Util.SenhaUtil.hashOuVazio(parceiro.getSenhaPessoa()));  // P0-2
            stmt.setString(4, parceiro.getNivelPessoa());
            stmt.setBoolean(5, parceiro.isSituacaoPessoa());
            stmt.setString(6, parceiro.getEmailPessoa());
            stmt.setInt(7, parceiro.getNumero());
            stmt.setString(8, SensitiveData.proteger(parceiro.getComplemento(), SensitiveData.CTX_PESSOA_COMPLEMENTO));
            stmt.setString(9, SensitiveData.proteger(parceiro.getCep(), SensitiveData.CTX_PESSOA_CEP));
            stmt.setString(10, parceiro.getTelefonePessoa());
            stmt.setString(11, SensitiveData.proteger(parceiro.getCnpjPessoaCnpj(), SensitiveData.CTX_CNPJ));
            stmt.setString(12, parceiro.getRazaoSocialPessoaCnpj());
            stmt.setString(13, SensitiveData.proteger(parceiro.getInscricaoEstadualPessoaCnpj(), SensitiveData.CTX_INSCRICAO_ESTADUAL));
            stmt.setString(14, parceiro.getSiteparceiro());
            stmt.setString(15, Model.Model.TipoParceiro.normalizar(parceiro.getTipoParceiro()));
            stmt.setString(16, SensitiveData.proteger(parceiro.getLogradouro(), SensitiveData.CTX_PARC_LOGRADOURO));
            stmt.setString(17, SensitiveData.proteger(parceiro.getBairro(), SensitiveData.CTX_PARC_BAIRRO));
            stmt.setString(18, parceiro.getCidade());
            stmt.setString(19, parceiro.getUf());
            stmt.setString(20, SensitiveData.indiceCnpj(parceiro.getCnpjPessoaCnpj()));
            stmt.setInt(21, parceiro.getIdPessoa());
            stmt.executeUpdate();
        }
    }

    /* Lista parceiros por tipo de negócio (PARCEIRO | FORNECEDOR | INSUMO).
       Passar null/"" retorna todos. */
    public List<Parceiro> listarPorTipo(String tipo) throws SQLException {
        List<Parceiro> lista = new ArrayList<>();
        boolean filtrar = tipo != null && !tipo.isBlank();
        String sql = "SELECT * FROM parceiro"
                   + (filtrar ? " WHERE tipo_parceiro = ?" : "")
                   + " ORDER BY nomepessoa";

        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = conexao.prepareStatement(sql)) {

            if (filtrar) stmt.setString(1, tipo.trim().toUpperCase());
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) lista.add(mapear(rs));
            }
        }
        return lista;
    }

    /* Conta parceiros por tipo de negócio. */
    public int contarPorTipo(String tipo) throws SQLException {
        String sql = "SELECT COUNT(*) FROM parceiro WHERE tipo_parceiro = ?";
        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = conexao.prepareStatement(sql)) {
            stmt.setString(1, tipo == null ? "" : tipo.trim().toUpperCase());
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /** Desativa o parceiro (exclusao logica). */
    public void deleteParceiro(int id, Boolean situacao) throws SQLException {
        String sql = "UPDATE parceiro SET situacaopessoa = ? WHERE idpessoa = ?";

        try (Connection conexao = new PostgresConnection().getConnection();
             PreparedStatement stmt = conexao.prepareStatement(sql)) {

            stmt.setBoolean(1, situacao != null && situacao);
            stmt.setInt(2, id);
            stmt.executeUpdate();
        }
    }

    /* ======================== LGPD: helpers ======================== */

    /** ResultSet → Parceiro, decifrando os campos protegidos. A senha nunca sai do banco (P0-2). */
    private static Parceiro mapear(ResultSet rs) throws SQLException {
        Parceiro parceiro = new Parceiro(
            rs.getInt("idpessoa"),
            rs.getString("nomepessoa"),
            rs.getString("usuariopessoa"),
            null /* P0-2: a senha nunca sai do banco */,
            rs.getString("nivelpessoa"),
            rs.getBoolean("situacaopessoa"),
            rs.getString("emailpessoa"),
            rs.getString("telefonepessoa"),
            SensitiveData.abrir(rs.getString("cep"), SensitiveData.CTX_PESSOA_CEP),
            rs.getInt("numero"),
            SensitiveData.abrir(rs.getString("complemento"), SensitiveData.CTX_PESSOA_COMPLEMENTO),
            SensitiveData.abrir(rs.getString("cnpjpessoacnpj"), SensitiveData.CTX_CNPJ),
            rs.getString("razaosocialpessoacnpj"),
            SensitiveData.abrir(rs.getString("inscricaoestadualpessoacnpj"), SensitiveData.CTX_INSCRICAO_ESTADUAL),
            rs.getString("siteparceiro")
        );
        parceiro.setTipoParceiro(rs.getString("tipo_parceiro"));
        parceiro.setLogradouro(SensitiveData.abrir(rs.getString("logradouro"), SensitiveData.CTX_PARC_LOGRADOURO));
        parceiro.setBairro(SensitiveData.abrir(rs.getString("bairro"), SensitiveData.CTX_PARC_BAIRRO));
        parceiro.setCidade(rs.getString("cidade"));
        parceiro.setUf(rs.getString("uf"));
        return parceiro;
    }

    /**
     * Busca por CNPJ compatível com dados cifrados: compara o índice cego e,
     * para linhas legadas ainda não migradas, o texto puro (formatado ou não).
     */
    private static PreparedStatement prepararBuscaCnpj(Connection conexao, String select, String cnpj,
                                                       String sufixo) throws SQLException {
        String bidx = SensitiveData.indiceCnpj(cnpj);
        String normalizado = BlindIndex.normalizeCnpj(cnpj);
        String sql = select + " WHERE " + (bidx != null ? "cnpj_bidx = ? OR " : "")
                + "cnpjpessoacnpj = ? OR upper(regexp_replace(cnpjpessoacnpj, '[^A-Za-z0-9]', '', 'g')) = ?"
                + sufixo;
        PreparedStatement stmt = conexao.prepareStatement(sql);
        int i = 1;
        if (bidx != null) stmt.setString(i++, bidx);
        stmt.setString(i++, cnpj == null ? "" : cnpj);
        stmt.setString(i, normalizado == null ? "" : normalizado);
        return stmt;
    }
}
