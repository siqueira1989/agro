package Security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.logging.Logger;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Criptografia simétrica autenticada de campos com AES-256-GCM (JCA padrão do JDK;
 * nenhum algoritmo próprio).
 *
 * <p>Formato do texto cifrado gravado no banco:
 * {@code enc:<idChave>:<base64url(IV[12] || cifrado || tag[16])>}.
 * O id da chave permite rotação: dados antigos continuam legíveis enquanto a
 * chave antiga estiver no anel; novos dados usam a chave ativa.</p>
 *
 * <p>O "contexto" (ex.: {@code "pessoacnpj.cnpj"}) entra como AAD: um valor
 * cifrado copiado de uma coluna para outra (ou adulterado) falha na
 * autenticação em vez de ser aceito silenciosamente.</p>
 *
 * <p>Compatibilidade: valores sem o prefixo {@code enc:} são tratados como
 * legados em texto puro e devolvidos como estão — o sistema continua lendo o
 * banco atual até a migração (MigracaoCriptografia) ser executada.</p>
 */
public final class FieldCrypto {

    public static final String PREFIX = "enc:";
    public static final String SEAL_PREFIX = "mac:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;     // recomendado pelo NIST SP 800-38D
    private static final int TAG_BITS = 128;
    private static final SecureRandom RNG = new SecureRandom();
    private static final Logger LOG = Logger.getLogger(FieldCrypto.class.getName());

    private static volatile boolean avisoSemChave = false;

    private final KeyRing ring;

    public FieldCrypto(KeyRing ring) { this.ring = ring; }

    /** Instância ligada ao anel de chaves global (ambiente/cofre). */
    public static FieldCrypto global() { return new FieldCrypto(KeyRing.global()); }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /* ============================ CIFRAR ============================ */

    /**
     * Cifra {@code plain}. null e "" são preservados (não há o que proteger e
     * isso mantém as restrições NOT NULL/'' existentes). Valor já cifrado é
     * devolvido sem recifrar (idempotente).
     */
    public String encrypt(String plain, String context) {
        if (plain == null || plain.isEmpty() || isEncrypted(plain)) return plain;
        if (!ring.isEncryptionConfigured()) {
            if (ring.isRequired())
                throw new CryptoUnavailableException("Criptografia obrigatória, mas AGRO_ENC_KEYS não está configurada.");
            avisarSemChave();
            return plain; // modo de compatibilidade: sem chave → texto puro
        }
        String keyId = ring.activeKeyId();
        try {
            byte[] iv = new byte[IV_BYTES];
            RNG.nextBytes(iv);
            Cipher c = Cipher.getInstance(TRANSFORMATION);
            c.init(Cipher.ENCRYPT_MODE, ring.activeKey(), new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(aad(context, keyId));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array();
            return PREFIX + keyId + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new CryptoUnavailableException("Falha ao cifrar campo (" + context + ")", e);
        }
    }

    /* =========================== DECIFRAR =========================== */

    /**
     * Decifra um valor produzido por {@link #encrypt}. Valores legados (sem
     * prefixo) voltam como estão.
     *
     * @throws DataIntegrityException se o valor foi adulterado, truncado,
     *         movido de coluna ou cifrado com outra chave
     * @throws CryptoUnavailableException se a chave indicada não estiver no anel
     */
    public String decrypt(String stored, String context) {
        if (stored == null || !isEncrypted(stored)) return stored;
        int sep = stored.indexOf(':', PREFIX.length());
        if (sep < 0) throw new DataIntegrityException("Valor cifrado malformado (" + context + ")");
        String keyId = stored.substring(PREFIX.length(), sep);
        SecretKey key = ring.key(keyId);
        if (key == null)
            throw new CryptoUnavailableException("Chave '" + keyId + "' ausente do anel; não é possível decifrar (" + context + ")");
        byte[] blob;
        try {
            blob = Base64.getUrlDecoder().decode(stored.substring(sep + 1));
        } catch (IllegalArgumentException e) {
            throw new DataIntegrityException("Valor cifrado malformado (" + context + ")");
        }
        if (blob.length < IV_BYTES + TAG_BITS / 8)
            throw new DataIntegrityException("Valor cifrado truncado (" + context + ")");
        try {
            Cipher c = Cipher.getInstance(TRANSFORMATION);
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES));
            c.updateAAD(aad(context, keyId));
            byte[] pt = c.doFinal(blob, IV_BYTES, blob.length - IV_BYTES);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (AEADBadTagException e) {
            throw new DataIntegrityException("Falha de autenticação AES-GCM: dado adulterado ou contexto incorreto (" + context + ")");
        } catch (GeneralSecurityException e) {
            throw new CryptoUnavailableException("Falha ao decifrar campo (" + context + ")", e);
        }
    }

