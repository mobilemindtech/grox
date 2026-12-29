package sample

import org.grox.GroxApp
import org.junit.jupiter.api.Test


/** {@code grox.di.check: fail} (ambiente test do application.yml): a app sobe, porque nenhuma dependência ficou sem bean. */
class InjecaoTest {

    @Test
    void 'sobe com todas as dependencias e verifica tambem os controllers por requisicao'() {
        System.setProperty('grails.env', 'test')
        System.setProperty('grox.controllers.concurrency', 'request')
        try {
            def app = GroxApp.run(Application)
            try {
                assert app.autowirer.check.mode.name() == 'FAIL'
            } finally {
                app.close()
            }
        } finally {
            System.clearProperty('grox.controllers.concurrency')
        }
    }
}
