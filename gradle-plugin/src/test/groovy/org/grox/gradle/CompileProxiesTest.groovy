package org.grox.gradle

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.util.jar.JarFile

/** {@code grox { precompileProxies }}: os proxies entram no jar só com a opção ligada (gerador falso, sem o framework). */
class CompileProxiesTest {

    @TempDir
    File dir

    private void file(String path, String text) {
        File f = new File(dir, path)
        f.parentFile.mkdirs()
        f.text = text
    }

    private List jar(boolean ligado) {
        file('build.gradle', """
plugins { id 'org.grox.app' }
dependencies { implementation localGroovy() }
application { mainClass = 'demo.Application' }
version = ''
grox { ${ligado ? 'precompileProxies = true' : ''} }
""")
        def result = GradleRunner.create().withProjectDir(dir).withPluginClasspath()
                .withArguments('jar', '--stacktrace', '--configuration-cache').build()
        File jar = new File(dir, 'build/libs').listFiles().find { it.name.endsWith('.jar') }
        [result.task(':compileProxies').outcome, new JarFile(jar).withCloseable { j -> j.entries().toList()*.name.findAll { it.contains('Hibernate') } }]
    }

    @Test
    void 'desligado por padrao, ligado poe os proxies no jar, e desligar de novo os tira'() {
        file('settings.gradle', "rootProject.name = 'demo'")
        file('src/main/groovy/org/grox/data/ProxyPrecompiler.groovy', '''package org.grox.data
class ProxyPrecompiler {
    static void main(String[] args) {
        assert args[0] == 'demo.Application'
        new File(args[1], 'demo').mkdirs()
        new File(args[1], 'demo/Livro$HibernateProxy.class').text = 'x'
    }
}
''')
        assert jar(false) == [TaskOutcome.SKIPPED, []]
        assert jar(true) == [TaskOutcome.SUCCESS, ['demo/Livro$HibernateProxy.class']]
        // a saída continua em build/, mas não entra no jar
        assert jar(false) == [TaskOutcome.SKIPPED, []]
    }
}
