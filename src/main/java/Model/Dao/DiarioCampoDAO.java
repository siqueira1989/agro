package Model.Dao;

import Model.Model.*;
import Util.PostgresConnection;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Diário de Campo — persistência, cálculo de custos (mão de obra + insumos +
 * máquinas) e baixa de estoque ao finalizar. Os custos são recalculados a cada
 * criação/edição (snapshot no cabeçalho); a baixa de estoque só ocorre no
 * finalizar. Reutiliza VinculoDAO, EstoqueMovimentoDAO e o cadastro de máquina.
 */
public class DiarioCampoDAO {

    private final VinculoDAO vinculoDAO = new VinculoDAO();
    private final EstoqueMovimentoDAO estoqueDAO = new EstoqueMovimentoDAO();

    /* ===================== CRIAÇÃO ===================== */

    public int inserirCompleto(DiarioCampo d) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                int id = proximoId(c);
                int ano = (d.getData() != null ? d.getData() : LocalDate.now()).getYear();
                String numero = ano + "-" + String.format("%06d", id);
                inserirCabecalho(c, id, numero, d);
                LocalDate dataExec = d.getData() != null ? d.getData() : LocalDate.now();
                for (DiarioFuncionario f : d.getFuncionarios()) inserirFuncionario(c, id, f, dataExec);
                for (DiarioMaquina m : d.getMaquinas()) inserirMaquina(c, id, m);
                for (DiarioInsumo i : d.getInsumos()) inserirInsumo(c, id, i);
                for (DiarioDespesa dsp : d.getDespesas()) inserirDespesa(c, id, dsp, dataExec);
                registrarPrecoCaixaSeAusente(c, id, d.getFuncionarios());
                // PLANEJADA é apenas agendamento (previsão): não calcula custo. EM_ANDAMENTO/CONCLUIDA calculam.
                if (calculaCusto(d.getStatus())) recalcularCustos(c, id); else zerarCustos(c, id);
                c.commit();
                d.setIdDiario(id); d.setNumeroDiario(numero);
                return id;
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    /**
     * Edita um diário não concluído: substitui cabeçalho, máquinas e insumos, recalcula custos.
     * NÃO mexe em diario_funcionario — mão de obra é gerenciada por {@link #adicionarExecucao}
     * (permite múltiplos dias/equipes por diário, somando o custo total); editar aqui não apaga
     * o histórico de execuções já registradas.
     */
    public void atualizarCompleto(DiarioCampo d) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                String status = statusAtual(c, d.getIdDiario());
                if ("CONCLUIDA".equals(status)) {
                    throw new IllegalArgumentException("Diário concluído não pode ser editado.");
                }
                String statusFinal = atualizarCabecalho(c, d, status);

                try (PreparedStatement st = c.prepareStatement(
                        "DELETE FROM diario_maquina WHERE iddiario=?")) {
                    st.setInt(1, d.getIdDiario()); st.executeUpdate();
                }

