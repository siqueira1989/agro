package Service;

import Model.Model.ParametroJornada;
import Model.Model.PontoEletronico;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/**
 * Validações NOVAS do lançamento de ponto do CLT com escala (V40, EC 141/2026).
 * Regras puras: recebem o dia lançado + os pontos vizinhos (±7 dias) e a jornada vigente.
 * Todas devolvem ALERTAS que exigem confirmação do usuário (não bloqueiam sozinhas).
 *
 * Antes desta entrega NÃO existia validação de intrajornada nem de interjornada no sistema.
 */
public final class PontoRegras {

    public static final int JORNADA_EXIGE_INTERVALO_MIN = 6 * 60;   // acima de 6 h
    public static final int INTRAJORNADA_MIN = 60;                  // 1 h
    public static final int INTERJORNADA_MIN = 11 * 60;             // 11 h

    private PontoRegras() { }

    public record Aviso(String codigo, String msg) { }

    public static List<Aviso> avaliar(PontoEletronico dia, Collection<PontoEletronico> vizinhos,
                                      ParametroJornada par) {
        return avaliar(dia, vizinhos, par, true);
    }

    /** @param comEscala false = CLT sem escala: só teto semanal, intrajornada e interjornada (sem dias consecutivos) */
    public static List<Aviso> avaliar(PontoEletronico dia, Collection<PontoEletronico> vizinhos,
                                      ParametroJornada par, boolean comEscala) {
        List<Aviso> out = new ArrayList<>();
        Map<LocalDate, PontoEletronico> porData = new HashMap<>();
        for (PontoEletronico v : vizinhos) if (!v.getDataRegistro().equals(dia.getDataRegistro())) porData.put(v.getDataRegistro(), v);
        porData.put(dia.getDataRegistro(), dia);
        LocalDate d = dia.getDataRegistro();

        // 1) dias consecutivos
        int back = 0, fwd = 0;
        while (trabalhou(porData.get(d.minusDays(back + 1)))) back++;
        while (trabalhou(porData.get(d.plusDays(fwd + 1)))) fwd++;
        int run = back + fwd + 1;
        if (comEscala && run > par.maxDiasConsecutivos()) {
            out.add(new Aviso("CONSECUTIVOS", "Este lançamento faz " + run + " dias seguidos de trabalho (limite: "
                    + par.maxDiasConsecutivos() + "); o " + (back + 1) + "º dia consecutivo exige confirmação."));
        }

        // 2) teto semanal vigente
        LocalDate seg = EscalaRegras.segundaDe(d);
        int totalSemana = 0;
        for (int i = 0; i < 7; i++) {
            PontoEletronico p = porData.get(seg.plusDays(i));
            if (p != null) totalSemana += p.getTotalMinutos();
        }
        if (totalSemana > par.tetoSemanalMin()) {
            out.add(new Aviso("TETO_SEMANAL", "A semana de " + seg + " soma " + fmt(totalSemana)
                    + " h, acima do teto vigente de " + par.horasSemanais().stripTrailingZeros().toPlainString()
                    + " h (parâmetro de jornada de " + par.vigenciaInicio() + ")."));
        }

        // 3) intrajornada: jornada > 6 h exige >= 1 h de intervalo
        LocalTime ult = ultimaSaida(dia);
        if (ult != null && dia.getTotalMinutos() > JORNADA_EXIGE_INTERVALO_MIN) {
            int gap = 0;
            if (dia.getSaida1() != null && dia.getEntrada2() != null) {
                gap = (int) Duration.between(dia.getSaida1(), dia.getEntrada2()).toMinutes();
                if (gap < 0) gap += 24 * 60;
            }
            if (gap < INTRAJORNADA_MIN) {
                out.add(new Aviso("INTRAJORNADA", "Jornada de " + fmt(dia.getTotalMinutos())
                        + " h com intervalo de " + gap + " min: o mínimo é 1 h para jornada acima de 6 h."));
            }
        }

        // 4) interjornada: >= 11 h entre o fim de um dia e o início do seguinte
        PontoEletronico ant = porData.get(d.minusDays(1));
        if (ant != null && ultimaSaida(ant) != null && primeiraEntrada(dia) != null) {
            long gap = Duration.between(fim(ant), inicio(dia)).toMinutes();
            if (gap < INTERJORNADA_MIN) {
                out.add(new Aviso("INTERJORNADA", "Apenas " + fmt((int) Math.max(gap, 0))
                        + " h entre o fim do turno de " + ant.getDataRegistro() + " e o início deste: o mínimo é 11 h."));
            }
        }
        PontoEletronico prox = porData.get(d.plusDays(1));
        if (prox != null && ult != null && primeiraEntrada(prox) != null) {
            long gap = Duration.between(fim(dia), inicio(prox)).toMinutes();
            if (gap < INTERJORNADA_MIN) {
                out.add(new Aviso("INTERJORNADA", "Apenas " + fmt((int) Math.max(gap, 0))
                        + " h entre o fim deste turno e o início do turno de " + prox.getDataRegistro() + ": o mínimo é 11 h."));
            }
        }
        return out;
    }

    // ───────────────────────── helpers ─────────────────────────

    static boolean trabalhou(PontoEletronico p) {
        return p != null && (p.getEntrada1() != null || p.getSaida1() != null || p.getEntrada2() != null
                || p.getSaida2() != null || p.getTotalMinutos() > 0);
    }

    static LocalTime ultimaSaida(PontoEletronico p) {
        return p.getSaida2() != null ? p.getSaida2() : p.getSaida1();
    }

    static LocalTime primeiraEntrada(PontoEletronico p) {
        return p.getEntrada1() != null ? p.getEntrada1() : p.getEntrada2();
    }

    private static LocalDateTime inicio(PontoEletronico p) {
        return LocalDateTime.of(p.getDataRegistro(), primeiraEntrada(p));
    }

    /** Fim do turno; saída menor/igual à entrada = virou a meia-noite. */
    private static LocalDateTime fim(PontoEletronico p) {
        LocalDateTime f = LocalDateTime.of(p.getDataRegistro(), ultimaSaida(p));
        if (!f.isAfter(inicio(p))) f = f.plusDays(1);
        return f;
    }

    static String fmt(int min) {
        return String.format("%02d:%02d", min / 60, min % 60);
    }
}
