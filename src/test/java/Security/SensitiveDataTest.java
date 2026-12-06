package Security;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Fachada usada pelos DAOs, com anel global de teste. */
class SensitiveDataTest {

    @BeforeEach
    void anelDeTeste() { KeyRing.setGlobal(TestKeys.ringV1()); }

    @AfterEach
    void limpa() { KeyRing.setGlobal(null); }

    @Test
    void protegerEAbrirIdaEVolta() {
        String enc = SensitiveData.proteger("Rua das Laranjeiras, km 4", SensitiveData.CTX_AREA_COMPLEMENTO);
        assertTrue(FieldCrypto.isEncrypted(enc));
        assertEquals("Rua das Laranjeiras, km 4", SensitiveData.abrir(enc, SensitiveData.CTX_AREA_COMPLEMENTO));
    }

    @Test
    void abrirValorAdulteradoDevolveMarcadorEmVezDoDado() {
        String enc = SensitiveData.proteger("12.345.678/0001-90", SensitiveData.CTX_CNPJ);
        String adulterado = enc.substring(0, enc.length() - 2) + (enc.endsWith("AA") ? "BB" : "AA");
        assertEquals(SensitiveData.VALOR_ADULTERADO, SensitiveData.abrir(adulterado, SensitiveData.CTX_CNPJ));
    }

    @Test
    void abrirComChaveAusenteFalhaFechado() {
        String enc = SensitiveData.proteger("x", SensitiveData.CTX_CNPJ);
        KeyRing.setGlobal(TestKeys.ring("v2:" + TestKeys.b64(32), null, null, false));
        assertThrows(CryptoUnavailableException.class, () -> SensitiveData.abrir(enc, SensitiveData.CTX_CNPJ));
    }

    @Test
    void abrirNuloEVazio() {
        assertNull(SensitiveData.abrir(null, SensitiveData.CTX_PESSOA_CEP));
        assertEquals("", SensitiveData.abrir("", SensitiveData.CTX_PESSOA_CEP));
    }

    @Test
    void seloDoPagamentoViaFachada() {
        LocalDate d = LocalDate.of(2026, 12, 1);
        String c = SensitiveData.canonicoPagamento(3, "2026-11", "DIARISTA", new BigDecimal("880.00"),
                "DINHEIRO", null, null, null, null, d, "obs");
        String selo = SensitiveData.selarPagamento(c);
        assertEquals(FieldCrypto.SealStatus.OK, SensitiveData.verificarPagamento(c, selo));
        // DB devolve 880.00 e a gravação usou 880 → mesmo canônico
        String doBanco = SensitiveData.canonicoPagamento(3, "2026-11", "DIARISTA", new BigDecimal("880"),
                "DINHEIRO", null, null, null, null, d, "obs");
        assertEquals(FieldCrypto.SealStatus.OK, SensitiveData.verificarPagamento(doBanco, selo));
    }

    @Test
    void indiceCnpjIgualParaFormatosDiferentes() {
        assertEquals(SensitiveData.indiceCnpj("12.345.678/0001-90"), SensitiveData.indiceCnpj("12345678000190"));
        assertNull(SensitiveData.indiceCnpj(null));
    }

    @Test
    void mascaras() {
        assertEquals("12.***.***/****-90", SensitiveData.mascararCnpj("12.345.678/0001-90"));
        assertEquals("12.***.***/****-35", SensitiveData.mascararCnpj("12.ABC.345/01DE-35"));
        assertNull(SensitiveData.mascararCnpj(null));
        assertEquals("****56-7", SensitiveData.mascararFinal("123456-7", 4));
        assertEquals("***", SensitiveData.mascararFinal("123", 4));
        assertEquals("f***@exemplo.com", SensitiveData.mascararChavePix("fulano@exemplo.com"));
        assertEquals("*******1234", SensitiveData.mascararChavePix("11999991234"));
        assertNull(SensitiveData.mascararChavePix(null));
        assertEquals(SensitiveData.VALOR_ADULTERADO, SensitiveData.mascararFinal(SensitiveData.VALOR_ADULTERADO, 4));
    }
}
