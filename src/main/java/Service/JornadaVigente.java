package Service;

import Model.Model.ParametroJornada;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Escolha da vigência de jornada por data (regra pura, sem banco).
 * O teto/divisor de uma data é o da vigência mais recente com início &lt;= data.
 */
public final class JornadaVigente {

    /** Antes de qualquer vigência cadastrada (ou banco indisponível): 44 h / 220. */
    public static final ParametroJornada PADRAO_44H = new ParametroJornada(
            LocalDate.of(2000, 1, 1), new BigDecimal("44.00"), new BigDecimal("220.00"),
            5, 3, "Padrão (44 h) — sem vigência cadastrada");

    private JornadaVigente() { }

    public static ParametroJornada em(List<ParametroJornada> vigencias, LocalDate data) {
        ParametroJornada melhor = null;
        if (vigencias != null && data != null) {
            for (ParametroJornada p : vigencias) {
                if (p.vigenciaInicio().isAfter(data)) continue;
                if (melhor == null || p.vigenciaInicio().isAfter(melhor.vigenciaInicio())) melhor = p;
            }
        }
        return melhor != null ? melhor : PADRAO_44H;
    }
}
