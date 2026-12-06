package Security;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class KeyRingAndBlindIndexTest {

    @Test
    void chaveAtivaPadraoEAUltimaDaLista() {
        KeyRing r = TestKeys.ring("v1:" + TestKeys.b64(32) + ", v2:" + TestKeys.b64(32), null, null, false);
        assertEquals("v2", r.activeKeyId());
        assertEquals(2, r.keyIds().size());
    }

    @Test
    void rejeitaConfiguracoesInvalidas() {
        assertThrows(IllegalArgumentException.class,
                () -> TestKeys.ring("v1:" + TestKeys.b64(16), null, null, false), "AES-128 não é aceito");
        assertThrows(IllegalArgumentException.class,
                () -> TestKeys.ring("v1:%%%", null, null, false), "base64 inválido");
        assertThrows(IllegalArgumentException.class,
                () -> TestKeys.ring(TestKeys.b64(32), null, null, false), "sem id");
        assertThrows(IllegalArgumentException.class,
                () -> TestKeys.ring("v1:" + TestKeys.b64(32), "v2", null, false), "ativa inexistente");
        String k = TestKeys.b64(32);
        assertThrows(IllegalArgumentException.class,
                () -> TestKeys.ring("v1:" + k + ",v1:" + k, null, null, false), "id duplicado");
        assertThrows(IllegalArgumentException.class,
                () -> TestKeys.ring("v1:" + k, null, TestKeys.b64(16), false), "chave HMAC curta");
        assertThrows(IllegalArgumentException.class,
                () -> TestKeys.ring("v:1:" + k, null, null, false), "id com caractere inválido");
    }

    @Test
    void semNadaConfigurado() {
        KeyRing r = TestKeys.ring(null, null, null, false);
        assertFalse(r.isEncryptionConfigured());
        assertFalse(r.isBlindIndexConfigured());
        assertFalse(r.isRequired());
    }

    @Test
    void indiceCegoEDeterministicoEIndependeDaFormatacao() {
        BlindIndex bi = new BlindIndex(TestKeys.ringV1());
        String a = bi.compute("cnpj", BlindIndex.normalizeCnpj("12.345.678/0001-90"));
        String b = bi.compute("cnpj", BlindIndex.normalizeCnpj("12345678000190"));
        assertEquals(a, b);
        assertEquals(64, a.length());
        assertFalse(a.contains("12345678"));
        assertNotEquals(a, bi.compute("cnpj", BlindIndex.normalizeCnpj("12.345.678/0001-91")));
    }

    @Test
    void indiceCegoDependeDaChaveEDoContexto() {
        String v = "12345678000190";
        String a = new BlindIndex(TestKeys.ringV1()).compute("cnpj", v);
        String b = new BlindIndex(TestKeys.ringV1()).compute("cnpj", v);
        assertNotEquals(a, b, "sem a chave não é possível recalcular (sem dicionário offline)");
        BlindIndex bi = new BlindIndex(TestKeys.ringV1());
        assertNotEquals(bi.compute("cnpj", v), bi.compute("cpf", v));
    }

    @Test
    void indiceCegoNuloSemChaveOuSemValor() {
        assertNull(new BlindIndex(TestKeys.ring(null, null, null, false)).compute("cnpj", "123"));
        assertNull(new BlindIndex(TestKeys.ringV1()).compute("cnpj", null));
        assertNull(new BlindIndex(TestKeys.ringV1()).compute("cnpj", ""));
    }

    @Test
    void normalizaCnpjAlfanumerico() {
        assertEquals("12ABC34501DE35", BlindIndex.normalizeCnpj("12.abc.345/01de-35"));
        assertNull(BlindIndex.normalizeCnpj(" ./- "));
        assertNull(BlindIndex.normalizeCnpj(null));
    }
}
