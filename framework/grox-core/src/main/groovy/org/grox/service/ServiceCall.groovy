package org.grox.service

/** Mensagem para o ator de um service ({@code static actor = true}): o método (índice no proxy) e o contexto. */
record ServiceCall(int method, Object[] args, Map<ScopedValue, Object> context) {}
