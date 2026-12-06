package Security;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class FieldCryptoTest {

    private static final String CTX = SensitiveData.CTX_CNPJ;

    @Test
    void cifraEDecifraComAesGcm() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        String cnpj = "12.345.678/0001-90";
        String enc = fc.encrypt(cnpj, CTX);

        assertTrue(enc.startsWith("enc:v1:"), "formato versionado com id da chave");
        assertFalse(enc.contains("12.345") || enc.contains("12345678"), "texto puro não pode aparecer");
        assertEquals(cnpj, fc.decrypt(enc, CTX));
    }

    @Test
    void ivAleatorioGeraCifradosDiferentesParaOMesmoValor() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        String a = fc.encrypt("01310-100", SensitiveData.CTX_PESSOA_CEP);
        String b = fc.encrypt("01310-100", SensitiveData.CTX_PESSOA_CEP);
        assertNotEquals(a, b);
        assertEquals(fc.decrypt(a, SensitiveData.CTX_PESSOA_CEP), fc.decrypt(b, SensitiveData.CTX_PESSOA_CEP));
    }

    @Test
    void preservaUnicode() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        String compl = "Sítio São João, Galpão 2 — açaí 🍏";
        assertEquals(compl, fc.decrypt(fc.encrypt(compl, "x"), "x"));
    }

    @Test
    void falhaQuandoUmByteDoCifradoEAdulterado() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        String enc = fc.encrypt("12.345.678/0001-90", CTX);
        String b64 = enc.substring("enc:v1:".length());
        byte[] raw = Base64.getUrlDecoder().decode(b64);
        raw[raw.length / 2] ^= 0x01; // inverte um bit
        String adulterado = "enc:v1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);

        assertThrows(DataIntegrityException.class, () -> fc.decrypt(adulterado, CTX));
    }

    @Test
    void falhaQuandoATagEAdulterada() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        String enc = fc.encrypt("conta 12345-6", SensitiveData.CTX_PAG_CONTA);
        byte[] raw = Base64.getUrlDecoder().decode(enc.substring("enc:v1:".length()));
        raw[raw.length - 1] ^= (byte) 0x80;
        String adulterado = "enc:v1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        assertThrows(DataIntegrityException.class, () -> fc.decrypt(adulterado, SensitiveData.CTX_PAG_CONTA));
    }

    @Test
    void falhaQuandoOValorEMovidoParaOutraColuna() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        String encCep = fc.encrypt("01310-100", SensitiveData.CTX_PESSOA_CEP);
        // AAD diferente: copiar o cifrado do CEP para a coluna de CNPJ não é aceito
        assertThrows(DataIntegrityException.class, () -> fc.decrypt(encCep, CTX));
    }

    @Test
    void falhaComValorTruncadoOuMalformado() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        assertThrows(DataIntegrityException.class, () -> fc.decrypt("enc:v1:AAAA", CTX));
        assertThrows(DataIntegrityException.class, () -> fc.decrypt("enc:v1:@@@not-base64@@@", CTX));
        assertThrows(DataIntegrityException.class, () -> fc.decrypt("enc:semseparador", CTX));
    }

    @Test
    void nuloEVazioSaoPreservados() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        assertNull(fc.encrypt(null, CTX));
        assertEquals("", fc.encrypt("", CTX));
        assertNull(fc.decrypt(null, CTX));
        assertEquals("", fc.decrypt("", CTX));
    }

    @Test
    void textoPuroLegadoELidoComoEsta() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        assertEquals("12.345.678/0001-90", fc.decrypt("12.345.678/0001-90", CTX));
        assertTrue(fc.needsReencryption("12.345.678/0001-90"));
    }

    @Test
    void encryptEIdempotente() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        String enc = fc.encrypt("abc", CTX);
        assertEquals(enc, fc.encrypt(enc, CTX));
    }

    @Test
    void rotacaoDeChave_dadosAntigosContinuamLegiveis() {
        String k1 = TestKeys.b64(32), k2 = TestKeys.b64(32);
        FieldCrypto antigo = new FieldCrypto(TestKeys.ring("v1:" + k1, null, null, false));
        String encV1 = antigo.encrypt("12.345.678/0001-90", CTX);

        FieldCrypto novo = new FieldCrypto(TestKeys.ring("v1:" + k1 + ",v2:" + k2, "v2", null, false));
        assertEquals("12.345.678/0001-90", novo.decrypt(encV1, CTX));
        assertTrue(novo.needsReencryption(encV1));

        String encV2 = novo.encrypt("12.345.678/0001-90", CTX);
        assertTrue(encV2.startsWith("enc:v2:"));
        assertFalse(novo.needsReencryption(encV2));
    }

    @Test
    void chaveAusenteDoAnelEErroDeConfiguracao() {
        FieldCrypto a = new FieldCrypto(TestKeys.ringV1());
        String enc = a.encrypt("x", CTX);
        FieldCrypto outroAnel = new FieldCrypto(TestKeys.ring("v9:" + TestKeys.b64(32), null, null, false));
        assertThrows(CryptoUnavailableException.class, () -> outroAnel.decrypt(enc, CTX));
    }

    @Test
    void chaveErradaComMesmoIdFalhaNaAutenticacao() {
        String enc = new FieldCrypto(TestKeys.ringV1()).encrypt("x", CTX);
        FieldCrypto outra = new FieldCrypto(TestKeys.ringV1()); // outra chave aleatória, mesmo id v1
        assertThrows(DataIntegrityException.class, () -> outra.decrypt(enc, CTX));
    }

    @Test
    void semChaveConfigurada_modoCompatibilidadeGravaTextoPuro() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ring(null, null, null, false));
        assertEquals("12.345.678/0001-90", fc.encrypt("12.345.678/0001-90", CTX));
        assertNull(fc.seal("ctx", "c"));
    }

    @Test
    void semChaveEComObrigatoriedade_recusaGravar() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ring(null, null, null, true));
        assertThrows(CryptoUnavailableException.class, () -> fc.encrypt("12.345.678/0001-90", CTX));
        assertThrows(CryptoUnavailableException.class, () -> fc.seal("ctx", "c"));
    }

    /* ---------------------------- selo (GMAC) ---------------------------- */

    @Test
    void seloConfereParaRegistroIntacto() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        String canon = SensitiveData.canonicoPagamento(7, "2026-11", "CLT", new BigDecimal("3500.00"),
                "PIX", null, null, null, "fulano@exemplo.com", java.time.LocalDate.of(2026, 12, 5), null);
        String selo = fc.seal(SensitiveData.CTX_PAG_SELO, canon);
        assertTrue(selo.startsWith("mac:v1:"));
        assertEquals(FieldCrypto.SealStatus.OK, fc.verifySeal(SensitiveData.CTX_PAG_SELO, canon, selo));
    }

    @Test
    void seloDetectaValorFinanceiroAlterado() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        java.time.LocalDate d = java.time.LocalDate.of(2026, 12, 5);
        String original = SensitiveData.canonicoPagamento(7, "2026-11", "CLT", new BigDecimal("3500.00"),
                "TRANSFERENCIA", "001", "1234", "56789-0", null, d, null);
        String selo = fc.seal(SensitiveData.CTX_PAG_SELO, original);

        String valorAlterado = SensitiveData.canonicoPagamento(7, "2026-11", "CLT", new BigDecimal("35000.00"),
                "TRANSFERENCIA", "001", "1234", "56789-0", null, d, null);
        String contaAlterada = SensitiveData.canonicoPagamento(7, "2026-11", "CLT", new BigDecimal("3500.00"),
                "TRANSFERENCIA", "001", "1234", "99999-9", null, d, null);
        assertEquals(FieldCrypto.SealStatus.ADULTERADO, fc.verifySeal(SensitiveData.CTX_PAG_SELO, valorAlterado, selo));
        assertEquals(FieldCrypto.SealStatus.ADULTERADO, fc.verifySeal(SensitiveData.CTX_PAG_SELO, contaAlterada, selo));
    }

    @Test
    void seloAusenteOuLixo() {
        FieldCrypto fc = new FieldCrypto(TestKeys.ringV1());
        assertEquals(FieldCrypto.SealStatus.AUSENTE, fc.verifySeal("c", "x", null));
        assertEquals(FieldCrypto.SealStatus.AUSENTE, fc.verifySeal("c", "x", ""));
        assertEquals(FieldCrypto.SealStatus.ADULTERADO, fc.verifySeal("c", "x", "qualquer-coisa"));
        assertEquals(FieldCrypto.SealStatus.ADULTERADO, fc.verifySeal("c", "x", "mac:v1:AAAA"));
        assertEquals(FieldCrypto.SealStatus.CHAVE_INDISPONIVEL, fc.verifySeal("c", "x", "mac:v7:AAAA"));
    }

    @Test
    void canonicoNormalizaEscalaDoBigDecimalEEvitaAmbiguidade() {
        assertEquals(FieldCrypto.canonical(new BigDecimal("100")), FieldCrypto.canonical(new BigDecimal("100.00")));
        assertEquals(FieldCrypto.canonical(BigDecimal.ZERO), FieldCrypto.canonical(new BigDecimal("0.00")));
        assertNotEquals(FieldCrypto.canonical("a;b", "c"), FieldCrypto.canonical("a", "b;c"));
        assertNotEquals(FieldCrypto.canonical((Object) null), FieldCrypto.canonical(""));
    }
}
