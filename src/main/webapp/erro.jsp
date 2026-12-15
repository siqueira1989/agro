<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" isErrorPage="true" trimDirectiveWhitespaces="true" %><%--
  Página de erro genérica (bug 23 do teste E2E de 09/12/2026).
  Antes, uma exceção não tratada (ex.: JSON malformado) devolvia a página do Tomcat
  com a pilha completa e a versão do servidor. Aqui o usuário vê só um código; a
  pilha vai para o log via LogUtil. Chamada AJAX recebe JSON {ok:false,msg}.
--%><%
    Throwable erro = (Throwable) request.getAttribute("jakarta.servlet.error.exception");
    Object statusAttr = request.getAttribute("jakarta.servlet.error.status_code");
    int status = statusAttr instanceof Integer ? (Integer) statusAttr : 500;
    String uri = String.valueOf(request.getAttribute("jakarta.servlet.error.request_uri"));
    String codigo = erro != null ? Util.LogUtil.erro(getClass(), "Erro não tratado em " + uri, erro) : null;
    String msg = status == 404 ? "Recurso não encontrado." : status == 403 ? "Acesso negado." : status == 405 ? "Operação não permitida."
               : status == 400 ? "Requisição inválida."
               : "Erro interno" + (codigo != null ? " (código " + codigo + ")" : "") + ". Tente novamente.";
    response.setStatus(status);
    String aceita = request.getHeader("Accept");
    boolean dados = "XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))
            || (aceita != null && aceita.contains("application/json"))
            || (request.getContentType() != null && request.getContentType().contains("application/json"));
    if (dados) {
        response.setContentType("application/json;charset=UTF-8");
        out.print("{\"ok\":false,\"msg\":\"" + msg.replace("\"", "'") + "\"}");
        return;
    }
%><!DOCTYPE html>
<html lang="pt-BR"><head><meta charset="UTF-8"><title>Agro Tech One — Erro</title></head>
<body style="font-family:sans-serif;padding:40px">
<h2>Não foi possível concluir a operação</h2>
<p><%= msg %></p>
<p><a href="<%= request.getContextPath() %>/">Voltar ao início</a></p>
</body></html>
