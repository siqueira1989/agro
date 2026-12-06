package Security;

import java.util.logging.Logger;

/**
 * Fachada usada pelos DAOs/Controllers para proteger dados sensíveis (LGPD):
 * CNPJ/IE, endereços (CEP/complemento) e dados bancários de pagamentos.
 *
 * <p>Cada coluna tem um "contexto" fixo que entra como AAD do AES-GCM.
 * NÃO altere estes nomes depois que houver dados cifrados: eles fazem parte da
 * autenticação.</p>
 */
public final class SensitiveData {

    private SensitiveData() { }

    private static final Logger LOG = Logger.getLogger(SensitiveData.class.getName());

    /* Contextos (AAD) — um por coluna protegida */
    public static final String CTX_PESSOA_CEP          = "pessoa.cep";
    public static final String CTX_PESSOA_COMPLEMENTO  = "pessoa.complemento";
    public static final String CTX_CNPJ                = "pessoacnpj.cnpj";
    public static final String CTX_INSCRICAO_ESTADUAL  = "pessoacnpj.inscricaoestadual";
    public static final String CTX_AREA_CEP            = "areaproducao.cep";
    public static final String CTX_AREA_COMPLEMENTO    = "areaproducao.complemento";
    public static final String CTX_PAG_BANCO           = "pagamento.banco";
    public static final String CTX_PAG_AGENCIA         = "pagamento.agencia";
    public static final String CTX_PAG_CONTA           = "pagamento.conta";
    public static final String CTX_PAG_CHAVE_PIX       = "pagamento.chave_pix";
    public static final String CTX_PAG_SELO            = "pagamento.registro";
    public static final String CTX_BIDX_CNPJ           = "cnpj";
    // Endereço completo (V35/V36)
    public static final String CTX_PARC_LOGRADOURO     = "parceiro.logradouro";
    public static final String CTX_PARC_BAIRRO         = "parceiro.bairro";
    public static final String CTX_AREA_LOGRADOURO     = "areaproducao.logradouro";
    public static final String CTX_AREA_BAIRRO         = "areaproducao.bairro";
    // Documentos do produtor (V35)
    public static final String CTX_AREA_DOC_PRODUTOR   = "areaproducao.cpf_cnpj_produtor";
    public static final String CTX_AREA_IE             = "areaproducao.inscricao_estadual";
    // Romaneio: transporte (V37) e pagamento em cheque (V33)
    public static final String CTX_ROM_TRANSP_DOC      = "romaneio.transportadora_doc";
    public static final String CTX_ROM_MOTORISTA_CPF   = "romaneio.motorista_cpf";
    public static final String CTX_ROM_MOTORISTA_CNH   = "romaneio.motorista_cnh";
    public static final String CTX_ROMPAG_BANCO        = "romaneio_pagamento.banco";
    public static final String CTX_ROMPAG_CHEQUE       = "romaneio_pagamento.numero_cheque";

    /** Exibido no lugar de um valor que falhou na autenticação. */
    public static final String VALOR_ADULTERADO = "[dado inválido]";

    /** Cifra para gravação no banco. */
    public static String proteger(String valor, String contexto) {
        return FieldCrypto.global().encrypt(valor, contexto);
    }

    /**
     * Decifra um valor lido do banco. Em caso de adulteração registra evento de
     * segurança (sem o valor) e devolve {@link #VALOR_ADULTERADO}. Chave
     * ausente é erro de configuração e propaga (fail-closed: evita que a tela
     * exiba/regrave lixo por cima do dado real).
     */
    public static String abrir(String armazenado, String contexto) {
        try {
            return FieldCrypto.global().decrypt(armazenado, contexto);
        } catch (DataIntegrityException e) {
            LOG.severe("[SEGURANCA] Falha de integridade ao ler " + contexto + ": " + e.getMessage());
            return VALOR_ADULTERADO;
        }
    }

    /** Índice cego do CNPJ (null se vazio ou chave não configurada). */
    public static String indiceCnpj(String cnpj) {
        return BlindIndex.global().compute(CTX_BIDX_CNPJ, BlindIndex.normalizeCnpj(cnpj));
    }

    /* ===================== SELO DO LIVRO DE PAGAMENTOS ===================== */

    /**
     * Conteúdo canônico de um pagamento (valores em claro). Qualquer alteração
     * direta no banco de valor, favorecido, período, forma, dados bancários ou
     * data invalida o selo.
     */
    public static String canonicoPagamento(int idpessoa, String periodo, String tipoFuncionario,
                                           java.math.BigDecimal valor, String forma, String banco,
                                           String agencia, String conta, String chavePix,
                                           java.time.LocalDate dataPagamento, String observacao) {
        return FieldCrypto.canonical(idpessoa, periodo, tipoFuncionario, valor, forma,
                banco, agencia, conta, chavePix,
                dataPagamento == null ? null : dataPagamento.toString(), observacao);
    }

    public static String selarPagamento(String canonico) {
        return FieldCrypto.global().seal(CTX_PAG_SELO, canonico);
    }

    public static FieldCrypto.SealStatus verificarPagamento(String canonico, String selo) {
        FieldCrypto.SealStatus st = FieldCrypto.global().verifySeal(CTX_PAG_SELO, canonico, selo);
        if (st == FieldCrypto.SealStatus.ADULTERADO)
            LOG.severe("[SEGURANCA] Selo de integridade inválido em registro de pagamento: possível adulteração direta no banco.");
        return st;
    }

    /* =========================== MASCARAMENTO =========================== */

    // Minimização em listagens: "12.345.678/0001-90" vira "12.***.***/****-90".
    public static String mascararCnpj(String cnpj) {
        String n = BlindIndex.normalizeCnpj(cnpj);
        if (n == null) return cnpj;
        if (n.length() != 14) return mascararFinal(n, 2);
        return n.substring(0, 2) + ".***.***/****-" + n.substring(12);
    }

    /** Mantém apenas os {@code visiveis} últimos caracteres: "123456-7" → "****56-7". */
    public static String mascararFinal(String valor, int visiveis) {
        if (valor == null || valor.isEmpty()) return valor;
        if (VALOR_ADULTERADO.equals(valor)) return valor;
        int n = valor.length();
        if (n <= visiveis) return "*".repeat(n);
        return "*".repeat(n - visiveis) + valor.substring(n - visiveis);
    }

    /** Chave PIX: e-mail vira "f***@dominio", demais tipos mostram só o final. */
    public static String mascararChavePix(String chave) {
        if (chave == null || chave.isEmpty() || VALOR_ADULTERADO.equals(chave)) return chave;
        int at = chave.indexOf('@');
        if (at > 0) return chave.charAt(0) + "***" + chave.substring(at);
        return mascararFinal(chave, 4);
    }
}
