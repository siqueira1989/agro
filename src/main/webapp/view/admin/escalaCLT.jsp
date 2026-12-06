<%@ page contentType="text/html;charset=UTF-8" language="java" isELIgnored="true" %>
<!DOCTYPE html>
<html lang="pt-br">
<head>
    <title>Agro — Escalas CLT</title>
    <%@ include file="../../pagina/importacao.html" %>
</head>
<body>
<header><%@ include file="../../pagina/menu.jsp" %></header>

<div class="container-fluid content mt-3">

    <div class="bg-success text-white p-3 rounded mb-3">
        <h2 class="m-0"><i class="fas fa-calendar-week me-2"></i>Escalas CLT — regime 5x2</h2>
        <small>5 dias de trabalho e 2 de folga por semana (segunda a domingo). Escala 6x1 não é aceita.
            Parâmetros de jornada, datas e divisores <strong>a validar pelo jurídico/contador</strong>.</small>
    </div>

    <div id="alerta" class="alert d-none mb-3" role="alert"></div>

    <ul class="nav nav-tabs mb-3" id="abasEscala">
        <li class="nav-item"><button class="nav-link active" data-bs-toggle="tab" data-bs-target="#tabGrade">
            <i class="fas fa-table me-1"></i>Grade semanal</button></li>
        <li class="nav-item"><button class="nav-link" data-bs-toggle="tab" data-bs-target="#tabFixa">
            <i class="fas fa-user-clock me-1"></i>Escala fixa</button></li>
        <li class="nav-item"><button class="nav-link" data-bs-toggle="tab" data-bs-target="#tabRevezamento">
            <i class="fas fa-rotate me-1"></i>Revezamento (turma)</button></li>
        <li class="nav-item"><button class="nav-link" data-bs-toggle="tab" data-bs-target="#tabJornada">
            <i class="fas fa-hourglass-half me-1"></i>Jornada por vigência</button></li>
        <li class="nav-item"><button class="nav-link" data-bs-toggle="tab" data-bs-target="#tabAlertas">
            <i class="fas fa-triangle-exclamation me-1"></i>Alertas <span class="badge text-bg-warning d-none" id="qtdAlertas"></span></button></li>
    </ul>

    <div class="tab-content">

        <!-- ===== GRADE SEMANAL ===== -->
        <div class="tab-pane fade show active" id="tabGrade">
            <div class="card shadow-sm mb-3">
                <div class="card-body py-2">
                    <div class="row g-2 align-items-end">
                        <div class="col-md-3">
                            <label class="form-label mb-1 fw-semibold">Turma</label>
                            <select id="gradeTurma" class="form-select form-select-sm"><option value="">Todas</option></select>
                        </div>
                        <div class="col-md-3">
                            <label class="form-label mb-1 fw-semibold">Semana (qualquer dia)</label>
                            <input type="date" id="gradeSemana" class="form-control form-control-sm">
                        </div>
                        <div class="col-md-auto">
                            <button class="btn btn-outline-secondary btn-sm" id="gradeAnterior"><i class="fas fa-chevron-left"></i></button>
                            <button class="btn btn-success btn-sm" id="gradeBuscar"><i class="fas fa-search me-1"></i>Mostrar</button>
                            <button class="btn btn-outline-secondary btn-sm" id="gradeProxima"><i class="fas fa-chevron-right"></i></button>
                        </div>
                    </div>
                </div>
            </div>
            <div class="table-responsive rounded shadow-custom p-2">
                <table class="table table-bordered table-sm text-center align-middle" id="tabelaGrade">
                    <thead class="thead-green" id="gradeCab"></thead>
                    <tbody id="gradeCorpo"><tr><td class="text-muted">Carregando…</td></tr></tbody>
                    <tfoot id="gradeRodape"></tfoot>
                </table>
            </div>
            <small class="text-muted">T = trabalho · F = folga · clique numa célula para trocar o dia; troque sempre
                <strong>duas</strong> folgas de uma vez (marque as células e use “Salvar ajustes”), pois cada semana precisa ficar com 2 folgas.</small>
            <div class="mt-2"><button class="btn btn-warning btn-sm" id="gradeSalvar" disabled>
                <i class="fas fa-save me-1"></i>Salvar ajustes</button></div>
        </div>

        <!-- ===== ESCALA FIXA ===== -->
        <div class="tab-pane fade" id="tabFixa">
            <div class="card shadow-sm" style="max-width:640px">
                <div class="card-header bg-white fw-semibold">Cadastrar escala FIXA (mesmo par de folgas toda semana)</div>
                <div class="card-body">
                    <div class="mb-2">
                        <label class="form-label">Colaborador CLT *</label>
                        <select id="fixaPessoa" class="form-select"><option value="">Selecione...</option></select>
                    </div>
                    <div class="mb-2">
                        <label class="form-label">Os 2 dias de folga da semana * <small class="text-muted">(marque exatamente 2)</small></label>
                        <div id="fixaDias" class="d-flex flex-wrap gap-3"></div>
                    </div>
                    <div class="row g-2 mb-2">
                        <div class="col-6"><label class="form-label">Início *</label><input type="date" id="fixaInicio" class="form-control"></div>
                        <div class="col-6"><label class="form-label">Turma (opcional)</label><input type="text" id="fixaTurma" class="form-control" maxlength="60"></div>
                    </div>
                    <button class="btn btn-success" id="fixaSalvar"><i class="fas fa-save me-1"></i>Salvar escala</button>
                </div>
            </div>
        </div>

        <!-- ===== REVEZAMENTO ===== -->
        <div class="tab-pane fade" id="tabRevezamento">
            <div class="card shadow-sm" style="max-width:760px">
                <div class="card-header bg-white fw-semibold">Gerar revezamento (colheita / irrigação / pós-colheita nos 7 dias)</div>
                <div class="card-body">
                    <p class="small text-muted mb-2">Cada colaborador recebe 2 folgas por semana, ninguém trabalha mais de 5 dias seguidos,
                        os 7 dias da semana ficam cobertos e a folga dominical respeita o parâmetro vigente (provisório — a validar pelo jurídico).
                        O período é ajustado para semanas completas (segunda a domingo) e substitui o que já houver nessas datas.</p>
                    <div class="row g-2 mb-2">
                        <div class="col-md-6"><label class="form-label">Turma *</label><input type="text" id="revTurma" class="form-control" maxlength="60" placeholder="Ex.: Colheita"></div>
                        <div class="col-md-3"><label class="form-label">Início *</label><input type="date" id="revInicio" class="form-control"></div>
                        <div class="col-md-3"><label class="form-label">Fim *</label><input type="date" id="revFim" class="form-control"></div>
                    </div>
                    <div class="mb-2">
                        <label class="form-label">Colaboradores da turma * <small class="text-muted">(mínimo 2)</small></label>
                        <div id="revPessoas" class="border rounded p-2" style="max-height:200px;overflow:auto"></div>
                    </div>
                    <div class="mb-2" style="max-width:260px">
                        <label class="form-label">Mínimo de pessoas trabalhando por dia</label>
                        <input type="number" id="revMin" class="form-control" value="1" min="1">
                    </div>
                    <button class="btn btn-success" id="revGerar"><i class="fas fa-wand-magic-sparkles me-1"></i>Gerar e salvar</button>
                </div>
            </div>
        </div>

        <!-- ===== JORNADA POR VIGÊNCIA ===== -->
        <div class="tab-pane fade" id="tabJornada">
            <div class="alert alert-warning small">
                <i class="fas fa-scale-balanced me-1"></i>As datas, tetos e divisores abaixo foram informados pelo usuário e
                <strong>precisam ser validados pelo jurídico/contador</strong> (as fontes divergem em 1 dia — 15 ou 16/12/2026 — e o texto do
                decreto não foi lido; não foi verificada regra específica para trabalhador rural). Vigências só se incluem, não se apagam.
            </div>
            <div class="table-responsive rounded shadow-custom p-2 mb-3">
                <table class="table table-bordered table-sm" id="tabelaJornada">
                    <thead class="thead-green"><tr><th>Vigência a partir de</th><th>Horas/semana</th><th>Divisor mensal</th>
                        <th>Máx. dias seguidos</th><th>Domingo: folga a cada (semanas)</th><th>Descrição</th></tr></thead>
                    <tbody id="jornadaCorpo"></tbody>
                </table>
            </div>
            <div class="card shadow-sm" style="max-width:760px">
                <div class="card-header bg-white fw-semibold">Incluir vigência</div>
                <div class="card-body">
                    <div class="row g-2 mb-2">
                        <div class="col-md-3"><label class="form-label">A partir de *</label><input type="date" id="jvInicio" class="form-control"></div>
                        <div class="col-md-3"><label class="form-label">Horas/semana *</label><input type="number" step="0.5" id="jvHoras" class="form-control"></div>
                        <div class="col-md-3"><label class="form-label">Divisor mensal *</label><input type="number" step="0.5" id="jvDivisor" class="form-control"></div>
                        <div class="col-md-3"><label class="form-label">Máx. dias seguidos</label><input type="number" id="jvMax" class="form-control" value="5" min="1" max="6"></div>
                        <div class="col-md-4"><label class="form-label">Domingo: folga a cada (semanas)</label><input type="number" id="jvDom" class="form-control" value="3" min="1"></div>
                        <div class="col-md-8"><label class="form-label">Descrição</label><input type="text" id="jvDesc" class="form-control" maxlength="200"></div>
                    </div>
                    <button class="btn btn-success" id="jvSalvar"><i class="fas fa-plus me-1"></i>Incluir vigência</button>
                </div>
            </div>
            <div class="card shadow-sm mt-3" style="max-width:900px">
                <div class="card-header bg-white fw-semibold"><i class="fas fa-toggle-on me-1"></i>Chaves de cálculo (reversíveis, valem sem reiniciar)</div>
                <div class="card-body">
                    <div class="alert alert-warning small">Regras aplicadas por <strong>recomendação</strong> do Gerente Geral, autorizadas pelo usuário; <strong>dependem de validação do contador</strong>. Para voltar ao cálculo anterior: domingo = LEGADO, divisor = FIM_MES, validação sem escala = NAO.</div>
                    <div id="chavesCorpo"></div>
                </div>
            </div>
        </div>

        <!-- (chaves de cálculo ficam dentro da aba Jornada) -->
        <!-- ===== ALERTAS ===== -->
        <div class="tab-pane fade" id="tabAlertas">
            <div class="table-responsive rounded shadow-custom p-2">
                <table class="table table-bordered table-sm">
                    <thead class="thead-green"><tr><th>Colaborador</th><th>Alerta</th></tr></thead>
                    <tbody id="alertasCorpo"><tr><td colspan="2" class="text-muted">Carregando…</td></tr></tbody>
                </table>
            </div>
        </div>
    </div>
</div>

<%@ include file="../../pagina/footer.jsp" %>
</body>
</html>
