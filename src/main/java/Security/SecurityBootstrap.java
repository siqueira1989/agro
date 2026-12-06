package Security;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

import java.io.PrintStream;
import java.util.logging.Logger;

/**
 * Inicialização de segurança da aplicação:
 *  - valida a configuração de chaves (falha rápida se malformada ou se
 *    AGRO_ENC_REQUIRED=true sem chave);
 *  - instala a redação automática sobre System.out / System.err;
 *  - restaura os streams originais ao desimplantar (evita vazamento de classloader).
 */
@WebListener
public class SecurityBootstrap implements ServletContextListener {

    private static final Logger LOG = Logger.getLogger(SecurityBootstrap.class.getName());

    private PrintStream originalOut;
    private PrintStream originalErr;
    private PrintStream redactedOut;
    private PrintStream redactedErr;

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        KeyRing ring = KeyRing.global(); // lança se a configuração estiver malformada
        if (ring.isRequired() && (!ring.isEncryptionConfigured() || !ring.isBlindIndexConfigured())) {
            throw new IllegalStateException("AGRO_ENC_REQUIRED=true, mas AGRO_ENC_KEYS/AGRO_BLIND_INDEX_KEY não estão configuradas.");
        }
        if (ring.isEncryptionConfigured()) {
            LOG.info("[LGPD] Criptografia de campos ativa (AES-256-GCM). Chave ativa: " + ring.activeKeyId()
                    + "; chaves no anel: " + ring.keyIds().size()
                    + "; índice cego: " + (ring.isBlindIndexConfigured() ? "sim" : "NÃO"));
        } else {
            LOG.warning("[LGPD] AGRO_ENC_KEYS não configurada: CNPJ, endereços e dados bancários serão gravados "
                    + "em texto puro. Veja docs/seguranca/LGPD_PROTECAO_DADOS.md.");
        }

        originalOut = System.out;
        originalErr = System.err;
        java.nio.charset.Charset csOut = charsetDo("stdout.encoding");
        java.nio.charset.Charset csErr = charsetDo("stderr.encoding");
        redactedOut = new PrintStream(new RedactingOutputStream(originalOut, csOut), true, csOut);
        redactedErr = new PrintStream(new RedactingOutputStream(originalErr, csErr), true, csErr);
        System.setOut(redactedOut);
        System.setErr(redactedErr);
    }

    /** Codificação do console (Java 18+ expõe stdout.encoding; compila em --release 17). */
    private static java.nio.charset.Charset charsetDo(String prop) {
        try {
            String n = System.getProperty(prop);
            if (n == null) n = System.getProperty("native.encoding");
            if (n != null) return java.nio.charset.Charset.forName(n);
        } catch (Exception ignored) { }
        return java.nio.charset.Charset.defaultCharset();
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        if (System.out == redactedOut && originalOut != null) System.setOut(originalOut);
        if (System.err == redactedErr && originalErr != null) System.setErr(originalErr);
        if (redactedOut != null) redactedOut.close();
        if (redactedErr != null) redactedErr.close();
    }
}
