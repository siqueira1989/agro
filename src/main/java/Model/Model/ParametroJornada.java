package Model.Model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Jornada vigente a partir de uma data (tabela parametro_jornada, V40).
 * Datas, tetos e divisores a validar pelo jurídico/contador.
 */
public record ParametroJornada(LocalDate vigenciaInicio,
                               BigDecimal horasSemanais,
                               BigDecimal divisorMensal,
                               int maxDiasConsecutivos,
                               int domingoFolgaACadaSemanas,
                               String descricao) {

    /** Teto semanal em minutos. */
    public int tetoSemanalMin() {
        return horasSemanais.multiply(BigDecimal.valueOf(60)).intValue();
    }
}
