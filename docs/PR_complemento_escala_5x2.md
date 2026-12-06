## Escala 5x2 e jornada (EC 141/2026) — 06/12/2026

**Módulo CLT (V40 e V41)**
- Escala 5x2 obrigatória: escalas 6x1 e padrões com menos de 2 folgas por semana são recusados.
- 2 dias de folga por colaborador ou turma, em escala fixa ou rotativa, com gerador de revezamento (ninguém passa de 5 dias seguidos).
- Teto semanal por data, em tabela editável: 44 h até 14/12/2026, 42 h a partir de 15/12/2026 e 40 h a partir de 15/12/2027.
- Ponto eletrônico: alertas com confirmação para o 6º dia seguido, semana acima do teto, intervalo menor que 1 h e descanso menor que 11 h entre turnos. Trabalho em dia de folga exige o motivo EXTRA ou PRODUÇÃO.
- CLT já cadastrados ficam "sem escala" até o cadastro, só com alerta.

**Folha (autorizado pelo usuário; o contador deve validar antes do uso)**
- Divisor da hora por data (220 → 210 → 200), calculado dia a dia no mês de transição. Períodos anteriores a 15/12/2026 dão o mesmo resultado de antes.
- Domingo que a escala marca como dia de trabalho é pago como dia normal; o pagamento a 100% fica para o domingo trabalhado em dia de folga.
- Alertas de teto, intervalo e descanso entre turnos também para quem está sem escala.
- Hora extra do perfil alinhada ao divisor da folha.
- Cada mudança de cálculo tem chave de reversão, alterável sem build, na tela RH → Escalas CLT → Jornada por vigência: `domingo_regra=LEGADO`, `divisor_modo=FIM_MES` e `validacao_sem_escala=NAO`.

**Verificação:** 26 testes unitários e validação no navegador com funcionários de teste, apagados no fim. As datas, os divisores e a periodicidade da folga dominical foram informados pelo produtor e precisam de validação do contador e do jurídico (nota em `docs/NOTA_CONTADOR_ESCALA_5x2_2026-12-06.docx`).

**Atenção na implantação:** as migrações V28 a V41 rodam sozinhas na subida da aplicação. Faça backup do banco antes.
