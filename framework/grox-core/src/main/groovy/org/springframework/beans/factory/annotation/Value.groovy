package org.springframework.beans.factory.annotation

import java.lang.annotation.ElementType
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.annotation.Target

/**
 * {@code @Value('${chave:padrão}')} do Spring num campo de service ou bean: o valor vem da configuração, convertido
 * para o tipo do campo, na injeção de dependências. Sem a chave e sem padrão, falha na subida, como no Spring.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target([ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER])
@interface Value {
    String value()
}
