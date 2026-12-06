package Security;

import java.sql.SQLException;

/**
 * Mensagem de erro segura para devolver ao cliente quando o controller repassa
 * {@code e.getMessage()} (tipicamente validações de negócio em
 * IllegalArgumentException).
 *
 * Erros de banco/criptografia não vão para o navegador: o cliente recebe a
 * mensagem padrão do {@link Util.LogUtil} com o código AGRO-XXXXXX, e o
 * detalhe (já redigido) fica no log com o mesmo código. Mensagens de negócio
 * passam, mas com CNPJ/CPF/CEP/valores mascarados.
 */
public final class SafeLog {

    private SafeLog() { }

    public static String mensagemCliente(Throwable e) {
        if (e == null) return "Erro inesperado.";
        if (isInterno(e)) {
            String codigo = Util.LogUtil.erro(SafeLog.class, "Erro interno devolvido ao cliente como mensagem genérica.", e);
            return Util.LogUtil.mensagemUsuario("concluir a operação", codigo);
        }
        String msg = e.getMessage();
        if (msg == null || msg.isBlank()) return "Erro inesperado (" + e.getClass().getSimpleName() + ").";
        return Redactor.redact(msg);
    }

    /** SQL / criptografia / integridade: detalhes internos que não devem chegar ao cliente. */
    static boolean isInterno(Throwable e) {
        int guarda = 0;
        for (Throwable t = e; t != null && guarda++ < 20; t = t.getCause()) {
            if (t instanceof SQLException || t instanceof CryptoUnavailableException
                    || t instanceof DataIntegrityException) return true;
            if (t.getCause() == t) break;
        }
        return false;
    }
}
