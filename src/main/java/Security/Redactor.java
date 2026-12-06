package Security;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redação (mascaramento) de dados sensíveis em textos de log e mensagens de
 * erro: CNPJ, CPF, CEP, valores monetários, dados bancários, senhas e os
 * valores que o PostgreSQL ecoa nas mensagens de violação de restrição
 * ("Key (cnpj)=(...) already exists", "Failing row contains (...)").
 *
 * Princípio: é preferível mascarar demais um log a vazar um dado pessoal.
 */
public final class Redactor {

    private Redactor() { }

    public static final String MASK = "***";

    /** PostgreSQL: Detail: Key (col)=(valor) / Detalhe: Chave (col)=(valor) */
    private static final Pattern PG_KEY = Pattern.compile(
            "((?:Key|Chave)\\s*\\([^)]*\\)\\s*=\\s*\\()(.*?)(\\)\\s*(?:already exists|j[áa] existe|is not present|n[ãa]o est[áa] presente|is still referenced|ainda [ée] referenciad[ao])?)",
            Pattern.CASE_INSENSITIVE);

    /** PostgreSQL: Failing row contains (...) / A linha que falhou contém (...) */
    private static final Pattern PG_ROW = Pattern.compile(
            "((?:Failing row contains|linha que falhou cont[ée]m)\\s*)\\(.*\\)",
            Pattern.CASE_INSENSITIVE);

    /** chave=valor, chave: valor, "chave":"valor" para nomes sensíveis. */
    private static final Pattern KV = Pattern.compile(
            "(?i)(\"?\\b(?:cnpj\\w*|cpf\\w*|cep|complemento|endere[cç]o\\w*|logradouro|bairro|"
            + "inscricao\\w*|inscri[cç][aã]o\\w*|senha\\w*|password|passwd|pwd|conta|agencia|ag[eê]ncia|"
            + "chave_?pix|chavepix|pix|banco|salario\\w*|sal[aá]rio\\w*|valor\\w*|pre[cç]o\\w*|custo\\w*|"
            + "saldo\\w*|or[cç]amento\\w*|receita\\w*|despesa\\w*|total\\w*)\"?\\s*[:=]\\s*)"
            + "(\"[^\"]*\"|'[^']*'|[^\\s,;&}\\]\\)]+)");

    /** CNPJ numérico (formatado ou não) e alfanumérico formatado (IN RFB 2.229/2024). */
    private static final Pattern CNPJ = Pattern.compile(
            "(?<![\\w.])(?:\\d{2}\\.?\\d{3}\\.?\\d{3}/?\\d{4}-?\\d{2}"
            + "|[A-Z0-9]{2}\\.[A-Z0-9]{3}\\.[A-Z0-9]{3}/[A-Z0-9]{4}-\\d{2})(?![\\w])");

    /** CPF formatado ou 11 dígitos isolados. */
    private static final Pattern CPF = Pattern.compile("(?<![\\w.])\\d{3}\\.?\\d{3}\\.?\\d{3}-?\\d{2}(?![\\w])");

    /** CEP formatado (00000-000). */
    private static final Pattern CEP = Pattern.compile("(?<![\\w.])\\d{5}-\\d{3}(?![\\w])");

    /** Valores monetários em reais. */
    private static final Pattern MOEDA = Pattern.compile("R\\$\\s?-?\\d[\\d.]*(?:,\\d{1,2})?");

    /**
     * Cópia "limpa" de uma exceção para log: mesma classe (no texto), mesmo
     * stack trace e mesma cadeia de causas, mas com as mensagens redigidas.
     * Necessário porque o java.util.logging formata o Throwable por conta
     * própria — redigir só a mensagem do log não basta.
     */
    public static Throwable sanitize(Throwable t) {
        return sanitize(t, 0);
    }

    private static Throwable sanitize(Throwable t, int profundidade) {
        if (t == null) return null;
        Redigida r = new Redigida(t.getClass().getName(), redact(t.getMessage()));
        r.setStackTrace(t.getStackTrace());
        if (profundidade < 10) {
            Throwable causa = t.getCause();
            if (causa != null && causa != t) r.initCause(sanitize(causa, profundidade + 1));
            for (Throwable s : t.getSuppressed()) r.addSuppressed(sanitize(s, profundidade + 1));
            // PSQL guarda o detalhe de erros em lote em getNextException()
            if (t instanceof java.sql.SQLException) {
                java.sql.SQLException prox = ((java.sql.SQLException) t).getNextException();
                if (prox != null && prox != t) r.addSuppressed(sanitize(prox, profundidade + 1));
            }
        }
        return r;
    }

    /** Exceção substituta que se apresenta com o nome da classe original. */
    static final class Redigida extends Throwable {
        private static final long serialVersionUID = 1L;
        private final String classeOriginal;

        Redigida(String classeOriginal, String mensagem) {
            super(mensagem);
            this.classeOriginal = classeOriginal;
        }

        @Override
        public synchronized Throwable fillInStackTrace() { return this; }

        @Override
        public String toString() {
            String m = getMessage();
            return m == null ? classeOriginal : classeOriginal + ": " + m;
        }
    }

    /** Redige um texto livre. null → null. */
    public static String redact(String text) {
        if (text == null || text.isEmpty()) return text;
        String s = PG_KEY.matcher(text).replaceAll("$1" + Matcher.quoteReplacement(MASK) + "$3");
        s = PG_ROW.matcher(s).replaceAll("$1(" + Matcher.quoteReplacement(MASK) + ")");
        s = KV.matcher(s).replaceAll("$1" + Matcher.quoteReplacement(MASK));
        s = CNPJ.matcher(s).replaceAll("[CNPJ]");
        s = CPF.matcher(s).replaceAll("[CPF]");
        s = CEP.matcher(s).replaceAll("[CEP]");
        s = MOEDA.matcher(s).replaceAll("R\\$ " + Matcher.quoteReplacement(MASK));
        return s;
    }
}
