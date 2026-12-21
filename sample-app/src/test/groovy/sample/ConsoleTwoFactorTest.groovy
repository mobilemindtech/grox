package sample

import org.grox.GroxApp
import org.grox.core.GroxRuntime
import org.grox.plugins.console.Totp
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/** Console com segundo fator (TOTP): cadastro, validação, sessão liberada, JWT, código repetido e bloqueio. */
class ConsoleTwoFactorTest {

    static final String SECRET = 'JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP'
    static final String PROP = 'grox.console.twoFactor.secrets.admin'
    static GroxRuntime app
    static String base

    @BeforeAll
    static void start() {
        System.setProperty('grails.env', 'test')
        System.setProperty('grox.console.twoFactor.required', 'true')
        app = GroxApp.run(Application)
        base = "http://localhost:${app.port}"
    }

    @AfterAll
    static void stop() {
        app?.close()
        System.clearProperty('grox.console.twoFactor.required')
        System.clearProperty(PROP)
    }

    static String csrf(TestClient c) {
        (c.page('/console').body() =~ /'X-CSRF-TOKEN': '([^']+)'/)[0][1]
    }

    static String code(long offsetSteps = 0) {
        Totp.code(Totp.decode(SECRET), Totp.step(System.currentTimeMillis()) + offsetSteps)
    }

    @Test
    void 'TOTP da RFC 6238 e Base32'() {
        // vetor da RFC 6238 (SHA1, T = 59 s): 94287082 com 8 dígitos
        byte[] key = '12345678901234567890'.bytes
        assert Totp.code(key, Totp.step(59_000L), 8) == '94287082'
        assert Totp.code(key, Totp.step(1_111_111_109_000L), 8) == '07081804'
        assert Totp.decode(Totp.encode(key)) == key
        assert Totp.decode('jbsw y3dp-ehpk') == Totp.decode('JBSWY3DPEHPK')
        assert Totp.newSecret() ==~ /[A-Z2-7]{32}/
        assert Totp.matchingStep(SECRET, 'abc', System.currentTimeMillis()) == -1
        assert Totp.uri('App console', 'admin', SECRET).startsWith('otpauth://totp/App%20console:admin?secret=' + SECRET)
    }

    @Test
    void 'segredo por usuario no yml, inclusive usuario com ponto'() {
        def console = new org.grox.plugins.console.WebConsole(app)
        // como no application.yml: a chave com ponto vira mapas aninhados
        app.config.mergeDefaults(org.grox.core.Config.normalize([grox: [console: [twoFactor: [secrets: ['ana.lima@x.com': 'AAAA', bia: 'BBBB']]]]]))
        assert console.secretFor('ana.lima@x.com') == 'AAAA'
        assert console.secretFor('bia') == 'BBBB'
        assert console.secretFor('caio') == null
        System.setProperty('grox.console.twoFactor.secret', 'CCCC')
        try {
            assert console.secretFor('caio') == 'CCCC' && console.secretFor(null) == 'CCCC'
        } finally {
            System.clearProperty('grox.console.twoFactor.secret')
        }
    }

    @Test
    void 'segundo fator obrigatorio para o console'() {
        def admin = new TestClient(base).loggedIn('admin', 'admin')

        // sem segredo: a página mostra o cadastro, com uma chave nova, e não executa nada
        System.clearProperty(PROP)
        def cadastro = admin.page('/console')
        assert cadastro.status() == 200 && cadastro.body().contains('ainda não foi configurado')
        assert cadastro.body().contains('GROX_CONSOLE_TWOFACTOR_SECRETS_ADMIN=') && !cadastro.body().contains('<textarea')
        System.setProperty(PROP, SECRET)

        def page = admin.page('/console')
        assert page.body().contains('autenticador') && !page.body().contains('<textarea')
        String token = csrf(admin)
        Map h = ['X-CSRF-TOKEN': token]
        def negado = admin.send('POST', '/console/execute', [code: '6 * 7'], h)
        assert negado.status() == 401 && negado.headers().firstValue('X-Console-TwoFactor').present

        assert TestClient.parse(admin.send('POST', '/console/verify', [code: '000000'], h)).error == 'código inválido'
        String c = code()
        assert admin.send('POST', '/console/verify', [code: c], h).status() == 200
        assert admin.page('/console').body().contains('<textarea id="codigo"')
        assert TestClient.parse(admin.send('POST', '/console/execute', [code: '6 * 7'], ['X-CSRF-TOKEN': csrf(admin)])).result == '42'

        // o mesmo código não vale de novo (outra sessão do mesmo usuário)
        def outra = new TestClient(base).loggedIn('admin', 'admin')
        assert TestClient.parse(outra.send('POST', '/console/verify', [code: c], ['X-CSRF-TOKEN': csrf(outra)])).error == 'código já usado: aguarde o próximo'

        // JWT: o código vai em cada execução
        def jwt = new TestClient(base).withToken('admin', 'admin')
        assert jwt.send('POST', '/console/execute', [code: '1']).status() == 401
        assert TestClient.parse(jwt.send('POST', '/console/execute', [code: '6 * 7'], ['X-Console-OTP': code(1)])).result == '42'

        // 5 erros bloqueiam, mesmo com o código certo
        String t = csrf(outra)
        5.times { assert outra.send('POST', '/console/verify', [code: '000000'], ['X-CSRF-TOKEN': t]).status() == 401 }
        assert TestClient.parse(outra.send('POST', '/console/verify', [code: code(-1)], ['X-CSRF-TOKEN': t])).error.startsWith('muitas tentativas')
    }
}
