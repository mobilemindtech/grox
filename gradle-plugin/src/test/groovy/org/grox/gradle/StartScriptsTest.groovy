package org.grox.gradle

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Script de start de app cujo nome começa com dígito (9app): o Gradle gera {@code $9APP_WEB_OPTS}, que o
 * shell lê como o parâmetro {@code $9} seguido de texto; a variável ganha um "_" na frente.
 */
class StartScriptsTest {

    @TempDir
    File dir

    @Test
    void 'nome de app que começa com dígito gera variável válida no script'() {
        new File(dir, 'settings.gradle').text = "rootProject.name = '9app-web'"
        new File(dir, 'build.gradle').text = """
plugins { id 'org.grox.app' }
application { mainClass = 'demo.Application' }
"""
        GradleRunner.create().withProjectDir(dir).withPluginClasspath()
                .withArguments('startScripts', '--stacktrace', '--no-configuration-cache').build()
        String script = new File(dir, 'build/scripts/9app-web').text
        assert script.contains('$_9APP_WEB_OPTS')
        assert !script.contains('$9APP_WEB_OPTS')

        // o script roda: as opções da variável chegam à JVM (java falso que só imprime os argumentos)
        File bin = new File(dir, 'fake/bin')
        bin.mkdirs()
        File java = new File(bin, 'java')
        java.text = '#!/bin/sh\necho "$@"\n'
        java.setExecutable(true)
        File scriptFile = new File(dir, 'build/scripts/9app-web')
        scriptFile.setExecutable(true)
        def pb = new ProcessBuilder('sh', scriptFile.absolutePath)
        pb.environment().put('JAVA_HOME', new File(dir, 'fake').absolutePath)
        pb.environment().put('_9APP_WEB_OPTS', '-Dteste=ok')
        pb.redirectErrorStream(true)
        def p = pb.start()
        String out = p.inputStream.text
        p.waitFor()
        assert out.contains('-Dteste=ok')
        assert out.contains('demo.Application')
    }
}
