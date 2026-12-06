package Security;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** Gera chaves aleatórias para os testes (nenhuma chave fixa no repositório). */
final class TestKeys {

    private static final SecureRandom RNG = new SecureRandom();

    static String b64(int bytes) {
        byte[] b = new byte[bytes];
        RNG.nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    static KeyRing ring(String keysSpec, String active, String bidx, boolean required) {
        Map<String, String> env = new HashMap<>();
        if (keysSpec != null) env.put("AGRO_ENC_KEYS", keysSpec);
        if (active != null) env.put("AGRO_ENC_ACTIVE_KEY", active);
        if (bidx != null) env.put("AGRO_BLIND_INDEX_KEY", bidx);
        if (required) env.put("AGRO_ENC_REQUIRED", "true");
        return KeyRing.fromLookup(env::get);
    }

    static KeyRing ringV1() {
        return ring("v1:" + b64(32), null, b64(32), false);
    }

    private TestKeys() { }
}
