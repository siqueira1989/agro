package Model.Dao;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;

/**
 * P2 (teste E2E 09/12/2026): filtro de competência por intervalo de datas.
 *
 * <p>{@code TO_CHAR(data,'YYYY-MM') = ?} aplica função sobre a coluna e impede o uso
 * dos índices (pessoa, data): o PostgreSQL lia milhares de linhas e descartava quase
 * todas. A troca é por {@code data >= ? AND data < ?} — primeiro dia do mês e primeiro
 * dia do mês seguinte —, que usa o índice e dá o mesmo resultado.</p>
 */
public final class PeriodoMes {

    /** Trecho SQL do filtro; usar com {@link #bind}. */
    public static String filtro(String coluna) {
        return coluna + " >= ? AND " + coluna + " < ?";
    }

    /** Liga início (inclusive) e fim (exclusive) do mês nas posições {@code idx} e {@code idx+1}. */
    public static void bind(PreparedStatement ps, int idx, String periodo) throws SQLException {
        YearMonth ym = YearMonth.parse(periodo);
        ps.setDate(idx, Date.valueOf(ym.atDay(1)));
        ps.setDate(idx + 1, Date.valueOf(ym.plusMonths(1).atDay(1)));
    }

    /** true se o texto é uma competência válida no formato YYYY-MM (bug 25: 'undefined' virava 500). */
    public static boolean valido(String periodo) {
        if (periodo == null || !periodo.matches("\\d{4}-\\d{2}")) return false;
        try { YearMonth.parse(periodo); return true; }
        catch (DateTimeParseException e) { return false; }
    }

    private PeriodoMes() { }
}
