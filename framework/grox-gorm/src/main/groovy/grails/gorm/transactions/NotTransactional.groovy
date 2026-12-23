package grails.gorm.transactions

import java.lang.annotation.ElementType
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.annotation.Target

/** {@code @NotTransactional} do GORM: num service {@code @Transactional}, o método roda sem transação. */
@Retention(RetentionPolicy.RUNTIME)
@Target([ElementType.METHOD])
@interface NotTransactional {
}
