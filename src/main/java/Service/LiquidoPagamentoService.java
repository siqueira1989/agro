package Service;

import Model.Dao.FechamentoFolhaDAO;
import Model.Dao.FuncionarioDiaristaDAO;
import Model.Dao.LancamentoEmpreitaDAO;
import Model.Dao.PontoEletronicoDAO;
import Model.Dao.ProducaoCaixaDAO;
import Model.Dao.ValeFuncionarioDAO;
import Model.Model.FechamentoFolha;
import Model.Model.FuncionarioDiarista;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * Líquido a pagar de uma pessoa num período, calculado no servidor com a mesma regra
 * que cada perfil mostra (bug 8 do teste E2E de 09/12/2026: o pagamento aceitava
 * qualquer valor, porque o teto só existia na tela).
 *
 * <ul>
 *   <li>CLT — {@code salarioLiquido} do fechamento salvo do período (sem fechamento = 0);</li>
 *   <li>DIARISTA — valor da diária × dias com presença − vales do mês;</li>
 *   <li>EMPREITA — soma dos lançamentos do mês − vales;</li>
 *   <li>PRODUCAO — caixas manuais + caixas do Diário CONCLUIDA − vales.</li>
 * </ul>
 * Nunca negativo. Se mudar o cálculo de um perfil, mudar aqui também.
 */
public final class LiquidoPagamentoService {

    private final ValeFuncionarioDAO valeDAO = new ValeFuncionarioDAO();

    /** @param tipo CLT | DIARISTA | EMPREITA | PRODUCAO */
    public BigDecimal liquido(int id, String periodo, String tipo) throws SQLException {
        if (tipo == null) return BigDecimal.ZERO;
        BigDecimal bruto;
        switch (tipo) {
            case "CLT": {
                FechamentoFolha f = new FechamentoFolhaDAO().buscarPorPeriodo(id, periodo);
                BigDecimal l = f != null ? f.getSalarioLiquido() : null;
                return naoNegativo(l);                        // o fechamento já desconta os vales
            }
            case "DIARISTA": {
                FuncionarioDiarista d = new FuncionarioDiaristaDAO().getById(id);
                BigDecimal dia = d != null && d.getValorPorDia() != null ? d.getValorPorDia() : BigDecimal.ZERO;
                int dias = new PontoEletronicoDAO().listarPorMes(id, periodo).size();
                bruto = dia.multiply(BigDecimal.valueOf(dias));
                break;
            }
            case "EMPREITA":
                bruto = nz(new LancamentoEmpreitaDAO().somarPorMes(id, periodo));
                break;
            case "PRODUCAO": {
                ProducaoCaixaDAO pdao = new ProducaoCaixaDAO();
                bruto = nz(pdao.somarValor(id, periodo)).setScale(2, RoundingMode.HALF_UP);
                BigDecimal diario = BigDecimal.ZERO;
                List<Map<String, Object>> linhas = pdao.listarDoDiario(id, periodo);
                for (Map<String, Object> l : linhas) {
                    if (Boolean.TRUE.equals(l.get("contaNoTotal"))) diario = diario.add((BigDecimal) l.get("valor"));
                }
                bruto = bruto.add(diario.setScale(2, RoundingMode.HALF_UP));
                break;
            }
            default:
                return BigDecimal.ZERO;
        }
        return naoNegativo(bruto.subtract(nz(valeDAO.somarPorMes(id, periodo))));
    }

    private static BigDecimal nz(BigDecimal v) { return v != null ? v : BigDecimal.ZERO; }

    private static BigDecimal naoNegativo(BigDecimal v) {
        BigDecimal r = nz(v).setScale(2, RoundingMode.HALF_UP);
        return r.signum() < 0 ? BigDecimal.ZERO.setScale(2) : r;
    }
}
