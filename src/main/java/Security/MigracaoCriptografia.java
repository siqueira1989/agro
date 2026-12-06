package Security;

import Util.PostgresConnection;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Cifra os dados sensíveis legados (texto puro) e recifra com a chave ativa os
 * que estiverem com chave antiga — roda após a migração V42 e a cada rotação
 * de chave. Recalcula o índice cego do CNPJ e sela pagamentos sem selo.
 *
 * <p>Duas formas de rodar:</p>
 * <ul>
 *   <li>automática no boot ({@link #executar()}, chamada pelo
 *       {@code Util.Bootstrap}); desligável com
 *       {@code seguranca.cifrarDadosNoBoot=false} no agro.properties;</li>
 *   <li>manual:
 *   <pre>
 *   mvnw -q compile exec:java -Dexec.mainClass=Security.MigracaoCriptografia            (aplica)
 *   mvnw -q compile exec:java -Dexec.mainClass=Security.MigracaoCriptografia -Dexec.args=--dry-run
 *   </pre></li>
 * </ul>
 *
 * Idempotente. Cada tabela roda numa transação. Nenhum valor sensível é
 * impresso. Um valor que falha na autenticação (adulterado) é deixado como
 * está e registrado — a migração não "lava" adulterações.
 *
 * Observação: pagamentos legados recebem selo sobre o estado ATUAL — o selo
 * passa a proteger contra adulterações futuras, não certifica o passado.
 */
public final class MigracaoCriptografia {

    private static final Pattern NOME = Pattern.compile("[a-z_][a-z0-9_]*");

    private final FieldCrypto crypto;
    private final BlindIndex bidx;
    private final boolean dryRun;
    private final KeyRing ring;

    MigracaoCriptografia(KeyRing ring, boolean dryRun) {
        this.crypto = new FieldCrypto(ring);
        this.bidx = new BlindIndex(ring);
        this.dryRun = dryRun;
        this.ring = ring;
    }

    /* ------------------------------------------------------------------ */

    public static void main(String[] args) throws Exception {
        boolean dry = args.length > 0 && "--dry-run".equals(args[0]);
        KeyRing ring = KeyRing.fromEnvironment();
        if (!ring.isEncryptionConfigured() || !ring.isBlindIndexConfigured()) {
            System.err.println("AGRO_ENC_KEYS e AGRO_BLIND_INDEX_KEY precisam estar configuradas. Abortado.");
            System.exit(2);
        }
        KeyRing.setGlobal(ring);
        try (Connection c = new PostgresConnection().getConnection()) {
            System.out.println((dry ? "[DRY-RUN] " : "") + "Chave ativa: " + ring.activeKeyId());
            new MigracaoCriptografia(ring, dry).migrarTudo(c)
                    .forEach((k, v) -> System.out.println(k + ": " + v + " linha(s)"));
        }
    }

    /**
     * Execução no boot: só roda com as chaves configuradas e a V42 aplicada.
     * Devolve o total de linhas alteradas (0 quando não há nada a fazer).
     */
    public static int executar() {
        KeyRing ring = KeyRing.global();
        if (!ring.isEncryptionConfigured() || !ring.isBlindIndexConfigured()) {
            Util.LogUtil.aviso(MigracaoCriptografia.class,
                    "LGPD: chaves de criptografia não configuradas (agro.enc.keys / agro.blind.index.key) — "
                  + "dados sensíveis continuam em texto puro.", null);
            return 0;
        }
        try (Connection c = new PostgresConnection().getConnection()) {
            if (!colunaExiste(c, "pagamento", "selo_integridade") || !colunaExiste(c, "pessoacnpj", "cnpj_bidx")) {
                Util.LogUtil.aviso(MigracaoCriptografia.class,
                        "LGPD: migração V42 ainda não aplicada — cifragem dos dados legados adiada.", null);
                return 0;
            }
            Map<String, Integer> r = new MigracaoCriptografia(ring, false).migrarTudo(c);
            int total = r.values().stream().mapToInt(Integer::intValue).sum();
            Util.LogUtil.info(MigracaoCriptografia.class,
                    "LGPD: cifragem/rotação com a chave " + ring.activeKeyId() + " — " + total + " linha(s) " + r);
            return total;
        } catch (SQLException e) {
            throw new IllegalStateException("Falha ao cifrar dados sensíveis legados.", e);
        }
    }

    Map<String, Integer> migrarTudo(Connection c) throws SQLException {
        Map<String, Integer> r = new LinkedHashMap<>();
        r.put("pessoa", migrarColunas(c, "pessoa", "idpessoa", true, Map.of(
                "cep", SensitiveData.CTX_PESSOA_CEP,
                "complemento", SensitiveData.CTX_PESSOA_COMPLEMENTO)));
        r.put("pessoacnpj", migrarCnpj(c));
        r.put("parceiro", migrarColunas(c, "parceiro", "idpessoa", false, Map.of(
                "logradouro", SensitiveData.CTX_PARC_LOGRADOURO,
                "bairro", SensitiveData.CTX_PARC_BAIRRO)));
        r.put("areaproducao", migrarColunas(c, "areaproducao", "idareaproducao", false, Map.of(
                "cep", SensitiveData.CTX_AREA_CEP,
                "complemento", SensitiveData.CTX_AREA_COMPLEMENTO,
                "logradouro", SensitiveData.CTX_AREA_LOGRADOURO,
                "bairro", SensitiveData.CTX_AREA_BAIRRO,
                "cpf_cnpj_produtor", SensitiveData.CTX_AREA_DOC_PRODUTOR,
                "inscricao_estadual", SensitiveData.CTX_AREA_IE)));
        r.put("romaneio", migrarColunas(c, "romaneio", "idromaneio", false, Map.of(
                "transportadora_doc", SensitiveData.CTX_ROM_TRANSP_DOC,
                "motorista_cpf", SensitiveData.CTX_ROM_MOTORISTA_CPF,
                "motorista_cnh", SensitiveData.CTX_ROM_MOTORISTA_CNH)));
        r.put("romaneio_pagamento", migrarColunas(c, "romaneio_pagamento", "idpagamento", false, Map.of(
                "banco", SensitiveData.CTX_ROMPAG_BANCO,
                "numero_cheque", SensitiveData.CTX_ROMPAG_CHEQUE)));
        r.put("pagamento", migrarPagamentos(c));
        return r;
    }

    /* Recifra se necessário: legado → cifrado; chave antiga → chave ativa. */
    private String recifrar(String atual, String ctx) {
        if (!crypto.needsReencryption(atual)) return atual;
        return crypto.encrypt(crypto.decrypt(atual, ctx), ctx);
    }

    private static String nome(String n) throws SQLException {
        if (n == null || !NOME.matcher(n).matches())
            throw new SQLException("Nome de tabela/coluna inesperado");
        return n;
    }

    private static boolean colunaExiste(Connection c, String tabela, String coluna) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?")) {
            ps.setString(1, tabela); ps.setString(2, coluna);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    /**
     * Migração genérica de colunas texto de uma tabela. {@code heranca=true}
     * percorre as filhas (tableoid) e atualiza com {@code UPDATE ONLY}.
     */
    int migrarColunas(Connection c, String tabela, String id, boolean heranca,
                      Map<String, String> colunas) throws SQLException {
        nome(tabela); nome(id);
        for (String col : colunas.keySet()) nome(col);
        String[] cols = colunas.keySet().toArray(new String[0]);

        String sql = "SELECT " + (heranca ? "tableoid::regclass::text AS tabela, " : "") + id + ", "
                + String.join(", ", cols) + " FROM " + tabela;
        int n = 0;
        c.setAutoCommit(false);
        try (PreparedStatement sel = c.prepareStatement(sql); ResultSet rs = sel.executeQuery()) {
            while (rs.next()) {
                String[] novos = new String[cols.length];
                boolean mudou = false;
                for (int i = 0; i < cols.length; i++) {
                    String atual = rs.getString(cols[i]);
                    try {
                        novos[i] = recifrar(atual, colunas.get(cols[i]));
                    } catch (DataIntegrityException e) {
                        Util.LogUtil.aviso(MigracaoCriptografia.class, "LGPD: " + tabela + "." + cols[i]
                                + " id=" + rs.getInt(id) + " falhou na autenticação — mantido como está.", null);
                        novos[i] = atual;
                    }
                    if (!eq(atual, novos[i])) mudou = true;
                }
                if (!mudou) continue;
                n++;
                if (dryRun) continue;
                StringBuilder up = new StringBuilder("UPDATE ")
                        .append(heranca ? "ONLY " + nome(rs.getString("tabela")) : tabela).append(" SET ");
                for (int i = 0; i < cols.length; i++) up.append(i == 0 ? "" : ", ").append(cols[i]).append("=?");
                up.append(" WHERE ").append(id).append("=?");
                try (PreparedStatement ps = c.prepareStatement(up.toString())) {
                    for (int i = 0; i < cols.length; i++) ps.setString(i + 1, novos[i]);
                    ps.setInt(cols.length + 1, rs.getInt(id));
                    ps.executeUpdate();
                }
            }
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback(); throw e;
        } finally {
            c.setAutoCommit(true);
        }
        return n;
    }

    int migrarCnpj(Connection c) throws SQLException {
        int n = 0;
        c.setAutoCommit(false);
        try (PreparedStatement sel = c.prepareStatement(
                "SELECT tableoid::regclass::text AS tabela, idpessoa, cnpjpessoacnpj, "
                + "inscricaoestadualpessoacnpj, cnpj_bidx FROM pessoacnpj");
             ResultSet rs = sel.executeQuery()) {
            while (rs.next()) {
                String cnpj = rs.getString("cnpjpessoacnpj"), ie = rs.getString("inscricaoestadualpessoacnpj");
                String nCnpj, nIe, nBidx;
                try {
                    String plainCnpj = crypto.decrypt(cnpj, SensitiveData.CTX_CNPJ);
                    nCnpj = recifrar(cnpj, SensitiveData.CTX_CNPJ);
                    nIe = recifrar(ie, SensitiveData.CTX_INSCRICAO_ESTADUAL);
                    nBidx = bidx.compute(SensitiveData.CTX_BIDX_CNPJ, BlindIndex.normalizeCnpj(plainCnpj));
                } catch (DataIntegrityException e) {
                    Util.LogUtil.aviso(MigracaoCriptografia.class, "LGPD: CNPJ/IE id=" + rs.getInt("idpessoa")
                            + " falhou na autenticação — mantido como está.", null);
                    continue;
                }
                if (eq(cnpj, nCnpj) && eq(ie, nIe) && eq(rs.getString("cnpj_bidx"), nBidx)) continue;
                n++;
                if (dryRun) continue;
                try (PreparedStatement up = c.prepareStatement("UPDATE ONLY " + nome(rs.getString("tabela"))
                        + " SET cnpjpessoacnpj=?, inscricaoestadualpessoacnpj=?, cnpj_bidx=? WHERE idpessoa=?")) {
                    up.setString(1, nCnpj); up.setString(2, nIe); up.setString(3, nBidx);
                    up.setInt(4, rs.getInt("idpessoa"));
                    up.executeUpdate();
                }
            }
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback(); throw e;
        } finally {
            c.setAutoCommit(true);
        }
        return n;
    }

    int migrarPagamentos(Connection c) throws SQLException {
        int n = 0;
        c.setAutoCommit(false);
        try (PreparedStatement sel = c.prepareStatement("SELECT * FROM pagamento");
             ResultSet rs = sel.executeQuery()) {
            while (rs.next()) {
                int idPag = rs.getInt("idpagamento");
                String b = rs.getString("banco"), a = rs.getString("agencia"),
                       ct = rs.getString("conta"), px = rs.getString("chave_pix"),
                       selo = rs.getString("selo_integridade");
                String pb, pa, pc, pp;
                try {
                    pb = crypto.decrypt(b, SensitiveData.CTX_PAG_BANCO);
                    pa = crypto.decrypt(a, SensitiveData.CTX_PAG_AGENCIA);
                    pc = crypto.decrypt(ct, SensitiveData.CTX_PAG_CONTA);
                    pp = crypto.decrypt(px, SensitiveData.CTX_PAG_CHAVE_PIX);
                } catch (DataIntegrityException e) {
                    Util.LogUtil.aviso(MigracaoCriptografia.class, "LGPD: pagamento id=" + idPag
                            + " com dado bancário adulterado — não migrado nem selado. Investigue.", null);
                    continue;
                }
                BigDecimal valor = rs.getBigDecimal("valor");
                String canon = SensitiveData.canonicoPagamento(rs.getInt("idpessoa"), rs.getString("periodo"),
                        rs.getString("tipo_funcionario"), valor, rs.getString("forma_pagamento"),
                        pb, pa, pc, pp, rs.getDate("data_pagamento").toLocalDate(), rs.getString("observacao"));

                FieldCrypto.SealStatus st = crypto.verifySeal(SensitiveData.CTX_PAG_SELO, canon, selo);
                if (st == FieldCrypto.SealStatus.ADULTERADO) {
                    // Não "lava" adulteração: mantém o selo inválido para auditoria.
                    Util.LogUtil.aviso(MigracaoCriptografia.class, "LGPD: pagamento id=" + idPag
                            + " com selo inválido — não foi re-selado. Investigue.", null);
                }
                boolean seloAntigo = selo != null && st == FieldCrypto.SealStatus.OK
                        && !selo.startsWith(FieldCrypto.SEAL_PREFIX + ring.activeKeyId() + ":");
                String nSelo = (st == FieldCrypto.SealStatus.AUSENTE || seloAntigo)
                        ? crypto.seal(SensitiveData.CTX_PAG_SELO, canon) : selo;
                String nb = recifrar(b, SensitiveData.CTX_PAG_BANCO), na = recifrar(a, SensitiveData.CTX_PAG_AGENCIA),
                       nc = recifrar(ct, SensitiveData.CTX_PAG_CONTA), np = recifrar(px, SensitiveData.CTX_PAG_CHAVE_PIX);
                if (eq(b, nb) && eq(a, na) && eq(ct, nc) && eq(px, np) && eq(selo, nSelo)) continue;
                n++;
                if (dryRun) continue;
                try (PreparedStatement up = c.prepareStatement("UPDATE pagamento SET banco=?, agencia=?, conta=?, "
                        + "chave_pix=?, selo_integridade=? WHERE idpagamento=?")) {
                    up.setString(1, nb); up.setString(2, na); up.setString(3, nc); up.setString(4, np);
                    up.setString(5, nSelo); up.setInt(6, idPag);
                    up.executeUpdate();
                }
            }
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback(); throw e;
        } finally {
            c.setAutoCommit(true);
        }
        return n;
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }
}
