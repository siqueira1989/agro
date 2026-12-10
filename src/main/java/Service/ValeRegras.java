package Service;

import Model.Dao.ValeFuncionarioDAO;
import Model.Model.ValeFuncionario;
import Model.Model.ValeFuncionario.StatusVale;
import Model.Model.ValeFuncionario.TipoVale;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Regras de vale comuns aos perfis CLT, Diarista, Empreita e Produção e ao Ponto
 * Eletrônico (bug 9 do teste E2E de 09/12/2026).
 *
 * <ul>
 *   <li>{@code tipovale} só da lista fechada {@link TipoVale} (ausente = OUTROS);</li>
 *   <li>o vale só é lançado para pessoa que existe e é do tipo do perfil que lança;</li>
 *   <li>excluir/baixar só vale de funcionário do tipo do perfil;</li>
 *   <li>vale DESCONTADO (já abatido num fechamento) não é excluído.</li>
 * </ul>
 * Cada violação vira {@link Recusa} com o status HTTP e a mensagem para a tela.
 */
public final class ValeRegras {

    /** Recusa de regra de negócio: o controller responde {@code status} com {@code getMessage()}. */
    public static final class Recusa extends Exception {
        private static final long serialVersionUID = 1L;
        public final int status;
        public Recusa(int status, String msg) { super(msg); this.status = status; }
    }

    private static final String TIPOS_ACEITOS = Arrays.stream(TipoVale.values())
            .map(Enum::name).collect(Collectors.joining(", "));

    private ValeRegras() { }

    /** Tipo do vale pela lista fechada; nulo/vazio = OUTROS; fora da lista = 400. */
    public static TipoVale tipo(String tipovale) throws Recusa {
        if (tipovale == null || tipovale.isBlank()) return TipoVale.OUTROS;
        try {
            return TipoVale.valueOf(tipovale.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new Recusa(400, "Tipo de vale inválido: \"" + tipovale + "\". Use " + TIPOS_ACEITOS + ".");
        }
    }

    /**
     * A pessoa existe e é funcionário do tipo esperado ({@code tipoEsperado} null = qualquer tipo,
     * usado pelo Ponto Eletrônico). Antes, pessoa inexistente estourava a FK/gatilho e virava 500.
     */
    public static void conferirPessoa(ValeFuncionarioDAO dao, int idPessoa, String tipoEsperado)
            throws Recusa, SQLException {
        String tipo = dao.tipoFuncionarioDaPessoa(idPessoa);
        if (tipo == null) throw new Recusa(404, "Funcionário " + idPessoa + " não encontrado.");
        if (tipoEsperado != null && !tipoEsperado.equalsIgnoreCase(tipo)) {
            throw new Recusa(400, "Este funcionário é " + tipo + ", não " + tipoEsperado
                    + ". Lance o vale no perfil " + tipo + ".");
        }
    }

    /** Vale existe e pertence a funcionário do tipo esperado (null = qualquer). */
    public static ValeFuncionario conferirVale(ValeFuncionarioDAO dao, int idVale, String tipoEsperado)
            throws Recusa, SQLException {
        ValeFuncionario v = dao.buscarPorId(idVale);
        if (v == null) throw new Recusa(404, "Vale " + idVale + " não encontrado.");
        if (tipoEsperado != null) {
            String tipo = dao.tipoFuncionarioDaPessoa(v.getIdFuncionario());
            if (!tipoEsperado.equalsIgnoreCase(tipo)) {
                throw new Recusa(400, "O vale " + idVale + " é de um funcionário "
                        + (tipo != null ? tipo : "de outro tipo") + ", não " + tipoEsperado + ".");
            }
        }
        return v;
    }

    /** Exclui o vale se for do tipo esperado e estiver PENDENTE; DESCONTADO = 400. */
    public static void excluir(ValeFuncionarioDAO dao, int idVale, String tipoEsperado)
            throws Recusa, SQLException {
        ValeFuncionario v = conferirVale(dao, idVale, tipoEsperado);
        if (v.getStatusVale() == StatusVale.DESCONTADO) {
            throw new Recusa(400, "Este vale já foi descontado num fechamento e não pode ser excluído.");
        }
        // DELETE ... AND statusvale='PENDENTE': se um fechamento o descontou entre a leitura e aqui, não apaga.
        if (dao.excluirPendente(idVale) == 0) {
            throw new Recusa(409, "O vale foi descontado agora há pouco e não pode mais ser excluído. Recarregue a tela.");
        }
    }
}
