package Security;

/** Chave ausente/configuração inválida impede a operação criptográfica. */
public class CryptoUnavailableException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public CryptoUnavailableException(String msg) { super(msg); }
    public CryptoUnavailableException(String msg, Throwable cause) { super(msg, cause); }
}