                // P1-7: o DELETE apagava TODAS as linhas de diario_insumo, inclusive
                // as marcadas baixado=true. A movimentação de estoque continuava no
                // extrato, mas o vínculo com o diário sumia — e uma nova finalização
                // baixava o mesmo insumo outra vez. Linhas já baixadas ficam.
                try (PreparedStatement st = c.prepareStatement(
                        "DELETE FROM diario_insumo WHERE iddiario=? AND baixado = false")) {
                    st.setInt(1, d.getIdDiario()); st.executeUpdate();
                }
                for (DiarioMaquina m : d.getMaquinas()) inserirMaquina(c, d.getIdDiario(), m);
                for (DiarioInsumo i : d.getInsumos()) {
                    // Não reinserir um insumo cuja baixa já foi feita: a linha
                    // preservada acima continua valendo (P1-7).
                    if (!insumoJaBaixado(c, d.getIdDiario(), i.getIdInsumo())) {
                        inserirInsumo(c, d.getIdDiario(), i);
                    }
                }
                // PLANEJADA continua sem custo (previsão); EM_ANDAMENTO/CONCLUIDA calculam.
                // Usa o status EFETIVAMENTE gravado, não o que veio no payload: uma
                // requisição sem o campo "status" rebaixava um diário EM_ANDAMENTO
                // para PLANEJADA e zerava custos já apurados, respondendo "sucesso".
                if (calculaCusto(statusFinal)) recalcularCustos(c, d.getIdDiario());
                else zerarCustos(c, d.getIdDiario());
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback(); throw e;
            } finally { c.setAutoCommit(true); }
        }
    }

    /**
     * Registra uma nova execução (dia + equipe) num diário já em EM_ANDAMENTO, sem apagar as
     * execuções anteriores — o custo total soma automaticamente todas (recalcularCustos agrega
     * todas as linhas de diario_funcionario/diario_despesa do diário). Despesas seguem o mesmo
     * regime de mão de obra: só entram por aqui (ou na criação), nunca são apagadas por
     * {@link #atualizarCompleto} — cada compra lançada é histórico.
     */
    public void adicionarExecucao(int idDiario, LocalDate dataExecucao, List<DiarioFuncionario> funcionarios,
                                   List<DiarioDespesa> despesas) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                String status = statusAtual(c, idDiario);
                if (!"EM_ANDAMENTO".equals(status)) throw new SQLException("Só é possível registrar execução em diários EM_ANDAMENTO.");
                for (DiarioFuncionario f : funcionarios) inserirFuncionario(c, idDiario, f, dataExecucao);
                for (DiarioDespesa d : despesas) inserirDespesa(c, idDiario, d, dataExecucao);
                registrarPrecoCaixaSeAusente(c, idDiario, funcionarios);
                recalcularCustos(c, idDiario);
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    /**
     * Colheita (onda 2): o preço da caixa de colheita (CAIXA_COLHEITA/CONTENTOR) é por alimento +
     * área e fica em Despesas/Custos (V28). Se ainda não há preço para a cultura/área do diário,
     * registra o preço/caixa informado na PRIMEIRA linha em regime PRODUCAO — linhas com preços
     * diferentes não mudam o cadastro. Preço já cadastrado nunca é sobrescrito daqui (quem altera
     * é a tela de Despesas). Roda na transação do salvar: falhou o registro, falha o diário.
     */
    private void registrarPrecoCaixaSeAusente(Connection c, int idDiario, List<DiarioFuncionario> funcionarios)
            throws SQLException {
        BigDecimal preco = null;
        for (DiarioFuncionario f : funcionarios) {
            if ("PRODUCAO".equals(f.getRegimeTrabalho()) && f.getPrecoPorCaixa() != null && f.getPrecoPorCaixa().signum() > 0) {
                preco = f.getPrecoPorCaixa(); break;
            }
        }
        if (preco == null) return;
        String nomeTipo; Integer idCultura, idArea;
        try (PreparedStatement st = c.prepareStatement("SELECT t.nome, d.id_cultura, d.id_area FROM diario_campo d "
                + "JOIN diario_tipo_atividade t ON t.idtipo=d.id_tipo_atividade WHERE d.iddiario=?")) {
            st.setInt(1, idDiario);
            try (ResultSet rs = st.executeQuery()) {
                if (!rs.next()) return;
                nomeTipo = rs.getString(1); idCultura = (Integer) rs.getObject(2); idArea = (Integer) rs.getObject(3);
            }
        }
        if (nomeTipo == null || !nomeTipo.toLowerCase().contains("colh") || idCultura == null || idArea == null) return;
        DespesasCustosDAO despDAO = new DespesasCustosDAO();
        if (despDAO.buscarPrecoCaixa(c, "CAIXA_COLHEITA", idCultura, idArea, "CONTENTOR") != null) return;
        despDAO.registrarPrecoCaixa(c, "CAIXA_COLHEITA", idCultura, idArea, "CONTENTOR", null, preco);
    }

    /** Só calcula custos para atividades em Execução ou Concluídas; Planejada é previsão (custo 0). */
    private boolean calculaCusto(String status) {
        return "EM_ANDAMENTO".equals(status) || "CONCLUIDA".equals(status);
    }

    /** Zera os custos do diário (usado quando a atividade está apenas Planejada). */
    private void zerarCustos(Connection c, int idDiario) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("UPDATE diario_campo SET custo_mao_obra=0, "
                + "custo_insumos=0, custo_maquinas=0, custo_despesas=0, custo_total=0 WHERE iddiario=?")) {
            st.setInt(1, idDiario); st.executeUpdate();
        }
    }

    private void inserirCabecalho(Connection c, int id, String numero, DiarioCampo d) throws SQLException {
        String sql = "INSERT INTO diario_campo (iddiario, numero_diario, data, id_area, id_quadra, id_cultura, "
                + "id_responsavel, id_tipo_atividade, descricao, status, data_prevista, data_realizada, "
                + "hora_inicio, hora_fim, observacoes, id_safra) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, id); st.setString(2, numero);
            st.setDate(3, Date.valueOf(d.getData() != null ? d.getData() : LocalDate.now()));
            setIntOrNull(st, 4, d.getIdArea()); setIntOrNull(st, 5, d.getIdQuadra()); setIntOrNull(st, 6, d.getIdCultura());
            setIntOrNull(st, 7, d.getIdResponsavel()); st.setInt(8, d.getIdTipoAtividade());
            st.setString(9, d.getDescricao()); st.setString(10, d.getStatus() != null ? d.getStatus() : "PLANEJADA");
            setDateOrNull(st, 11, d.getDataPrevista()); setDateOrNull(st, 12, d.getDataRealizada());
            setTimeOrNull(st, 13, d.getHoraInicio()); setTimeOrNull(st, 14, d.getHoraFim());
            st.setString(15, d.getObservacoes()); setIntOrNull(st, 16, d.getIdSafra());
            st.executeUpdate();
        }
    }

    /**
     * Grava o cabeçalho e devolve o status que ficou efetivamente no banco.
     *
     * @param statusAtualDoBanco status antes da edição, lido pelo chamador
     */
    private String atualizarCabecalho(Connection c, DiarioCampo d, String statusAtualDoBanco)
            throws SQLException {
        // O status so muda se o payload trouxer um valor VALIDO e a transicao for
        // permitida; caso contrario o atual e preservado. Antes, qualquer valor
        // diferente de EM_ANDAMENTO virava PLANEJADA — inclusive a ausencia do
        // campo —, o que rebaixava o diario e, na sequencia, zerava seus custos.
        // Era tambem um desvio da maquina de estados: CANCELADA voltava a
        // PLANEJADA por "acao=update", sem passar por definirStatus.
        String novoStatus = statusAtualDoBanco;
        String pedido = d.getStatus() == null ? null : d.getStatus().trim().toUpperCase();
        if ("EM_ANDAMENTO".equals(pedido) || "PLANEJADA".equals(pedido)) {
            if (pedido.equals(statusAtualDoBanco)
                    || !STATUS_CONHECIDOS.contains(statusAtualDoBanco)
                    || TRANSICOES_PERMITIDAS.get(pedido).contains(statusAtualDoBanco)) {
                novoStatus = pedido;
            } else {
                throw new IllegalArgumentException(
                    "Transição de status inválida: " + statusAtualDoBanco + " para " + pedido + ".");
            }
        }
        String sql = "UPDATE diario_campo SET data=?, id_area=?, id_quadra=?, id_cultura=?, id_responsavel=?, "
                + "id_tipo_atividade=?, descricao=?, data_prevista=?, hora_inicio=?, hora_fim=?, observacoes=?, id_safra=?, status=? WHERE iddiario=?";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setDate(1, Date.valueOf(d.getData() != null ? d.getData() : LocalDate.now()));
            setIntOrNull(st, 2, d.getIdArea()); setIntOrNull(st, 3, d.getIdQuadra()); setIntOrNull(st, 4, d.getIdCultura());
            setIntOrNull(st, 5, d.getIdResponsavel()); st.setInt(6, d.getIdTipoAtividade());
            st.setString(7, d.getDescricao()); setDateOrNull(st, 8, d.getDataPrevista());
            setTimeOrNull(st, 9, d.getHoraInicio()); setTimeOrNull(st, 10, d.getHoraFim());
            st.setString(11, d.getObservacoes()); setIntOrNull(st, 12, d.getIdSafra());
            st.setString(13, novoStatus); st.setInt(14, d.getIdDiario());
            st.executeUpdate();
        }
        return novoStatus;
    }

    private int proximoId(Connection c) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT nextval('diario_campo_iddiario_seq')");
             ResultSet rs = st.executeQuery()) { rs.next(); return rs.getInt(1); }
    }

    private void inserirFuncionario(Connection c, int idDiario, DiarioFuncionario f, LocalDate dataExecucao) throws SQLException {
        String tipo = f.getTipoFuncionario() != null ? f.getTipoFuncionario() : resolverTipo(c, f.getIdPessoa());

        // Regime PRODUCAO (colheita por caixa) é independente do tipo de contrato: qualquer
        // CLT/DIARISTA/EMPREITA pode ser pago só pela caixa nesta atividade. O valor é
        // calculado aqui (nunca confia no total enviado pelo cliente); horas_trabalhadas é
        // forçado a zero — essa linha não entra no rateio de diária/hora do dia (P1-6/P1-11
        // continuam valendo para quem estiver em REGIME_SISTEMA).
        //
        // quantidade_caixas é INDEPENDENTE do regime: é o volume que a pessoa colheu, registrado
        // sempre que a linha pertence a uma atividade de Colheita (regimeTrabalho não-nulo),
        // mesmo que ela continue sendo paga pelo regime normal do contrato — senão o total do
        // lote (Módulo Colheita) subcontaria a colheita de quem não está em regime de produção.
        // preco_por_caixa/valor_regime continuam exclusivos de PRODUCAO: só ali o preço afeta o
        // pagamento.
        boolean ehLinhaColheita = f.getRegimeTrabalho() != null;
        boolean regimeProducao = "PRODUCAO".equals(f.getRegimeTrabalho());
        BigDecimal horas = regimeProducao ? BigDecimal.ZERO : nz(f.getHorasTrabalhadas());
        BigDecimal qtdCaixas = ehLinhaColheita ? nz(f.getQuantidadeCaixas()) : null;
        BigDecimal precoCaixa = regimeProducao ? nz(f.getPrecoPorCaixa()) : null;
        BigDecimal valorRegime = regimeProducao
                ? nz(f.getQuantidadeCaixas()).multiply(nz(f.getPrecoPorCaixa())).setScale(2, RoundingMode.HALF_UP)
                : null;

        String sql = "INSERT INTO diario_funcionario (iddiario, idpessoa, tipo_funcionario, funcao_exercida, "
                + "horas_trabalhadas, custo_hora, valor_contratado, custo, data_execucao, "
                + "regime_trabalho, quantidade_caixas, preco_por_caixa, valor_regime) VALUES (?,?,?,?,?,0,?,0,?,?,?,?,?)";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idDiario); st.setInt(2, f.getIdPessoa()); st.setString(3, tipo);
            st.setString(4, f.getFuncaoExercida()); st.setBigDecimal(5, horas);
            st.setBigDecimal(6, nz(f.getValorContratado()));
            st.setDate(7, Date.valueOf(f.getDataExecucao() != null ? f.getDataExecucao() : dataExecucao));
            st.setString(8, f.getRegimeTrabalho());
            setBigDecimalOrNull(st, 9, qtdCaixas); setBigDecimalOrNull(st, 10, precoCaixa);
            setBigDecimalOrNull(st, 11, valorRegime);
            st.executeUpdate();
        }
    }

    private void inserirMaquina(Connection c, int idDiario, DiarioMaquina m) throws SQLException {
        String nome = m.getNome(); String categoria = m.getCategoria();
        if (m.getIdMaquina() != null) {   // snapshot do cadastro
            try (PreparedStatement q = c.prepareStatement("SELECT nome, tipo FROM maquina WHERE idmaquina=?")) {
                q.setInt(1, m.getIdMaquina());
                ResultSet rs = q.executeQuery();
                if (rs.next()) { nome = rs.getString(1); categoria = rs.getString(2); }
            }
        }
        String sql = "INSERT INTO diario_maquina (iddiario, id_maquina, categoria, nome, horimetro_inicial, "
                + "horimetro_final, horas_trabalhadas, km, valor_hora, custo) VALUES (?,?,?,?,?,?,?,?,0,0)";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idDiario); setIntOrNull(st, 2, m.getIdMaquina());
            st.setString(3, categoria); st.setString(4, nome);
            st.setBigDecimal(5, nz(m.getHorimetroInicial())); st.setBigDecimal(6, nz(m.getHorimetroFinal()));
            st.setBigDecimal(7, nz(m.getHorasTrabalhadas())); st.setBigDecimal(8, nz(m.getKm()));
            st.executeUpdate();
        }
    }

    /**
     * quantidade (o que será debitado do estoque ao finalizar) NUNCA vem do cliente — é calculada
     * aqui de uma de duas formas, mutuamente exclusivas:
     *   - DEFENSIVO (aplicação por calda): dosePorUnidade × doseTotalAplicada. Ex.: dose de 2 mL
     *     por litro de calda, 300 L de calda aplicados → 600 mL do produto consumidos.
     *   - ADUBO (aplicação direta, sem calda): quantidadeDireta usada como veio — já é a
     *     quantidade final na unidade do insumo (normalmente calculada no cliente a partir do nº
     *     de sacos × peso do saco cadastrado, mas o "nº de sacos" em si não é enviado nem
     *     conferido aqui, só o resultado).
     * Quem decide qual delas vale é a presença de quantidadeDireta>0; sem ela, cai no modelo dose×
     * total (mesmo que venha tudo zerado — a validação de obrigatoriedade é do Controller).
     */
    private void inserirInsumo(Connection c, int idDiario, DiarioInsumo i) throws SQLException {
        String unidade = unidadeInsumo(c, i.getIdInsumo());
        // ADUBO por forma de aplicação (V27): o total vem de forma × qtd informada, nunca do cliente.
        BigDecimal porPlantaKg = null;
        String forma = i.getFormaAplicacao();
        if (forma != null && !forma.isBlank()) {
            BigDecimal totalKg = totalKgAdubo(forma, i.getQtdInformada(), i.getPesoSacoKg());
            BigDecimal naUnidade = kgParaUnidade(totalKg, unidade);
            if (naUnidade == null) throw new SQLException("Insumo " + i.getIdInsumo() + " não é de massa (unidade " + unidade + "): não aceita sacos/toneladas.");
            i.setQuantidadeDireta(naUnidade);
            if (i.getPlantasAplicadas() != null && i.getPlantasAplicadas() > 0)
                porPlantaKg = totalKg.divide(new BigDecimal(i.getPlantasAplicadas()), 4, RoundingMode.HALF_UP);
        } else {
            forma = null;
        }
        boolean porQuantidadeDireta = i.getQuantidadeDireta() != null && i.getQuantidadeDireta().signum() > 0;
        BigDecimal dosePorUnidade = porQuantidadeDireta ? null : nz(i.getDosePorUnidade());
        BigDecimal doseTotalAplicada = porQuantidadeDireta ? null : nz(i.getDoseTotalAplicada());
        BigDecimal quantidade = porQuantidadeDireta
                ? i.getQuantidadeDireta().setScale(3, RoundingMode.HALF_UP)
                : dosePorUnidade.multiply(doseTotalAplicada).setScale(3, RoundingMode.HALF_UP);
        String sql = "INSERT INTO diario_insumo (iddiario, id_insumo, quantidade, unidade, "
                + "dose_por_unidade, dose_total_aplicada, quantidade_direta, custo_unitario, custo, baixado, "
                + "forma_aplicacao, peso_saco_kg, qtd_informada, plantas_aplicadas, quantidade_por_planta_kg) "
                + "VALUES (?,?,?,?,?,?,?,0,0,false,?,?,?,?,?)";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idDiario); st.setInt(2, i.getIdInsumo()); st.setBigDecimal(3, quantidade);
            st.setString(4, unidade);
            setBigDecimalOrNull(st, 5, dosePorUnidade); setBigDecimalOrNull(st, 6, doseTotalAplicada);
            setBigDecimalOrNull(st, 7, porQuantidadeDireta ? quantidade : null);
            st.setString(8, forma);
            setBigDecimalOrNull(st, 9, "SACO".equals(forma) ? i.getPesoSacoKg() : null);
            setBigDecimalOrNull(st, 10, forma != null ? i.getQtdInformada() : null);
            if (forma != null && i.getPlantasAplicadas() != null && i.getPlantasAplicadas() > 0) st.setInt(11, i.getPlantasAplicadas());
            else st.setNull(11, java.sql.Types.INTEGER);
            setBigDecimalOrNull(st, 12, porPlantaKg);
            st.executeUpdate();
        }
    }

    /**
     * Linha de insumo JÁ BAIXADA, na transação do chamador (não faz commit/rollback): a saída de
     * estoque foi feita por quem chama (ex.: Processar da Colheita consome as embalagens — V34).
     * Grava quantidade_direta = quantidade, custo_unitario = preço médio no momento da baixa e
     * baixado = true, para o {@link #finalizar(int)} não baixar de novo; depois recalcula os custos
     * do diário (custo_insumos/custo_total). Cancelar o diário não estorna o estoque (igual às
     * demais baixas: estorno é decisão explícita, não mudança de status).
     */
    public void inserirInsumoBaixado(Connection c, int idDiario, int idInsumo, BigDecimal quantidade,
                                     String unidade, BigDecimal custoUnitario) throws SQLException {
        BigDecimal qtd = quantidade.setScale(3, RoundingMode.HALF_UP);
        BigDecimal unit = nz(custoUnitario).setScale(2, RoundingMode.HALF_UP);
        try (PreparedStatement st = c.prepareStatement(
                "INSERT INTO diario_insumo (iddiario, id_insumo, quantidade, unidade, quantidade_direta, "
              + "custo_unitario, custo, baixado) VALUES (?,?,?,?,?,?,?,true)")) {
            st.setInt(1, idDiario); st.setInt(2, idInsumo); st.setBigDecimal(3, qtd); st.setString(4, unidade);
            st.setBigDecimal(5, qtd); st.setBigDecimal(6, unit);
            st.setBigDecimal(7, qtd.multiply(unit).setScale(2, RoundingMode.HALF_UP));
            st.executeUpdate();
        }
        recalcularCustos(c, idDiario);
    }

    /** Pesos de saco aceitos para adubo (kg). */
    public static final java.util.Set<Integer> PESOS_SACO_KG = java.util.Set.of(5, 10, 25, 50);

    /** Total em kg de uma linha de adubo: SACO = nº sacos × peso do saco; TONELADA = t × 1000; KG = kg. */
    public static BigDecimal totalKgAdubo(String forma, BigDecimal qtd, BigDecimal pesoSacoKg) {
        BigDecimal q = nz(qtd);
        switch (forma) {
            case "SACO":     return q.multiply(nz(pesoSacoKg));
            case "TONELADA": return q.multiply(new BigDecimal(1000));
            case "KG":       return q;
            default: throw new IllegalArgumentException("Forma de aplicação inválida: " + forma);
        }
    }

    /** Converte kg para a unidade de massa do insumo (G/KG/T); null se a unidade não for de massa. */
    public static BigDecimal kgParaUnidade(BigDecimal kg, String unidade) {
        if ("KG".equalsIgnoreCase(unidade)) return kg.setScale(3, RoundingMode.HALF_UP);
        if ("T".equalsIgnoreCase(unidade))  return kg.divide(new BigDecimal(1000), 3, RoundingMode.HALF_UP);
        if ("G".equalsIgnoreCase(unidade))  return kg.multiply(new BigDecimal(1000)).setScale(3, RoundingMode.HALF_UP);
        return null;
    }

    /**
     * Insere uma despesa lançada numa execução. Nome/classificação/valor de
     * referência vêm do catálogo pelo id (nunca confia no texto enviado pelo
     * cliente); para despesa FIXO o valor unitário também vem do catálogo,
     * ignorando o que o cliente mandou — só VARIAVEL aceita o valor informado
     * (é o caso da marmita: cada compra com seu próprio preço).
     */
    private void inserirDespesa(Connection c, int idDiario, DiarioDespesa d, LocalDate dataExecucaoPadrao) throws SQLException {
        String[] cat = despesaCatalogo(c, d.getIdDespesaCusto());
        if (cat == null) throw new SQLException("Despesa/Custo não encontrada: " + d.getIdDespesaCusto());
        boolean fixo = "FIXO".equalsIgnoreCase(cat[1]);
        BigDecimal valorCatalogo = new BigDecimal(cat[2]);
        BigDecimal qtd = (d.getQuantidade() != null && d.getQuantidade().signum() > 0) ? d.getQuantidade() : BigDecimal.ONE;
        BigDecimal valorUnit = (fixo ? valorCatalogo : nz(d.getValorUnitario())).setScale(2, RoundingMode.HALF_UP);
        BigDecimal valor = qtd.multiply(valorUnit).setScale(2, RoundingMode.HALF_UP);
        String sql = "INSERT INTO diario_despesa (iddiario, iddespesascusto, descricao, quantidade, "
                   + "valor_unitario, valor, data_execucao) VALUES (?,?,?,?,?,?,?)";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idDiario); st.setInt(2, d.getIdDespesaCusto()); st.setString(3, cat[0]);
            st.setBigDecimal(4, qtd); st.setBigDecimal(5, valorUnit); st.setBigDecimal(6, valor);
            st.setDate(7, Date.valueOf(d.getDataExecucao() != null ? d.getDataExecucao() : dataExecucaoPadrao));
            st.executeUpdate();
        }
    }

    /** [despesascusto, classificacao, valordespesascustos] do catálogo, ou null. */
    private String[] despesaCatalogo(Connection c, int idDespesaCusto) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(
                "SELECT despesascusto, classificacao, valordespesascustos FROM despesascusto WHERE iddespesascusto=?")) {
            st.setInt(1, idDespesaCusto); ResultSet rs = st.executeQuery();
            if (!rs.next()) return null;
            return new String[]{ rs.getString(1), rs.getString(2), nz(rs.getBigDecimal(3)).toPlainString() };
        }
    }

    /* ===================== CÁLCULO DE CUSTOS ===================== */

    /**
     * Recalcula custos de mão de obra, máquinas e insumos e grava os snapshots
     * no cabeçalho. NÃO mexe em estoque nem status (isso é do finalizar).
     */
    public void recalcularCustos(Connection c, int idDiario) throws SQLException {
        BigDecimal custoMO = BigDecimal.ZERO, custoMaq = BigDecimal.ZERO, custoIns = BigDecimal.ZERO;

        // Pares (pessoa, dia) de diaristas tocados aqui: ao fim, os OUTROS diários
        // do mesmo dia precisam ser reajustados, senão o rateio fica pela metade
        // (um diário com a diária cheia e o outro com a metade).
        List<int[]> diaristasParaRatear = new ArrayList<>();
        List<LocalDate> diasParaRatear = new ArrayList<>();

        // Mão de obra
        for (Object[] f : carregarFuncBrutos(c, idDiario)) {
            int id = (int) f[0]; String tipo = (String) f[1]; BigDecimal horas = (BigDecimal) f[2];
            BigDecimal valorContratado = (BigDecimal) f[4];
            int idpessoa = (int) f[5];
            LocalDate dataExec = (LocalDate) f[6];
            String regime = (String) f[7]; BigDecimal valorRegime = (BigDecimal) f[8];
            BigDecimal custoHora = BigDecimal.ZERO, custo;

            if ("PRODUCAO".equals(regime)) {
                // Colheita por caixa: independente do tipo de contrato (CLT/DIARISTA/EMPREITA),
                // esta linha é paga só pelo valor já calculado no lançamento — anula diária/
                // hora/valor-contratado do dia para esta pessoa. Não entra no rateio de diária
                // (só as linhas DIARISTA em REGIME_SISTEMA, abaixo, alimentam esse rateio).
                custo = nz(valorRegime).setScale(2, RoundingMode.HALF_UP);

            } else if ("CLT".equalsIgnoreCase(tipo)) {
                // Acima de 8h: as 8h normais ao valor da hora normal + o excedente
                // ao valor da hora extra (cadastrado no vínculo/funcionarioclt, ou
                // 1,5x a hora normal na ausência de valor cadastrado — mesma regra
                // de ControllerCLT#valorHoraExtraEfetivo).
                custoHora = custoHoraCLT(c, idpessoa, dataExec);
                BigDecimal h = nz(horas);
                if (h.compareTo(BigDecimal.valueOf(8)) > 0) {
                    BigDecimal horasExtras = h.subtract(BigDecimal.valueOf(8));
                    BigDecimal valorHoraExtra = custoHoraExtraCLT(c, idpessoa, dataExec);
                    custo = custoHora.multiply(BigDecimal.valueOf(8))
                            .add(valorHoraExtra.multiply(horasExtras))
                            .setScale(2, RoundingMode.HALF_UP);
                } else {
                    custo = custoHora.multiply(h).setScale(2, RoundingMode.HALF_UP);
                }

            } else if ("DIARISTA".equalsIgnoreCase(tipo)) {
                // Até 8h no dia: a diária é prorateada pelas horas lançadas
                // (diária/8 × horas). Acima de 8h: a diária cheia. P1-6 segue
                // valendo — se a pessoa tem mais de um lançamento no mesmo dia,
                // o total do dia continua limitado a uma diária, rateado entre
                // os lançamentos proporcionalmente às horas de cada um.
                custo = custoDiariaPorHoras(c, idpessoa, dataExec, nz(horas));
                diaristasParaRatear.add(new int[]{ idpessoa });
                diasParaRatear.add(dataExec);

            } else if ("EMPREITA".equalsIgnoreCase(tipo)) {
                // P1-6: usava funcionarioempreita.valorfixoacordado — o valor do
                // CONTRATO INTEIRO — em cada atividade. Um empreiteiro lançado em
                // cinco atividades custava cinco vezes o contrato, inflando custo
                // por hectare, custo por planta e o rateio por talhão da Safra.
                // Passa a usar o valor acordado PARA ESTA ATIVIDADE, que a coluna
                // valor_contratado já gravava e ninguém lia.
                custo = nz(valorContratado).setScale(2, RoundingMode.HALF_UP);
                if (custo.signum() == 0) {
                    Util.LogUtil.aviso(DiarioCampoDAO.class,
                            "Empreita sem valor_contratado no diário " + idDiario
                          + " (pessoa " + idpessoa + "): custo lançado como zero. "
                          + "Informe o valor acordado para a atividade.", null);
                }

            } else {
                custo = BigDecimal.ZERO;
            }
            try (PreparedStatement st = c.prepareStatement("UPDATE diario_funcionario SET custo_hora=?, custo=? WHERE id=?")) {
                st.setBigDecimal(1, custoHora); st.setBigDecimal(2, custo); st.setInt(3, id); st.executeUpdate();
            }
            custoMO = custoMO.add(custo);
        }

        // Máquinas (custo via cadastro: veículo=km×custo_km, demais=horas×custo_hora)
        for (Object[] m : carregarMaqBrutos(c, idDiario)) {
            int id = (int) m[0]; Integer idMaq = (Integer) m[1]; BigDecimal horas = (BigDecimal) m[2];
            BigDecimal km = (BigDecimal) m[3]; BigDecimal valorHoraLegado = (BigDecimal) m[4];
            BigDecimal unit = BigDecimal.ZERO, uso;
            if (idMaq != null) {
                String[] mq = maquinaTipoCustos(c, idMaq);   // [tipo, custo_hora, custo_km]
                if (mq != null && "VEICULO".equalsIgnoreCase(mq[0])) { unit = new BigDecimal(mq[2]); uso = nz(km); }
                else { unit = new BigDecimal(mq != null ? mq[1] : "0"); uso = nz(horas); }
            } else { unit = nz(valorHoraLegado); uso = nz(horas); }  // registro livre (legado)
            BigDecimal custo = unit.multiply(uso).setScale(2, RoundingMode.HALF_UP);
            try (PreparedStatement st = c.prepareStatement("UPDATE diario_maquina SET valor_hora=?, custo=? WHERE id=?")) {
                st.setBigDecimal(1, unit); st.setBigDecimal(2, custo); st.setInt(3, id); st.executeUpdate();
            }
            custoMaq = custoMaq.add(custo);
        }

        // Insumos (custo pelo preço médio corrente; baixa é no finalizar). Linha JÁ BAIXADA mantém o
        // custo_unitario gravado no momento da baixa (decisão do usuário, 02/11): uma compra posterior
        // muda o preço médio do insumo, mas não o custo do que já saiu do estoque.
        for (Object[] i : carregarInsBrutos(c, idDiario)) {
            int id = (int) i[0]; int idInsumo = (int) i[1]; BigDecimal qtd = (BigDecimal) i[2];
            boolean baixado = (boolean) i[3];
            BigDecimal precoMedio = baixado ? nz((BigDecimal) i[4]) : precoInsumo(c, idInsumo);
            BigDecimal custo = nz(qtd).multiply(precoMedio).setScale(2, RoundingMode.HALF_UP);
            try (PreparedStatement st = c.prepareStatement("UPDATE diario_insumo SET custo_unitario=?, custo=? WHERE id=?")) {
                st.setBigDecimal(1, precoMedio); st.setBigDecimal(2, custo); st.setInt(3, id); st.executeUpdate();
            }
            custoIns = custoIns.add(custo);
        }

        // Despesas (o valor já foi travado no momento do lançamento, sem recálculo por linha)
        BigDecimal custoDesp = BigDecimal.ZERO;
        try (PreparedStatement st = c.prepareStatement("SELECT COALESCE(SUM(valor),0) FROM diario_despesa WHERE iddiario=?")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            if (rs.next()) custoDesp = nz(rs.getBigDecimal(1));
        }

        BigDecimal total = custoMO.add(custoMaq).add(custoIns).add(custoDesp);
        try (PreparedStatement st = c.prepareStatement("UPDATE diario_campo SET custo_mao_obra=?, custo_insumos=?, "
                + "custo_maquinas=?, custo_despesas=?, custo_total=? WHERE iddiario=?")) {
            st.setBigDecimal(1, custoMO); st.setBigDecimal(2, custoIns); st.setBigDecimal(3, custoMaq);
            st.setBigDecimal(4, custoDesp); st.setBigDecimal(5, total); st.setInt(6, idDiario); st.executeUpdate();
        }

        for (int k = 0; k < diaristasParaRatear.size(); k++) {
            ratearDiariaNosDemaisDiarios(c, diaristasParaRatear.get(k)[0], diasParaRatear.get(k), idDiario);
        }
    }

    /**
     * Valor de UM lançamento de diarista: até 8h somadas no dia, a diária é
     * prorateada pelas horas de cada lançamento (diária/8 × horas); acima de
     * 8h somadas, o dia vale uma diária cheia, rateada proporcionalmente às
     * horas de cada lançamento (P1-6: o total do dia nunca passa de 1 diária).
     */
    private BigDecimal custoDiariaPorHoras(Connection c, int idpessoa, LocalDate data, BigDecimal horasEntry) throws SQLException {
        BigDecimal diaria = valorDiaria(c, idpessoa);
        if (diaria.signum() == 0) return BigDecimal.ZERO;
        BigDecimal totalHorasDia = somarHorasNoDia(c, idpessoa, data, "DIARISTA");
        BigDecimal custoPorHora = diaria.divide(BigDecimal.valueOf(8), 6, RoundingMode.HALF_UP);
        if (totalHorasDia.compareTo(BigDecimal.valueOf(8)) <= 0) {
            return horasEntry.multiply(custoPorHora).setScale(2, RoundingMode.HALF_UP);
        }
        if (totalHorasDia.signum() == 0) return BigDecimal.ZERO;
        return horasEntry.divide(totalHorasDia, 10, RoundingMode.HALF_UP)
                .multiply(diaria).setScale(2, RoundingMode.HALF_UP);
    }

    /** Soma das horas lançadas por uma pessoa, de um tipo, num dia (diários não cancelados). */
    private BigDecimal somarHorasNoDia(Connection c, int idpessoa, LocalDate data, String tipo) throws SQLException {
        if (data == null) return BigDecimal.ZERO;
        String sql = "SELECT COALESCE(SUM(df.horas_trabalhadas),0) FROM diario_funcionario df "
                   + "JOIN diario_campo d ON d.iddiario = df.iddiario "
                   + "WHERE df.idpessoa = ? AND df.data_execucao = ? "
                   + "AND upper(df.tipo_funcionario) = ? AND COALESCE(d.status,'') <> 'CANCELADA'";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idpessoa); st.setDate(2, Date.valueOf(data)); st.setString(3, tipo);
            try (ResultSet rs = st.executeQuery()) { return rs.next() ? nz(rs.getBigDecimal(1)) : BigDecimal.ZERO; }
        }
    }

    /**
     * Propaga o rateio da diária para os OUTROS diários do mesmo dia.
     *
     * <p>Sem isto, o rateio só funcionava no caso de um lançamento por dia — que
     * já estava certo antes. Com dois diários: o primeiro gravava a diária cheia
     * (só existia um lançamento na hora do cálculo) e o segundo gravava metade;
     * ninguém voltava para corrigir o primeiro, e o dia somava 1,5 diária. Com
     * três, somava 1,83. Agora cada lançamento vale conforme suas PRÓPRIAS horas
     * (ver {@link #custoDiariaPorHoras}), então cada linha é recalculada com a
     * sua própria quantidade de horas, não um valor único para todas.</p>
     *
     * <p>Diários já CONCLUIDA não são alterados — o custo deles é um retrato
     * fechado —, mas continuam contando no divisor, e o fato vai para o log para
     * que a diferença não passe despercebida.</p>
     */
    private void ratearDiariaNosDemaisDiarios(Connection c, int idpessoa, LocalDate data, int idDiarioOrigem)
            throws SQLException {
        if (data == null) return;

        List<Integer> afetados = new ArrayList<>();

        String sel = "SELECT df.id, df.iddiario, df.horas_trabalhadas, d.status FROM diario_funcionario df "
                   + "JOIN diario_campo d ON d.iddiario = df.iddiario "
                   + "WHERE df.idpessoa=? AND df.data_execucao=? "
                   + "AND upper(df.tipo_funcionario)='DIARISTA' "
                   + "AND COALESCE(d.status,'') <> 'CANCELADA' AND df.iddiario <> ?";
        try (PreparedStatement st = c.prepareStatement(sel)) {
            st.setInt(1, idpessoa); st.setDate(2, Date.valueOf(data)); st.setInt(3, idDiarioOrigem);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    int idLinha = rs.getInt(1);
                    int idDiario = rs.getInt(2);
                    BigDecimal horasLinha = nz(rs.getBigDecimal(3));
                    String status = rs.getString(4);
                    BigDecimal valor = custoDiariaPorHoras(c, idpessoa, data, horasLinha);
                    if ("CONCLUIDA".equals(status)) {
                        Util.LogUtil.aviso(DiarioCampoDAO.class,
                                "Diário " + idDiario + " está CONCLUIDA e mantém a diária antiga "
                              + "do diarista " + idpessoa + " em " + data
                              + "; o rateio correto agora seria " + valor + ".", null);
                        continue;
                    }
                    try (PreparedStatement up = c.prepareStatement(
                            "UPDATE diario_funcionario SET custo=? WHERE id=?")) {
                        up.setBigDecimal(1, valor); up.setInt(2, idLinha); up.executeUpdate();
                    }
                    if (!afetados.contains(idDiario)) afetados.add(idDiario);
                }
            }
        }

        for (int idDiario : afetados) atualizarTotaisCabecalho(c, idDiario);
    }

    /** Recalcula custo_mao_obra e custo_total do cabeçalho a partir das linhas. */
    private void atualizarTotaisCabecalho(Connection c, int idDiario) throws SQLException {
        String sql = "UPDATE diario_campo d SET "
                   + "  custo_mao_obra = COALESCE((SELECT SUM(custo) FROM diario_funcionario "
                   + "                              WHERE iddiario = d.iddiario), 0), "
                   + "  custo_total = COALESCE((SELECT SUM(custo) FROM diario_funcionario "
                   + "                           WHERE iddiario = d.iddiario), 0) "
                   + "              + d.custo_insumos + d.custo_maquinas + d.custo_despesas "
                   + "WHERE d.iddiario = ?";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idDiario); st.executeUpdate();
        }
    }

    /** Finaliza: recalcula custos + baixa de estoque (bloqueia negativo, sem baixa dupla) + status CONCLUIDA. */
    public void finalizar(int idDiario) throws SQLException, EstoqueInsuficienteException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                String[] cab = statusNumeroData(c, idDiario);
                // Bug 22 (E2E 09/12): eram SQLException → 500. Regra de negócio vira
                // IllegalArgumentException, que o Controller responde como 400 com a mensagem.
                if (cab == null) throw new IllegalArgumentException("Diário não encontrado.");
                if (!"PLANEJADA".equals(cab[0]) && !"EM_ANDAMENTO".equals(cab[0]))
                    throw new IllegalArgumentException("Este diário está " + cab[0]
                            + ". Somente diários PLANEJADA/EM_ANDAMENTO podem ser finalizados.");
                LocalDate dataMov = cab[2] != null ? LocalDate.parse(cab[2]) : LocalDate.now();

                recalcularCustos(c, idDiario);

                for (Object[] i : carregarInsBrutos(c, idDiario)) {
                    int id = (int) i[0]; int idInsumo = (int) i[1]; BigDecimal qtd = (BigDecimal) i[2]; boolean baixado = (boolean) i[3];
                    if (!baixado && nz(qtd).signum() > 0) {
                        estoqueDAO.registrarSaida(c, idInsumo, qtd, dataMov, "Diário " + cab[1]);
                        try (PreparedStatement st = c.prepareStatement("UPDATE diario_insumo SET baixado=true WHERE id=?")) {
                            st.setInt(1, id); st.executeUpdate();
                        }
                    }
                }
                try (PreparedStatement st = c.prepareStatement("UPDATE diario_campo SET status='CONCLUIDA', "
                        + "data_realizada=COALESCE(data_realizada, CURRENT_DATE) WHERE iddiario=?")) {
                    st.setInt(1, idDiario); st.executeUpdate();
                }
                criarLoteColheitaSeAplicavel(c, idDiario);
                c.commit();
            } catch (SQLException | EstoqueInsuficienteException | RuntimeException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    /**
     * Horas já lançadas por pessoa numa data, somando TODOS os diários não cancelados (bug 12 do
     * E2E 09/12: limite de 16 h por funcionário por dia). O Controller soma as linhas novas.
     */
    public Map<Integer, BigDecimal> horasNoDia(java.util.Collection<Integer> idsPessoa, LocalDate data) throws SQLException {
        Map<Integer, BigDecimal> out = new java.util.HashMap<>();
        if (idsPessoa == null || idsPessoa.isEmpty() || data == null) return out;
        String sql = "SELECT df.idpessoa, COALESCE(SUM(df.horas_trabalhadas),0) FROM diario_funcionario df "
                + "JOIN diario_campo d ON d.iddiario=df.iddiario "
                + "WHERE df.idpessoa = ANY (?) AND df.data_execucao=? AND COALESCE(d.status,'') <> 'CANCELADA' "
                + "GROUP BY df.idpessoa";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setArray(1, c.createArrayOf("integer", idsPessoa.toArray()));
            st.setDate(2, Date.valueOf(data));
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) out.put(rs.getInt(1), nz(rs.getBigDecimal(2)));
            }
        }
        return out;
    }

    /** P2 (E2E 09/12): "YYYY-MM" → [1º dia do mês, 1º dia do mês seguinte) para usar índice em vez de TO_CHAR. */
    private static Date[] intervaloMes(String periodo) {
        java.time.YearMonth ym = java.time.YearMonth.parse(periodo);
        return new Date[] { Date.valueOf(ym.atDay(1)), Date.valueOf(ym.plusMonths(1).atDay(1)) };
    }

    /**
     * Ao finalizar um diário cujo tipo de atividade é "Colheita", consolida num lote (1 por
     * diário, {@code uk_colheita_lote_diario}) a soma de {@code quantidade_caixas} de todas as
     * linhas em regime PRODUCAO — módulo de Colheita e Estoque. Diário sem nenhum lançamento em
     * regime PRODUCAO não gera lote (nada foi colhido por caixa; colheita em REGIME_SISTEMA não
     * produz volume rastreado aqui). Idempotente (ON CONFLICT) porque finalizar só roda uma vez,
     * mas fica seguro caso essa consolidação precise ser reexecutada no futuro.
     */
    private void criarLoteColheitaSeAplicavel(Connection c, int idDiario) throws SQLException {
        String nomeTipo; Integer idQuadra; Integer idCultura; LocalDate data; BigDecimal qtd;
        // Soma de TODAS as linhas de mão de obra desta atividade (regime_trabalho não-nulo =
        // linha de Colheita), independente de PRODUCAO ou REGIME_SISTEMA — o volume colhido por
        // quem está no regime normal do contrato conta pro total do lote do mesmo jeito.
        String sql = "SELECT t.nome, d.id_quadra, d.id_cultura, d.data, "
                + "COALESCE((SELECT SUM(df.quantidade_caixas) FROM diario_funcionario df "
                + "           WHERE df.iddiario=d.iddiario AND df.regime_trabalho IS NOT NULL),0) AS qtd "
                + "FROM diario_campo d JOIN diario_tipo_atividade t ON t.idtipo=d.id_tipo_atividade "
                + "WHERE d.iddiario=?";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idDiario);
            try (ResultSet rs = st.executeQuery()) {
                if (!rs.next()) return;
                nomeTipo = rs.getString(1);
                idQuadra = (Integer) rs.getObject(2);
                idCultura = (Integer) rs.getObject(3);
                Date d = rs.getDate(4); data = d != null ? d.toLocalDate() : LocalDate.now();
                qtd = nz(rs.getBigDecimal(5));
            }
        }
        if (nomeTipo == null || !nomeTipo.toLowerCase().contains("colh")) return;
        if (qtd.signum() <= 0) return;

        try (PreparedStatement st = c.prepareStatement(
                "INSERT INTO colheita_lote (iddiario, id_quadra, id_cultura, data_colheita, quantidade_total, status) "
              + "VALUES (?,?,?,?,?,'COLHEIDO') "
              + "ON CONFLICT (iddiario) DO UPDATE SET quantidade_total=EXCLUDED.quantidade_total, atualizado_em=now()")) {
            st.setInt(1, idDiario); setIntOrNull(st, 2, idQuadra); setIntOrNull(st, 3, idCultura);
            st.setDate(4, Date.valueOf(data)); st.setBigDecimal(5, qtd);
            st.executeUpdate();
        }
    }

    /**
     * Datas em que a pessoa foi paga em regime PRODUCAO (colheita por caixa) num diário, no mês
     * informado — usado pela folha (ex. {@link Service.FolhaCalculoRuralService}) para tratar
     * esses dias como "modo alternativo" (mesmo mecanismo já usado para produção/empreita
     * avulsos): não conta falta nem hora extra CLT, porque a pessoa já foi paga pela caixa.
     */
    public List<LocalDate> listarDiasRegimeProducao(int idpessoa, String periodo) throws SQLException {
        String sql = "SELECT DISTINCT df.data_execucao FROM diario_funcionario df "
                + "JOIN diario_campo d ON d.iddiario = df.iddiario "
                + "WHERE df.idpessoa=? AND df.regime_trabalho='PRODUCAO' "
                + "AND df.data_execucao >= ? AND df.data_execucao < ? AND COALESCE(d.status,'') <> 'CANCELADA'";
        List<LocalDate> out = new ArrayList<>();
        Date[] mes = intervaloMes(periodo);
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idpessoa); st.setDate(2, mes[0]); st.setDate(3, mes[1]);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) { Date d = rs.getDate(1); if (d != null) out.add(d.toLocalDate()); }
            }
        }
        return out;
    }

    /** Soma paga em regime PRODUCAO (colheita por caixa) no mês — some ao bruto da folha (CLT). */
    public BigDecimal somarValorRegimeProducao(int idpessoa, String periodo) throws SQLException {
        String sql = "SELECT COALESCE(SUM(df.valor_regime),0) FROM diario_funcionario df "
                + "JOIN diario_campo d ON d.iddiario = df.iddiario "
                + "WHERE df.idpessoa=? AND df.regime_trabalho='PRODUCAO' "
                + "AND df.data_execucao >= ? AND df.data_execucao < ? AND COALESCE(d.status,'') <> 'CANCELADA'";
        Date[] mes = intervaloMes(periodo);
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idpessoa); st.setDate(2, mes[0]); st.setDate(3, mes[1]);
            try (ResultSet rs = st.executeQuery()) { return rs.next() ? nz(rs.getBigDecimal(1)) : BigDecimal.ZERO; }
        }
    }

    /**
     * Diários (EM_ANDAMENTO/CONCLUIDA) que têm ao menos um lançamento de mão de
     * obra desta pessoa. PLANEJADA fica de fora — agendamento não tem custo.
     */
    public List<Integer> listarDiariosComPessoa(int idpessoa) throws SQLException {
        String sql = "SELECT DISTINCT df.iddiario FROM diario_funcionario df "
                   + "JOIN diario_campo d ON d.iddiario = df.iddiario "
                   + "WHERE df.idpessoa = ? AND d.status IN ('EM_ANDAMENTO','CONCLUIDA') "
                   + "ORDER BY df.iddiario";
        List<Integer> out = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idpessoa);
            try (ResultSet rs = st.executeQuery()) { while (rs.next()) out.add(rs.getInt(1)); }
        }
        return out;
    }

    /**
     * Recalcula o custo de um diário já existente (mão de obra + máquinas +
     * insumos), sem mexer em status nem em estoque. Uso administrativo: corrigir
     * o custo de um diário CONCLUIDA depois que um valor cadastrado da pessoa
     * (salário, diária, empreitada) é ajustado retroativamente — {@link #finalizar}
     * só recalcula no momento da conclusão, então esses diários fechados ficariam
     * com o custo antigo (ex.: zero, se o cadastro estava sem valor) para sempre.
     */
    public void recalcularCustos(int idDiario) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                if (statusNumeroData(c, idDiario) == null) throw new SQLException("Diário não encontrado.");
                recalcularCustos(c, idDiario);
                c.commit();
            } catch (SQLException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    /**
     * Remove um lançamento de mão de obra já salvo (ex.: funcionário/horas errados numa execução)
     * e recalcula os custos. Diário CONCLUIDA não pode ser alterado — o custo já é um retrato
     * fechado e o estoque já foi baixado.
     *
     * <p>Cuidado com DIARISTA: {@link #recalcularCustos(Connection, int)} só repropaga o rateio da
     * diária para os OUTROS diários do mesmo dia quando sobra alguma linha desta pessoa/data NESTE
     * diário (é o loop sobre {@code carregarFuncBrutos} que alimenta a lista a ratear). Se a linha
     * removida era a ÚNICA desta pessoa/data aqui, esse loop não tem mais nada para ratear e os
     * demais diários ficariam com o rateio antigo — cada um pensando que ainda dividia a diária com
     * uma linha que não existe mais, ou seja, subestimando o próprio valor. Por isso a repropagação
     * é chamada aqui explicitamente, com os dados da linha ANTES de apagá-la.</p>
     */
    public void removerFuncionario(int idDiario, int idLinha) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                String status = statusAtual(c, idDiario);
                if (status == null) throw new IllegalArgumentException("Diário não encontrado.");
                if ("CONCLUIDA".equals(status))
                    throw new IllegalArgumentException("Diário concluído não pode ser editado.");

                String tipo = null; int idpessoa = 0; LocalDate dataExec = null;
                try (PreparedStatement st = c.prepareStatement(
                        "SELECT tipo_funcionario, idpessoa, data_execucao FROM diario_funcionario WHERE id=? AND iddiario=?")) {
                    st.setInt(1, idLinha); st.setInt(2, idDiario);
                    try (ResultSet rs = st.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Lançamento não encontrado neste diário.");
                        tipo = rs.getString(1); idpessoa = rs.getInt(2);
                        Date d = rs.getDate(3); dataExec = d != null ? d.toLocalDate() : null;
                    }
                }
                try (PreparedStatement st = c.prepareStatement("DELETE FROM diario_funcionario WHERE id=?")) {
                    st.setInt(1, idLinha); st.executeUpdate();
                }
                recalcularCustos(c, idDiario);
                if ("DIARISTA".equalsIgnoreCase(tipo) && dataExec != null) {
                    ratearDiariaNosDemaisDiarios(c, idpessoa, dataExec, idDiario);
                }
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    /** Remove uma despesa já salva (ex.: item/valor errado numa execução) e recalcula os custos. */
    public void removerDespesa(int idDiario, int idLinha) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            c.setAutoCommit(false);
            try {
                String status = statusAtual(c, idDiario);
                if (status == null) throw new IllegalArgumentException("Diário não encontrado.");
                if ("CONCLUIDA".equals(status))
                    throw new IllegalArgumentException("Diário concluído não pode ser editado.");
                int n;
                try (PreparedStatement st = c.prepareStatement("DELETE FROM diario_despesa WHERE id=? AND iddiario=?")) {
                    st.setInt(1, idLinha); st.setInt(2, idDiario); n = st.executeUpdate();
                }
                if (n == 0) throw new IllegalArgumentException("Despesa não encontrada neste diário.");
                recalcularCustos(c, idDiario);
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
        }
    }

    /**
     * Altera o status do diário respeitando as transições válidas
     * (P1-7 da auditoria de 29/08/2026).
     *
     * <h4>O que este método fazia antes</h4>
     * <p>Um {@code UPDATE} cru, sem validar nada. Isso abria dois buracos reais:</p>
     *
     * <p><b>1. Concluir sem custo e sem baixa.</b> Ir de PLANEJADA direto para
     * CONCLUIDA por aqui mantinha o custo zerado (a criação chamou
     * {@code zerarCustos}) e <b>não baixava o insumo</b>. A consolidação da
     * Safra, que soma apenas {@code status='CONCLUIDA'}, incorporava a atividade
     * valendo zero.</p>
     *
     * <p><b>2. Baixa de estoque em duplicidade.</b> Voltar de CONCLUIDA para
     * EM_ANDAMENTO reabria o diário; ao editá-lo, {@code atualizarCompleto}
     * apagava as linhas de {@code diario_insumo} — inclusive as marcadas
     * {@code baixado=true} — e, ao finalizar de novo, o estoque era baixado
     * outra vez pelas mesmas quantidades.</p>
     *
     * <h4>Regras agora</h4>
     * <ul>
     *   <li>CONCLUIDA só é atingida por {@link #finalizar(int)}, que recalcula
     *       custos e faz a baixa dentro de uma transação;</li>
     *   <li>diário CONCLUIDA não volta atrás: estornar exige decisão explícita,
     *       não um clique de mudança de status;</li>
     *   <li>demais transições continuam livres.</li>
     * </ul>
     */
    public void definirStatus(int idDiario, String status) throws SQLException {
        String novo = status == null ? "" : status.trim().toUpperCase();

        // Estas sao violacoes de REGRA DE NEGOCIO, nao falhas tecnicas: por isso
        // IllegalArgumentException, que o ControllerDiarioCampo traduz em HTTP 400
        // com a mensagem visivel. Como SQLException, caiam no catch generico e o
        // usuario recebia "Erro interno" com um codigo opaco.
        if ("CONCLUIDA".equals(novo)) {
            throw new IllegalArgumentException(
                "Para concluir a atividade use a ação Finalizar: é ela que recalcula "
              + "os custos e dá baixa nos insumos.");
        }
        if (!TRANSICOES_PERMITIDAS.containsKey(novo)) {
            throw new IllegalArgumentException("Status inválido: " + status + ".");
        }

        try (Connection c = new PostgresConnection().getConnection()) {
            String atual = statusAtual(c, idDiario);
            if (atual == null) throw new IllegalArgumentException("Diário não encontrado.");
            if (atual.equals(novo)) return;

            if ("CONCLUIDA".equals(atual)) {
                throw new IllegalArgumentException(
                    "Diário concluído não pode voltar para " + novo + ". O estoque já foi "
                  + "baixado; reabrir exigiria estorno das movimentações.");
            }
            // Diario com status legado (nulo, minusculo, valor antigo) nao pode
            // ficar travado: registra o fato e deixa passar.
            if (!STATUS_CONHECIDOS.contains(atual)) {
                Util.LogUtil.aviso(DiarioCampoDAO.class,
                        "Diário " + idDiario + " com status legado '" + atual
                      + "'; transição para " + novo + " permitida.", null);
            } else if (!TRANSICOES_PERMITIDAS.get(novo).contains(atual)) {
                throw new IllegalArgumentException(
                    "Transição de status inválida: " + atual + " para " + novo + ".");
            }

            try (PreparedStatement st = c.prepareStatement(
                    "UPDATE diario_campo SET status=? WHERE iddiario=?")) {
                st.setString(1, novo);
                st.setInt(2, idDiario);
                st.executeUpdate();
            }
        }
    }

    /** Status de origem aceitos para cada status de destino. */
    private static final Map<String, java.util.Set<String>> TRANSICOES_PERMITIDAS = Map.of(
        // CANCELADA e reversivel de proposito: cancelar por engano nao pode
        // obrigar a recriar o diario do zero, com novo numero e sem o historico
        // de execucoes. O que continua irreversivel e CONCLUIDA, porque ali o
        // estoque ja foi baixado.
        "PLANEJADA",    java.util.Set.of("EM_ANDAMENTO", "CANCELADA"),
        "EM_ANDAMENTO", java.util.Set.of("PLANEJADA", "CANCELADA"),
        "CANCELADA",    java.util.Set.of("PLANEJADA", "EM_ANDAMENTO")
    );

    private static final java.util.Set<String> STATUS_CONHECIDOS =
        java.util.Set.of("PLANEJADA", "EM_ANDAMENTO", "CONCLUIDA", "CANCELADA");

    /* ===================== CONSULTAS ===================== */

    public DiarioCampo buscarPorId(int id) throws SQLException {
        String sql = "SELECT d.*, ar.propriedadeareaproducao AS area_nome, q.nome_quadra AS quadra_nome, "
                + "al.nomeproduto AS cultura_nome, p.nomepessoa AS resp_nome, t.nome AS tipo_nome, sf.nome AS safra_nome "
                + "FROM diario_campo d "
                + "LEFT JOIN areaproducao ar ON ar.idareaproducao=d.id_area "
                + "LEFT JOIN quadra q ON q.idquadra=d.id_quadra "
                + "LEFT JOIN alimento al ON al.idproduto=d.id_cultura "
                + "LEFT JOIN pessoa p ON p.idpessoa=d.id_responsavel "
                + "LEFT JOIN diario_tipo_atividade t ON t.idtipo=d.id_tipo_atividade "
                + "LEFT JOIN safra sf ON sf.idsafra=d.id_safra WHERE d.iddiario=?";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, id);
            ResultSet rs = st.executeQuery();
            if (!rs.next()) return null;
            DiarioCampo d = mapCabecalho(rs);
            d.setFuncionarios(listarFuncionarios(c, id));
            d.setMaquinas(listarMaquinas(c, id));
            d.setInsumos(listarInsumos(c, id));
            d.setDespesas(listarDespesas(c, id));
            return d;
        }
    }

    public List<DiarioCampo> listar(Integer idArea, Integer idQuadra, Integer idCultura,
                                    Integer idTipo, String status, String de, String ate) throws SQLException {
        StringBuilder sql = new StringBuilder(
            "SELECT d.*, ar.propriedadeareaproducao AS area_nome, q.nome_quadra AS quadra_nome, "
          + "al.nomeproduto AS cultura_nome, p.nomepessoa AS resp_nome, t.nome AS tipo_nome, sf.nome AS safra_nome "
          + "FROM diario_campo d "
          + "LEFT JOIN areaproducao ar ON ar.idareaproducao=d.id_area "
          + "LEFT JOIN quadra q ON q.idquadra=d.id_quadra "
          + "LEFT JOIN alimento al ON al.idproduto=d.id_cultura "
          + "LEFT JOIN pessoa p ON p.idpessoa=d.id_responsavel "
          + "LEFT JOIN diario_tipo_atividade t ON t.idtipo=d.id_tipo_atividade "
          + "LEFT JOIN safra sf ON sf.idsafra=d.id_safra WHERE 1=1");
        List<Object> ps = new ArrayList<>();
        if (idArea != null)   { sql.append(" AND d.id_area=?"); ps.add(idArea); }
        if (idQuadra != null) { sql.append(" AND d.id_quadra=?"); ps.add(idQuadra); }
        if (idCultura != null){ sql.append(" AND d.id_cultura=?"); ps.add(idCultura); }
        if (idTipo != null)   { sql.append(" AND d.id_tipo_atividade=?"); ps.add(idTipo); }
        if (status != null && !status.isBlank()) { sql.append(" AND d.status=?"); ps.add(status); }
        if (de != null && !de.isBlank())   { sql.append(" AND d.data>=?"); ps.add(Date.valueOf(de)); }
        if (ate != null && !ate.isBlank()) { sql.append(" AND d.data<=?"); ps.add(Date.valueOf(ate)); }
        sql.append(" ORDER BY d.data DESC, d.iddiario DESC");
        List<DiarioCampo> lista = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql.toString())) {
            for (int k = 0; k < ps.size(); k++) st.setObject(k + 1, ps.get(k));
            ResultSet rs = st.executeQuery();
            while (rs.next()) lista.add(mapCabecalho(rs));
        }
        return lista;
    }

    public List<Map<String, Object>> relatorioCusto(String dimensao, String de, String ate) throws SQLException {
        String grupo, join;
        switch (dimensao == null ? "" : dimensao.toLowerCase()) {
            case "cultura":     grupo = "al.nomeproduto"; join = "LEFT JOIN alimento al ON al.idproduto=d.id_cultura"; break;
            case "atividade":   grupo = "t.nome"; join = "LEFT JOIN diario_tipo_atividade t ON t.idtipo=d.id_tipo_atividade"; break;
            case "area":        grupo = "ar.propriedadeareaproducao"; join = "LEFT JOIN areaproducao ar ON ar.idareaproducao=d.id_area"; break;
            case "responsavel": grupo = "p.nomepessoa"; join = "LEFT JOIN pessoa p ON p.idpessoa=d.id_responsavel"; break;
            default:            grupo = "q.nome_quadra"; join = "LEFT JOIN quadra q ON q.idquadra=d.id_quadra"; break;
        }
        StringBuilder sql = new StringBuilder("SELECT COALESCE(" + grupo + ",'—') AS rotulo, COUNT(*) AS qtd_atividades, "
                + "COALESCE(SUM(d.custo_total),0) AS custo_total, COALESCE(SUM(d.custo_mao_obra),0) AS custo_mao_obra, "
                + "COALESCE(SUM(d.custo_insumos),0) AS custo_insumos, COALESCE(SUM(d.custo_maquinas),0) AS custo_maquinas, "
                + "COALESCE(SUM(d.custo_despesas),0) AS custo_despesas "
                + "FROM diario_campo d " + join + " WHERE d.status='CONCLUIDA'");
        List<Object> ps = new ArrayList<>();
        if (de != null && !de.isBlank())  { sql.append(" AND d.data>=?"); ps.add(Date.valueOf(de)); }
        if (ate != null && !ate.isBlank()){ sql.append(" AND d.data<=?"); ps.add(Date.valueOf(ate)); }
        sql.append(" GROUP BY ").append(grupo).append(" ORDER BY custo_total DESC");
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql.toString())) {
            for (int k = 0; k < ps.size(); k++) st.setObject(k + 1, ps.get(k));
            ResultSet rs = st.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("rotulo", rs.getString("rotulo")); m.put("qtdAtividades", rs.getInt("qtd_atividades"));
                m.put("custoTotal", rs.getBigDecimal("custo_total")); m.put("custoMaoObra", rs.getBigDecimal("custo_mao_obra"));
                m.put("custoInsumos", rs.getBigDecimal("custo_insumos")); m.put("custoMaquinas", rs.getBigDecimal("custo_maquinas"));
                m.put("custoDespesas", rs.getBigDecimal("custo_despesas"));
                out.add(m);
            }
        }
        return out;
    }

    /** Funcionários com custo de referência (CLT=custo/hora, Diarista=valor/dia) p/ os selects e preview. */
    public List<Map<String, Object>> listarFuncionariosDisponiveis() throws SQLException {
        return listarFuncionariosDisponiveis(null);
    }

    /**
     * Lista funcionários para os selects do diário. Quando {@code data} é informada,
     * retorna apenas os que possuem vínculo ATIVO nessa data (admitido até a data e
     * não desligado até ela) — ou seja, quem estava presente/vinculado no dia do lançamento.
     */
    public List<Map<String, Object>> listarFuncionariosDisponiveis(LocalDate data) throws SQLException {
        // Vínculo usado para salário/custo e para o filtro por data (quando houver).
        String joinVinc = (data != null)
                ? "LEFT JOIN vinculo_empregaticio v ON v.idpessoa=f.idpessoa "
                  + "AND v.data_admissao <= ? AND (v.data_desligamento IS NULL OR v.data_desligamento >= ?) "
                : "LEFT JOIN vinculo_empregaticio v ON v.idpessoa=f.idpessoa AND v.data_desligamento IS NULL ";
        // Funcionário de Produção (Colhedor/Embalador) vem como tipo PRODUCAO + cargo: é pago só por
        // caixa (custo_ref = valorporunidade, sugerido como preço/caixa). Quem pode ser lançado em
        // cada atividade (Colhedor na Colheita, Embalador no Processamento) é decidido no front e
        // validado no Controller (validarRegimeCaixa) — aqui a lista é a mesma para todas.
        String sql = "SELECT f.idpessoa, pe.nomepessoa, "
                + "CASE WHEN c.idpessoa IS NOT NULL THEN 'CLT' WHEN di.idpessoa IS NOT NULL THEN 'DIARISTA' "
                + "     WHEN e.idpessoa IS NOT NULL THEN 'EMPREITA' WHEN fp.idpessoa IS NOT NULL THEN 'PRODUCAO' ELSE 'OUTRO' END AS tipo, "
                + "CASE WHEN fp.idpessoa IS NOT NULL THEN COALESCE(NULLIF(btrim(v.cargo),''), f.cargofuncionario) END AS cargo_producao, "
                // P1-11: era "* 22.0" fixo. O divisor passa a ser o numero real de
                // dias uteis do mes de referencia, calculado em Java e passado como
                // parametro — mesma fonte usada por custoHoraCLT.
                + "CASE WHEN c.idpessoa IS NOT NULL THEN round(COALESCE(v.salario_mensal, c.salariomensal, 0) / "
                + "        (GREATEST(COALESCE(v.carga_horaria_diaria, c.cargahorariadiaria, 8),1) * CAST(? AS numeric)), 2) "
                + "     WHEN di.idpessoa IS NOT NULL THEN COALESCE(di.valorpordia, 0) "
                + "     WHEN e.idpessoa IS NOT NULL THEN COALESCE(e.valorfixoacordado, 0) "
                + "     WHEN fp.idpessoa IS NOT NULL THEN COALESCE(fp.valorporunidade, 0) ELSE 0 END AS custo_ref, "
                // Valor da hora extra do CLT (usada quando horas > 8 na atividade): o
                // valor cadastrado manualmente, se houver, senão 1,5x a hora normal —
                // mesma regra de Controller.ControllerCLT#valorHoraExtraEfetivo.
                + "CASE WHEN c.idpessoa IS NOT NULL THEN "
                + "     CASE WHEN COALESCE(v.valor_hora_extra, c.valorhoraextra, 0) > 0 "
                + "          THEN COALESCE(v.valor_hora_extra, c.valorhoraextra) "
                + "          ELSE round(COALESCE(v.salario_mensal, c.salariomensal, 0) / "
                + "               (GREATEST(COALESCE(v.carga_horaria_diaria, c.cargahorariadiaria, 8),1) * CAST(? AS numeric)) * 1.5, 2) "
                + "     END ELSE 0 END AS custo_ref_extra "
                + "FROM funcionario f JOIN pessoa pe ON pe.idpessoa=f.idpessoa "
                + "LEFT JOIN funcionarioclt c ON c.idpessoa=f.idpessoa "
                + "LEFT JOIN funcionariodiarista di ON di.idpessoa=f.idpessoa "
                + "LEFT JOIN funcionarioempreita e ON e.idpessoa=f.idpessoa "
                + "LEFT JOIN funcionarioproducao fp ON fp.idpessoa=f.idpessoa "
                + joinVinc
                // CLT depende do vínculo ativo na data (salário/carga horária vêm dele); diarista/empreita
                // não dependem de vínculo — só precisam estar ativos (situacaopessoa), senão sumiam da
                // lista quando nunca tiveram um registro em vinculo_empregaticio.
                + (data != null ? "WHERE ((c.idpessoa IS NOT NULL AND v.id_vinculo IS NOT NULL) "
                        + "OR (c.idpessoa IS NULL AND f.situacaopessoa = true)) "
                        // 04/11: CLT e diarista só com presença no Ponto Eletrônico na data e sem falta
                        // lançada no dia (leitura de ponto_eletronico/falta_funcionario). Empreita e
                        // Produção seguem sem essa exigência.
                        + "AND ((c.idpessoa IS NULL AND di.idpessoa IS NULL) OR (" + SQL_PRESENCA_PONTO + ")) " : "")
                + "ORDER BY pe.nomepessoa";
        List<Map<String, Object>> out = new ArrayList<>();
        // Os dois "?" dos dias uteis aparecem na lista do SELECT (custo_ref e
        // custo_ref_extra), antes dos parametros do JOIN — a ordem dos indices
        // segue a posicao no texto do SQL.
        int diasUteis = Service.ParametrosFolhaService.diasUteisDoMesDe(data);
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setBigDecimal(1, BigDecimal.valueOf(Math.max(diasUteis, 1)));
            st.setBigDecimal(2, BigDecimal.valueOf(Math.max(diasUteis, 1)));
            if (data != null) {
                st.setDate(3, Date.valueOf(data)); st.setDate(4, Date.valueOf(data));
                st.setDate(5, Date.valueOf(data)); st.setDate(6, Date.valueOf(data));
            }
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("idPessoa", rs.getInt("idpessoa")); m.put("nome", rs.getString("nomepessoa"));
                    m.put("tipo", rs.getString("tipo")); m.put("custoRef", rs.getBigDecimal("custo_ref"));
                    m.put("custoRefExtra", rs.getBigDecimal("custo_ref_extra"));
                    m.put("cargo", rs.getString("cargo_producao"));
                    out.add(m);
                }
            }
        }
        return out;
    }

    /** Catálogo de Despesas/Custos p/ o select de lançamento (nome, classificação, valor de referência). */
    public List<Map<String, Object>> listarDespesasDisponiveis() throws SQLException {
        String sql = "SELECT iddespesascusto, despesascusto, classificacao, valordespesascustos "
                   + "FROM despesascusto ORDER BY despesascusto";
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql);
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("idDespesaCusto", rs.getInt("iddespesascusto"));
                m.put("nome", rs.getString("despesascusto"));
                m.put("classificacao", rs.getString("classificacao"));
                m.put("valorRef", rs.getBigDecimal("valordespesascustos"));
                out.add(m);
            }
        }
        return out;
    }

    /**
     * Presença no Ponto Eletrônico de {@code f.idpessoa} na data (2 parâmetros: data, data): marcação
     * em ponto_eletronico (CLT com horários; diarista = linha sem horários, ControllerDiarista#marcarpresenca)
     * que não seja folga compensatória, e nenhuma falta lançada no dia (justificada ou não). Só leitura.
     */
    private static final String SQL_PRESENCA_PONTO =
            "EXISTS (SELECT 1 FROM ponto_eletronico pt WHERE pt.idpessoa=f.idpessoa AND pt.dataregistro=? "
          + "AND pt.folga_compensatoria=false) "
          + "AND NOT EXISTS (SELECT 1 FROM falta_funcionario ff WHERE ff.idpessoa=f.idpessoa AND ff.datafalta=?)";

    /**
     * CLT/diaristas entre {@code idsPessoa} SEM presença no ponto na data (ou com falta no dia), com o
     * nome — usado pelo Controller para recusar o lançamento. Empreita/Produção nunca aparecem.
     */
    public Map<Integer, String> semPresencaNoPonto(java.util.Collection<Integer> idsPessoa, LocalDate data) throws SQLException {
        Map<Integer, String> out = new LinkedHashMap<>();
        if (idsPessoa == null || idsPessoa.isEmpty() || data == null) return out;
        String sql = "SELECT f.idpessoa, pe.nomepessoa FROM funcionario f JOIN pessoa pe ON pe.idpessoa=f.idpessoa "
                + "LEFT JOIN funcionarioclt c ON c.idpessoa=f.idpessoa "
                + "LEFT JOIN funcionariodiarista di ON di.idpessoa=f.idpessoa "
                + "WHERE f.idpessoa = ANY (?) AND (c.idpessoa IS NOT NULL OR di.idpessoa IS NOT NULL) "
                + "AND NOT (" + SQL_PRESENCA_PONTO + ") ORDER BY pe.nomepessoa";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setArray(1, c.createArrayOf("integer", idsPessoa.toArray()));
            st.setDate(2, Date.valueOf(data)); st.setDate(3, Date.valueOf(data));
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) out.put(rs.getInt(1), rs.getString(2));
            }
        }
        return out;
    }

    /** Nome das pessoas (para mensagens de validação). */
    public Map<Integer, String> nomesPessoas(java.util.Collection<Integer> idsPessoa) throws SQLException {
        Map<Integer, String> out = new java.util.HashMap<>();
        if (idsPessoa == null || idsPessoa.isEmpty()) return out;
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement("SELECT idpessoa, nomepessoa FROM pessoa WHERE idpessoa = ANY (?)")) {
            st.setArray(1, c.createArrayOf("integer", idsPessoa.toArray()));
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) out.put(rs.getInt(1), rs.getString(2));
            }
        }
        return out;
    }

    /**
     * Linhas de mão de obra já gravadas no diário numa data (só idPessoa, regime e função) — o
     * Controller junta com as novas para recusar a mesma pessoa duas vezes no mesmo dia.
     */
    public List<DiarioFuncionario> funcionariosNaData(int idDiario, LocalDate data) throws SQLException {
        List<DiarioFuncionario> out = new ArrayList<>();
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement("SELECT idpessoa, regime_trabalho, funcao_exercida "
                     + "FROM diario_funcionario WHERE iddiario=? AND data_execucao=?")) {
            st.setInt(1, idDiario); st.setDate(2, Date.valueOf(data));
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    DiarioFuncionario f = new DiarioFuncionario();
                    f.setIdPessoa(rs.getInt(1)); f.setRegimeTrabalho(rs.getString(2)); f.setFuncaoExercida(rs.getString(3));
                    out.add(f);
                }
            }
        }
        return out;
    }

    /**
     * Cargo (Colhedor/Embalador) dos funcionários de Produção entre {@code idsPessoa} — quem não é
     * de Produção não aparece no mapa. Usado pelo Controller para validar quem pode ser lançado na
     * Colheita (sem Embalador) e no Processamento (sem Colhedor). Cargo do vínculo ativo, senão o
     * do cadastro do funcionário.
     */
    public Map<Integer, String> cargosProducao(java.util.Collection<Integer> idsPessoa) throws SQLException {
        Map<Integer, String> out = new java.util.HashMap<>();
        if (idsPessoa == null || idsPessoa.isEmpty()) return out;
        String sql = "SELECT fp.idpessoa, COALESCE((SELECT NULLIF(btrim(v.cargo),'') FROM vinculo_empregaticio v "
                + "  WHERE v.idpessoa=fp.idpessoa AND v.data_desligamento IS NULL ORDER BY v.id_vinculo DESC LIMIT 1), "
                + "  fp.cargofuncionario, '') FROM funcionarioproducao fp WHERE fp.idpessoa = ANY (?)";
        try (Connection c = new PostgresConnection().getConnection();
             PreparedStatement st = c.prepareStatement(sql)) {
            st.setArray(1, c.createArrayOf("integer", idsPessoa.toArray()));
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) out.put(rs.getInt(1), rs.getString(2));
            }
        }
        return out;
    }

    /* ===================== helpers de custo ===================== */

    private String resolverTipo(Connection c, int idpessoa) throws SQLException {
        String sql = "SELECT CASE WHEN c.idpessoa IS NOT NULL THEN 'CLT' WHEN di.idpessoa IS NOT NULL THEN 'DIARISTA' "
                + "WHEN e.idpessoa IS NOT NULL THEN 'EMPREITA' WHEN fp.idpessoa IS NOT NULL THEN 'PRODUCAO' ELSE 'OUTRO' END FROM funcionario f "
                + "LEFT JOIN funcionarioclt c ON c.idpessoa=f.idpessoa LEFT JOIN funcionariodiarista di ON di.idpessoa=f.idpessoa "
                + "LEFT JOIN funcionarioempreita e ON e.idpessoa=f.idpessoa LEFT JOIN funcionarioproducao fp ON fp.idpessoa=f.idpessoa "
                + "WHERE f.idpessoa=?";
        try (PreparedStatement st = c.prepareStatement(sql)) {
            st.setInt(1, idpessoa); ResultSet rs = st.executeQuery();
            return rs.next() ? rs.getString(1) : "OUTRO";
        }
    }

    /**
     * Custo da hora de um CLT para efeito de custeio da atividade.
     *
     * <p>P1-11: dividia por uma constante fixa de 22 dias úteis, enquanto a
     * folha usava os dias úteis reais do mês. A hora do mesmo funcionário
     * custava um valor aqui e outro na folha — em fevereiro, 10% de diferença.
     * O divisor agora vem de {@link Service.ParametrosFolhaService}, que conta
     * os dias úteis do mês <b>da atividade</b>, feriados descontados.</p>
     */
    private BigDecimal custoHoraCLT(Connection c, int idpessoa, LocalDate dataExec) throws SQLException {
        BigDecimal[] termos = termosCLT(c, idpessoa);
        BigDecimal salario = termos[0]; int carga = termos[1].intValue();
        if (salario.signum() == 0) return BigDecimal.ZERO;
        return Service.ParametrosFolhaService.custoHoraProdutiva(
                salario, carga, java.time.YearMonth.from(dataExec != null ? dataExec : LocalDate.now()));
    }

    /**
     * Valor da hora extra de um CLT (parcela acima de 8h/dia na atividade): o
     * valor cadastrado manualmente no vínculo/funcionarioclt, se houver; senão
     * salário/(jornada×dias úteis do mês) × 1,5 — mesma regra e mesma base (sem
     * arredondar a hora normal antes de multiplicar) de
     * ControllerCLT#valorHoraExtraEfetivo, para o custeio da atividade bater
     * com o valor mostrado no perfil do CLT.
     */
    private BigDecimal custoHoraExtraCLT(Connection c, int idpessoa, LocalDate dataExec) throws SQLException {
        BigDecimal[] termos = termosCLT(c, idpessoa);
        BigDecimal salario = termos[0], manual = termos[2]; int carga = termos[1].intValue();
        if (manual.signum() > 0) return manual;
        if (salario.signum() == 0) return BigDecimal.ZERO;
        int diasUteis = Service.ParametrosFolhaService.diasUteisDoMesDe(dataExec);
        BigDecimal horasMes = BigDecimal.valueOf((long) carga * Math.max(diasUteis, 1));
        return salario.divide(horasMes, 4, RoundingMode.HALF_UP)
                .multiply(new BigDecimal("1.5")).setScale(2, RoundingMode.HALF_UP);
    }

    /** [salário mensal, carga horária diária, valor hora extra manual] do vínculo ativo, com fallback em funcionarioclt. */
    private BigDecimal[] termosCLT(Connection c, int idpessoa) throws SQLException {
        BigDecimal salario = BigDecimal.ZERO, manual = BigDecimal.ZERO; int carga = 8;
        // P1-8: era buscarAtivo(idpessoa), que abria OUTRA conexão dentro
        // desta transação — uma por funcionário da atividade — e lia fora
        // dela. Agora reaproveita a conexão corrente.
        // Bug 28 (E2E 09/12): havia catch (SQLException ignore). Engolir aqui deixava a
        // transação do PostgreSQL abortada e o custo calculado com salário zero; agora propaga.
        Vinculo v = vinculoDAO.buscarAtivo(c, idpessoa);
        if (v != null) {
            salario = nz(v.getSalarioMensal()); manual = nz(v.getValorHoraExtra());
            carga = v.getCargaHorariaDiaria() > 0 ? v.getCargaHorariaDiaria() : 8;
        }
        if (salario.signum() == 0) {
            try (PreparedStatement st = c.prepareStatement(
                    "SELECT salariomensal, cargahorariadiaria, valorhoraextra FROM funcionarioclt WHERE idpessoa=?")) {
                st.setInt(1, idpessoa); ResultSet rs = st.executeQuery();
                if (rs.next()) {
                    salario = nz(rs.getBigDecimal(1)); int cg = rs.getInt(2); if (cg > 0) carga = cg;
                    if (manual.signum() == 0) manual = nz(rs.getBigDecimal(3));
                }
            }
        }
        return new BigDecimal[]{ salario, BigDecimal.valueOf(carga), manual };
    }

    private BigDecimal valorDiaria(Connection c, int idpessoa) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT valorpordia FROM funcionariodiarista WHERE idpessoa=?")) {
            st.setInt(1, idpessoa); ResultSet rs = st.executeQuery();
            return rs.next() ? nz(rs.getBigDecimal(1)) : BigDecimal.ZERO;
        }
    }

    private BigDecimal valorFixoEmpreita(Connection c, int idpessoa) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT valorfixoacordado FROM funcionarioempreita WHERE idpessoa=?")) {
            st.setInt(1, idpessoa); ResultSet rs = st.executeQuery();
            return rs.next() ? nz(rs.getBigDecimal(1)) : BigDecimal.ZERO;
        }
    }

    private BigDecimal precoInsumo(Connection c, int idInsumo) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT preco_medio FROM insumo WHERE idinsumo=?")) {
            st.setInt(1, idInsumo); ResultSet rs = st.executeQuery();
            return rs.next() ? nz(rs.getBigDecimal(1)) : BigDecimal.ZERO;
        }
    }

    private String unidadeInsumo(Connection c, int idInsumo) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT unidade FROM insumo WHERE idinsumo=?")) {
            st.setInt(1, idInsumo); ResultSet rs = st.executeQuery();
            return rs.next() ? rs.getString(1) : null;
        }
    }

    /** [tipo, custo_hora, custo_km] da máquina, ou null. */
    private String[] maquinaTipoCustos(Connection c, int idMaquina) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT tipo, custo_hora, custo_km FROM maquina WHERE idmaquina=?")) {
            st.setInt(1, idMaquina); ResultSet rs = st.executeQuery();
            if (rs.next()) return new String[]{ rs.getString(1), nz(rs.getBigDecimal(2)).toPlainString(), nz(rs.getBigDecimal(3)).toPlainString() };
        }
        return null;
    }

    /** A baixa deste insumo neste diário já foi efetivada? (P1-7) */
    private boolean insumoJaBaixado(Connection c, int idDiario, int idInsumo) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(
                "SELECT 1 FROM diario_insumo WHERE iddiario=? AND id_insumo=? AND baixado=true LIMIT 1")) {
            st.setInt(1, idDiario); st.setInt(2, idInsumo);
            try (ResultSet rs = st.executeQuery()) {
                return rs.next();
            }
        }
    }

    private String statusAtual(Connection c, int idDiario) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT status FROM diario_campo WHERE iddiario=?")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            return rs.next() ? rs.getString(1) : null;
        }
    }
    private String[] statusNumeroData(Connection c, int idDiario) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT status, numero_diario, data FROM diario_campo WHERE iddiario=?")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            if (!rs.next()) return null;
            Date dt = rs.getDate("data");
            return new String[]{ rs.getString("status"), rs.getString("numero_diario"), dt != null ? dt.toLocalDate().toString() : null };
        }
    }

    private List<Object[]> carregarFuncBrutos(Connection c, int idDiario) throws SQLException {
        List<Object[]> l = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement(
                "SELECT id, tipo_funcionario, horas_trabalhadas, custo_hora, valor_contratado, "
              + "idpessoa, data_execucao, regime_trabalho, valor_regime FROM diario_funcionario WHERE iddiario=?")) {
            st.setInt(1, idDiario);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) l.add(new Object[]{
                    rs.getInt(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                    rs.getBigDecimal(5), rs.getInt(6),
                    rs.getDate(7) != null ? rs.getDate(7).toLocalDate() : null,
                    rs.getString(8), rs.getBigDecimal(9) });
            }
        }
        return l;
    }
    private List<Object[]> carregarMaqBrutos(Connection c, int idDiario) throws SQLException {
        List<Object[]> l = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("SELECT id, id_maquina, horas_trabalhadas, km, valor_hora FROM diario_maquina WHERE iddiario=?")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            while (rs.next()) l.add(new Object[]{ rs.getInt(1), (Integer) rs.getObject(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5) });
        }
        return l;
    }
    private List<Object[]> carregarInsBrutos(Connection c, int idDiario) throws SQLException {
        List<Object[]> l = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("SELECT id, id_insumo, quantidade, baixado, custo_unitario FROM diario_insumo WHERE iddiario=?")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            while (rs.next()) l.add(new Object[]{ rs.getInt(1), rs.getInt(2), rs.getBigDecimal(3), rs.getBoolean(4), rs.getBigDecimal(5) });
        }
        return l;
    }

    /* ===================== mapeamento de filhas ===================== */

    private List<DiarioFuncionario> listarFuncionarios(Connection c, int idDiario) throws SQLException {
        List<DiarioFuncionario> l = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("SELECT df.*, pe.nomepessoa FROM diario_funcionario df "
                + "LEFT JOIN pessoa pe ON pe.idpessoa=df.idpessoa WHERE df.iddiario=? ORDER BY df.id")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            while (rs.next()) {
                DiarioFuncionario f = new DiarioFuncionario();
                f.setId(rs.getInt("id")); f.setIdDiario(idDiario); f.setIdPessoa(rs.getInt("idpessoa"));
                f.setNomePessoa(rs.getString("nomepessoa")); f.setTipoFuncionario(rs.getString("tipo_funcionario"));
                f.setFuncaoExercida(rs.getString("funcao_exercida")); f.setHorasTrabalhadas(rs.getBigDecimal("horas_trabalhadas"));
                f.setCustoHora(rs.getBigDecimal("custo_hora")); f.setValorContratado(rs.getBigDecimal("valor_contratado"));
                f.setCusto(rs.getBigDecimal("custo"));
                Date de = rs.getDate("data_execucao"); f.setDataExecucao(de != null ? de.toLocalDate() : null);
                f.setRegimeTrabalho(rs.getString("regime_trabalho"));
                f.setQuantidadeCaixas(rs.getBigDecimal("quantidade_caixas"));
                f.setPrecoPorCaixa(rs.getBigDecimal("preco_por_caixa"));
                f.setValorRegime(rs.getBigDecimal("valor_regime"));
                l.add(f);
            }
        }
        return l;
    }
    private List<DiarioMaquina> listarMaquinas(Connection c, int idDiario) throws SQLException {
        List<DiarioMaquina> l = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("SELECT * FROM diario_maquina WHERE iddiario=? ORDER BY id")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            while (rs.next()) {
                DiarioMaquina m = new DiarioMaquina();
                m.setId(rs.getInt("id")); m.setIdDiario(idDiario); m.setIdMaquina((Integer) rs.getObject("id_maquina"));
                m.setCategoria(rs.getString("categoria")); m.setNome(rs.getString("nome"));
                m.setHorimetroInicial(rs.getBigDecimal("horimetro_inicial")); m.setHorimetroFinal(rs.getBigDecimal("horimetro_final"));
                m.setHorasTrabalhadas(rs.getBigDecimal("horas_trabalhadas")); m.setKm(rs.getBigDecimal("km"));
                m.setValorHora(rs.getBigDecimal("valor_hora")); m.setCusto(rs.getBigDecimal("custo")); l.add(m);
            }
        }
        return l;
    }
    private List<DiarioInsumo> listarInsumos(Connection c, int idDiario) throws SQLException {
        List<DiarioInsumo> l = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("SELECT di.*, i.nome AS insumo_nome FROM diario_insumo di "
                + "LEFT JOIN insumo i ON i.idinsumo=di.id_insumo WHERE di.iddiario=? ORDER BY di.id")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            while (rs.next()) {
                DiarioInsumo i = new DiarioInsumo();
                i.setId(rs.getInt("id")); i.setIdDiario(idDiario); i.setIdInsumo(rs.getInt("id_insumo"));
                i.setInsumoNome(rs.getString("insumo_nome")); i.setQuantidade(rs.getBigDecimal("quantidade"));
                i.setUnidade(rs.getString("unidade"));
                i.setDosePorUnidade(rs.getBigDecimal("dose_por_unidade"));
                i.setDoseTotalAplicada(rs.getBigDecimal("dose_total_aplicada"));
                i.setQuantidadeDireta(rs.getBigDecimal("quantidade_direta"));
                i.setFormaAplicacao(rs.getString("forma_aplicacao"));
                i.setPesoSacoKg(rs.getBigDecimal("peso_saco_kg"));
                i.setQtdInformada(rs.getBigDecimal("qtd_informada"));
                i.setPlantasAplicadas((Integer) rs.getObject("plantas_aplicadas"));
                i.setQuantidadePorPlantaKg(rs.getBigDecimal("quantidade_por_planta_kg"));
                i.setCustoUnitario(rs.getBigDecimal("custo_unitario")); i.setCusto(rs.getBigDecimal("custo"));
                i.setBaixado(rs.getBoolean("baixado")); l.add(i);
            }
        }
        return l;
    }

    private List<DiarioDespesa> listarDespesas(Connection c, int idDiario) throws SQLException {
        List<DiarioDespesa> l = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("SELECT dd.*, dc.classificacao FROM diario_despesa dd "
                + "LEFT JOIN despesascusto dc ON dc.iddespesascusto=dd.iddespesascusto "
                + "WHERE dd.iddiario=? ORDER BY dd.data_execucao, dd.id")) {
            st.setInt(1, idDiario); ResultSet rs = st.executeQuery();
            while (rs.next()) {
                DiarioDespesa d = new DiarioDespesa();
                d.setId(rs.getInt("id")); d.setIdDiario(idDiario); d.setIdDespesaCusto(rs.getInt("iddespesascusto"));
                d.setDescricao(rs.getString("descricao")); d.setClassificacao(rs.getString("classificacao"));
                d.setQuantidade(rs.getBigDecimal("quantidade")); d.setValorUnitario(rs.getBigDecimal("valor_unitario"));
                d.setValor(rs.getBigDecimal("valor"));
                Date de = rs.getDate("data_execucao"); d.setDataExecucao(de != null ? de.toLocalDate() : null);
                l.add(d);
            }
        }
        return l;
    }

    private DiarioCampo mapCabecalho(ResultSet rs) throws SQLException {
        DiarioCampo d = new DiarioCampo();
        d.setIdDiario(rs.getInt("iddiario")); d.setNumeroDiario(rs.getString("numero_diario"));
        Date data = rs.getDate("data"); d.setData(data != null ? data.toLocalDate() : null);
        d.setIdArea((Integer) rs.getObject("id_area")); d.setAreaNome(rs.getString("area_nome"));
        d.setIdQuadra((Integer) rs.getObject("id_quadra")); d.setQuadraNome(rs.getString("quadra_nome"));
        d.setIdCultura((Integer) rs.getObject("id_cultura")); d.setCulturaNome(rs.getString("cultura_nome"));
        d.setIdResponsavel((Integer) rs.getObject("id_responsavel")); d.setResponsavelNome(rs.getString("resp_nome"));
        d.setIdTipoAtividade(rs.getInt("id_tipo_atividade")); d.setTipoAtividadeNome(rs.getString("tipo_nome"));
        d.setIdSafra((Integer) rs.getObject("id_safra")); d.setSafraNome(rs.getString("safra_nome"));
        d.setDescricao(rs.getString("descricao")); d.setStatus(rs.getString("status"));
        Date dp = rs.getDate("data_prevista"); d.setDataPrevista(dp != null ? dp.toLocalDate() : null);
        Date dr = rs.getDate("data_realizada"); d.setDataRealizada(dr != null ? dr.toLocalDate() : null);
        Time hi = rs.getTime("hora_inicio"); d.setHoraInicio(hi != null ? hi.toLocalTime() : null);
        Time hf = rs.getTime("hora_fim"); d.setHoraFim(hf != null ? hf.toLocalTime() : null);
        d.setObservacoes(rs.getString("observacoes"));
        d.setCustoMaoObra(rs.getBigDecimal("custo_mao_obra")); d.setCustoInsumos(rs.getBigDecimal("custo_insumos"));
        d.setCustoMaquinas(rs.getBigDecimal("custo_maquinas")); d.setCustoDespesas(rs.getBigDecimal("custo_despesas"));
        d.setCustoTotal(rs.getBigDecimal("custo_total"));
        return d;
    }

    /* ===================== util JDBC ===================== */
    private static BigDecimal nz(BigDecimal v) { return v != null ? v : BigDecimal.ZERO; }
    private static void setIntOrNull(PreparedStatement st, int i, Integer v) throws SQLException {
        if (v != null) st.setInt(i, v); else st.setNull(i, Types.INTEGER);
    }
    private static void setDateOrNull(PreparedStatement st, int i, LocalDate d) throws SQLException {
        if (d != null) st.setDate(i, Date.valueOf(d)); else st.setNull(i, Types.DATE);
    }
    private static void setTimeOrNull(PreparedStatement st, int i, java.time.LocalTime t) throws SQLException {
        if (t != null) st.setTime(i, Time.valueOf(t)); else st.setNull(i, Types.TIME);
    }
    private static void setBigDecimalOrNull(PreparedStatement st, int i, BigDecimal v) throws SQLException {
        if (v != null) st.setBigDecimal(i, v); else st.setNull(i, Types.NUMERIC);
    }
}
