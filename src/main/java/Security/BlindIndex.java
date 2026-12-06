package Security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Locale;
import javax.crypto.Mac;

/**
 * Índice cego (blind index) para busca por igualdade em campos cifrados.
 *
 * <p>Como o AES-GCM usa IV aleatório, o mesmo CNPJ gera textos cifrados
 * diferentes a cada gravação — não dá para fazer {@code WHERE cnpj = ?}. O índice
 * cego é um HMAC-SHA256 (chave separada, AGRO_BLIND_INDEX_KEY) do valor
 * normalizado: determinístico para busca/unicidade, mas inútil sem a chave
 * (não permite ataque de dicionário offline sobre os ~10^14 CNPJs possíveis).</p>
 */
public final class BlindIndex {

    private final KeyRing ring;

    public BlindIndex(KeyRing ring) { this.ring = ring; }

    public static BlindIndex global() { return new BlindIndex(KeyRing.global()); }

    public boolean isAvailable() { return ring.isBlindIndexConfigured(); }

    /**
     * @return hex do HMAC, ou null se o valor for vazio ou a chave não estiver
     *         configurada (o chamador então usa a comparação legada).
     */
    public String compute(String context, String normalizedValue) {
        if (normalizedValue == null || normalizedValue.isEmpty() || !isAvailable()) return null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(ring.blindIndexKey());
            mac.update(("agro|bidx|v1|" + context + "|").getBytes(StandardCharsets.UTF_8));
            byte[] h = mac.doFinal(normalizedValue.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(h.length * 2);
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new CryptoUnavailableException("Falha ao calcular índice cego", e);
        }
    }

    /**
     * Normaliza CNPJ: remove pontuação e coloca em maiúsculas. Suporta o CNPJ
     * alfanumérico (IN RFB 2.229/2024, a partir de 2026).
     */
    public static String normalizeCnpj(String cnpj) {
        if (cnpj == null) return null;
        String n = cnpj.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        return n.isEmpty() ? null : n;
    }
}