    /** Indica se o valor deveria ser recifrado (legado em texto puro ou chave não ativa). */
    public boolean needsReencryption(String stored) {
        if (stored == null || stored.isEmpty()) return false;
        if (!ring.isEncryptionConfigured()) return false;
        if (!isEncrypted(stored)) return true;
        int sep = stored.indexOf(':', PREFIX.length());
        return sep < 0 || !stored.substring(PREFIX.length(), sep).equals(ring.activeKeyId());
    }

    /* ===================== SELO DE INTEGRIDADE (GMAC) ===================== */

    /**
     * Gera um selo de autenticidade (GMAC = AES-GCM com texto vazio e o
     * conteúdo canônico como AAD) para detectar adulteração de registros que
     * precisam permanecer em claro no banco (ex.: valores usados em SUM).
     * Retorna null quando não há chave configurada.
     */
    public String seal(String context, String canonical) {
        if (!ring.isEncryptionConfigured()) {
            if (ring.isRequired())
                throw new CryptoUnavailableException("Criptografia obrigatória, mas AGRO_ENC_KEYS não está configurada.");
            avisarSemChave();
            return null;
        }
        String keyId = ring.activeKeyId();
        try {
            byte[] iv = new byte[IV_BYTES];
            RNG.nextBytes(iv);
            Cipher c = Cipher.getInstance(TRANSFORMATION);
            c.init(Cipher.ENCRYPT_MODE, ring.activeKey(), new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(sealAad(context, keyId, canonical));
            byte[] tag = c.doFinal();
            byte[] out = ByteBuffer.allocate(iv.length + tag.length).put(iv).put(tag).array();
            return SEAL_PREFIX + keyId + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new CryptoUnavailableException("Falha ao gerar selo (" + context + ")", e);
        }
    }

    public enum SealStatus { OK, AUSENTE, ADULTERADO, CHAVE_INDISPONIVEL }

    public SealStatus verifySeal(String context, String canonical, String seal) {
        if (seal == null || seal.isEmpty()) return SealStatus.AUSENTE;
        if (!seal.startsWith(SEAL_PREFIX)) return SealStatus.ADULTERADO;
        int sep = seal.indexOf(':', SEAL_PREFIX.length());
        if (sep < 0) return SealStatus.ADULTERADO;
        String keyId = seal.substring(SEAL_PREFIX.length(), sep);
        SecretKey key = ring.key(keyId);
        if (key == null) return SealStatus.CHAVE_INDISPONIVEL;
        byte[] blob;
        try {
            blob = Base64.getUrlDecoder().decode(seal.substring(sep + 1));
        } catch (IllegalArgumentException e) {
            return SealStatus.ADULTERADO;
        }
        if (blob.length != IV_BYTES + TAG_BITS / 8) return SealStatus.ADULTERADO;
        try {
            Cipher c = Cipher.getInstance(TRANSFORMATION);
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES));
            c.updateAAD(sealAad(context, keyId, canonical));
            c.doFinal(blob, IV_BYTES, blob.length - IV_BYTES);
            return SealStatus.OK;
        } catch (AEADBadTagException e) {
            return SealStatus.ADULTERADO;
        } catch (GeneralSecurityException e) {
            return SealStatus.CHAVE_INDISPONIVEL;
        }
    }

    /**
     * Serializa campos de forma canônica e sem ambiguidade (prefixo de
     * comprimento), para uso como conteúdo do selo.
     */
    public static String canonical(Object... fields) {
        StringBuilder sb = new StringBuilder();
        for (Object f : fields) {
            if (f == null) { sb.append("-1:;"); continue; }
            String s;
            if (f instanceof java.math.BigDecimal) {
                java.math.BigDecimal bd = (java.math.BigDecimal) f;
                s = bd.signum() == 0 ? "0" : bd.stripTrailingZeros().toPlainString();
            } else {
                s = String.valueOf(f);
            }
            sb.append(s.length()).append(':').append(s).append(';');
        }
        return sb.toString();
    }

    /* ------------------------------------------------------------------ */

    private static byte[] aad(String context, String keyId) {
        return ("agro|enc|v1|" + keyId + "|" + (context == null ? "" : context)).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] sealAad(String context, String keyId, String canonical) {
        return ("agro|seal|v1|" + keyId + "|" + (context == null ? "" : context) + "|" + canonical)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static void avisarSemChave() {
        if (!avisoSemChave) {
            avisoSemChave = true;
            LOG.warning("[LGPD] AGRO_ENC_KEYS não configurada: dados sensíveis estão sendo gravados SEM criptografia. "
                    + "Configure as chaves (ver docs/seguranca/LGPD_PROTECAO_DADOS.md).");
        }
    }
}
