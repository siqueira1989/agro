package Security;

/** Dado cifrado/selado falhou na autenticação: possível adulteração. */
public class DataIntegrityException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public DataIntegrityException(String msg) { super(msg); }
}
