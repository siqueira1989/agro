package Security;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * Anel de chaves para criptografia de campos (LGPD).
 *
 * <p>As chaves NUNCA ficam no código. Ordem de leitura de cada parâmetro:
 * propriedade de sistema JVM (-Dagro.enc.keys=...) → variável de ambiente
 * (AGRO_ENC_KEYS) → agro.properties (ConfigUtil: chave agro.enc.keys) → arquivo de segredos externo indicado por
 * AGRO_SECRETS_FILE / -Dagro.secrets.file (fora do WAR, permissões restritas,
 * ou montado por um cofre como Vault/Secrets Manager/Key Vault).</p>
 *
 * <ul>
 *   <li><b>AGRO_ENC_KEYS</b>: lista "id:base64" separada por vírgula, cada chave
 *       com exatamente 32 bytes (AES-256). Ex.: {@code v1:AAAA...,v2:BBBB...}.
 *       Manter as chaves antigas na lista permite ler dados gravados com elas
 *       (rotação sem downtime).</li>
 *   <li><b>AGRO_ENC_ACTIVE_KEY</b>: id da chave usada para NOVAS gravações
 *       (padrão: a última da lista).</li>
 *   <li><b>AGRO_BLIND_INDEX_KEY</b>: base64 de ≥ 32 bytes, chave HMAC distinta
 *       usada no índice cego (busca por igualdade de CNPJ).</li>
 *   <li><b>AGRO_ENC_REQUIRED</b>: "true" faz a aplicação recusar gravação de
 *       dados sensíveis quando as chaves não estiverem configuradas.</li>
 * </ul>
 *
 * Gerar uma chave: {@code openssl rand -base64 32}
 */
public final class KeyRing {

    public static final int AES_KEY_BYTES = 32;
    public static final int MIN_HMAC_KEY_BYTES = 32;
    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9_-]{1,16}");

    private final Map<String, SecretKey> keys;
    private final String activeKeyId;
    private final SecretKey blindIndexKey;
    private final boolean required;

    private static volatile KeyRing global;

    KeyRing(Map<String, SecretKey> keys, String activeKeyId, SecretKey blindIndexKey, boolean required) {
        this.keys = Collections.unmodifiableMap(new LinkedHashMap<>(keys));
        this.activeKeyId = activeKeyId;
        this.blindIndexKey = blindIndexKey;
        this.required = required;
    }

    /** Anel de chaves global, carregado do ambiente na primeira chamada. */
    public static KeyRing global() {
        KeyRing k = global;
        if (k == null) {
            synchronized (KeyRing.class) {
                if (global == null) global = fromEnvironment();
                k = global;
            }
        }
        return k;
    }

    /** Somente para testes / recarga controlada. */
    static synchronized void setGlobal(KeyRing ring) { global = ring; }

    public static KeyRing fromEnvironment() {
        Properties file = loadSecretsFile(lookupRaw("AGRO_SECRETS_FILE", "agro.secrets.file", null));
        return fromLookup(name -> lookupRaw(name, toPropName(name), file));
    }

    /**
     * Constrói o anel a partir de uma função de busca (nome da variável → valor).
     * Lança IllegalArgumentException em configuração malformada: falha rápida é
     * preferível a gravar dados com chave errada.
     */
    public static KeyRing fromLookup(Function<String, String> lookup) {
        Map<String, SecretKey> keys = new LinkedHashMap<>();
        String raw = trimToNull(lookup.apply("AGRO_ENC_KEYS"));
        String lastId = null;
        if (raw != null) {
            for (String part : raw.split(",")) {
                String p = part.trim();
                if (p.isEmpty()) continue;
                int idx = p.indexOf(':');
                if (idx <= 0) throw new IllegalArgumentException("AGRO_ENC_KEYS: entrada sem 'id:' encontrada");
                String id = p.substring(0, idx).trim();
                if (!KEY_ID.matcher(id).matches())
                    throw new IllegalArgumentException("AGRO_ENC_KEYS: id de chave inválido (use [A-Za-z0-9_-]{1,16})");
                byte[] bytes = decodeB64(p.substring(idx + 1).trim(), "AGRO_ENC_KEYS[" + id + "]");
                if (bytes.length != AES_KEY_BYTES)
                    throw new IllegalArgumentException("AGRO_ENC_KEYS[" + id + "]: a chave deve ter 32 bytes (AES-256), tem " + bytes.length);
                if (keys.containsKey(id))
                    throw new IllegalArgumentException("AGRO_ENC_KEYS: id duplicado " + id);
                keys.put(id, new SecretKeySpec(bytes, "AES"));
                lastId = id;
            }
        }
        String active = trimToNull(lookup.apply("AGRO_ENC_ACTIVE_KEY"));
        if (active == null) active = lastId;
        if (active != null && !keys.containsKey(active))
            throw new IllegalArgumentException("AGRO_ENC_ACTIVE_KEY aponta para chave inexistente: " + active);

        SecretKey bidx = null;
        String bidxRaw = trimToNull(lookup.apply("AGRO_BLIND_INDEX_KEY"));
        if (bidxRaw != null) {
            byte[] b = decodeB64(bidxRaw, "AGRO_BLIND_INDEX_KEY");
            if (b.length < MIN_HMAC_KEY_BYTES)
                throw new IllegalArgumentException("AGRO_BLIND_INDEX_KEY deve ter pelo menos 32 bytes");
            bidx = new SecretKeySpec(b, "HmacSHA256");
        }
        boolean required = "true".equalsIgnoreCase(trimToNull(lookup.apply("AGRO_ENC_REQUIRED")));
        return new KeyRing(keys, active, bidx, required);
    }

    public boolean isEncryptionConfigured() { return activeKeyId != null; }
    public boolean isBlindIndexConfigured() { return blindIndexKey != null; }
    public boolean isRequired() { return required; }
    public String activeKeyId() { return activeKeyId; }
    public SecretKey activeKey() { return activeKeyId == null ? null : keys.get(activeKeyId); }
    public SecretKey key(String id) { return keys.get(id); }
    public SecretKey blindIndexKey() { return blindIndexKey; }
    public java.util.Set<String> keyIds() { return keys.keySet(); }

    /* ------------------------------------------------------------------ */

    private static String toPropName(String envName) {
        return envName.toLowerCase().replace('_', '.');
    }

    private static String lookupRaw(String env, String prop, Properties file) {
        String v = trimToNull(System.getProperty(prop));
        if (v == null) v = trimToNull(System.getenv(env));
        if (v == null) v = trimToNull(Util.ConfigUtil.get(prop, null));   // agro.properties (conf do Tomcat)
        if (v == null && file != null) v = trimToNull(file.getProperty(env, file.getProperty(prop)));
        return v;
    }

    private static Properties loadSecretsFile(String path) {
        if (path == null) return null;
        Path p = Paths.get(path);
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(p)) {
            props.load(in);
            return props;
        } catch (Exception e) {
            // Não revela conteúdo; só o fato de não ter carregado.
            throw new IllegalStateException("Não foi possível ler o arquivo de segredos indicado em AGRO_SECRETS_FILE", e);
        }
    }

    private static byte[] decodeB64(String v, String what) {
        try {
            return Base64.getDecoder().decode(v);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(what + ": base64 inválido");
        }
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
