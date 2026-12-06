package Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.Function;

/** Regras puras (testáveis) das chaves de cálculo do CLT — V41. Aplicadas por recomendação; validar com o contador. */
public final class RegrasFolhaClt {

    private static final BigDecimal C60 = BigDecimal.valueOf(60);

    private RegrasFolhaClt() { }

    /**
     * Domingo trabalhado paga 100%?
     * @param semanaTemFolgaCompensatoria regra legada (ponto marcado como folga compensatória na semana)
     * @param folgaNaEscala true/false se a escala do colaborador cobre o dia (folga/trabalho); null = sem escala
     * @param regra "ESCALA" ou "LEGADO"
     */
    public static boolean domingoPagaCem(boolean isDomingo, boolean semanaTemFolgaCompensatoria,
                                         Boolean folgaNaEscala, String regra) {
        if (!isDomingo) return false;
        if ("ESCALA".equals(regra) && folgaNaEscala != null) return folgaNaEscala;   // só domingo em FOLGA da escala
        return !semanaTemFolgaCompensatoria;                                          // regra anterior / sem escala
    }

    /** Hora extra exibida no perfil: valor cadastrado, senão (salário ÷ divisor da vigência, jornada proporcional) × 1,5. */
    public static BigDecimal horaExtraPerfil(BigDecimal salario, int jornada, BigDecimal manual, BigDecimal divisorMensal8h) {
        if (manual != null && manual.compareTo(BigDecimal.ZERO) > 0) return manual;
        if (salario == null || salario.compareTo(BigDecimal.ZERO) <= 0) return BigDecimal.ZERO;
        return ParametrosFolhaService.valorHoraFolhaComDivisor(salario, jornada, divisorMensal8h)
                .multiply(new BigDecimal("1.50")).setScale(2, RoundingMode.HALF_UP);
    }

    /** Data usada para escolher o divisor: o próprio dia (DIA) ou o último dia do período (FIM_MES). */
    public static LocalDate dataRefDivisor(String modo, LocalDate dia, LocalDate fimPeriodo) {
        return "FIM_MES".equals(modo) ? fimPeriodo : dia;
    }

    /**
     * Soma, sem arredondar, horas × (valor da hora da data de referência × fator).
     * Minutos com o mesmo valor de hora são somados antes — com um único divisor no período o resultado
     * é idêntico ao cálculo antigo (horas totais × valor da hora).
     */
    public static BigDecimal somaPorHora(Map<LocalDate, Integer> minutosPorRef,
                                         Function<LocalDate, BigDecimal> valorHora, BigDecimal fator) {
        Map<BigDecimal, Integer> grupos = new java.util.LinkedHashMap<>();
        for (Map.Entry<LocalDate, Integer> e : minutosPorRef.entrySet()) {
            grupos.merge(valorHora.apply(e.getKey()), e.getValue(), Integer::sum);
        }
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<BigDecimal, Integer> g : grupos.entrySet()) {
            BigDecimal horas = BigDecimal.valueOf(g.getValue()).divide(C60, 4, RoundingMode.HALF_UP);
            total = total.add(horas.multiply(g.getKey()).multiply(fator));
        }
        return total;
    }
}
