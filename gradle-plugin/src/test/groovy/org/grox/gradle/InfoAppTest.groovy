package org.grox.gradle

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** {@code @info.app.name@} e {@code @info.app.version@} do application.yml, preenchidos pelo build como no Grails. */
class InfoAppTest {

    @TempDir
    File dir

    @Test
    void 'nome e versao do projeto entram na configuracao, e so nela'() {
        file('settings.gradle', "rootProject.name = 'loja'")
        file('build.gradle', "plugins { id 'org.grox.app' }\nversion = '1.2.3'\napplication { mainClass = 'demo.Application' }")
        file('grails-app/conf/application.yml', "info:\n  app:\n    name: '@info.app.name@'\n    version: '@info.app.version@'\n    outro: '@outro@ a@b.com'\n")
        file('grails-app/conf/dados.txt', '@info.app.version@')
        GradleRunner.create().withProjectDir(dir).withPluginClasspath().withArguments('processResources').build()
        String yml = new File(dir, 'build/resources/main/application.yml').text
        assert yml.contains("name: 'loja'") && yml.contains("version: '1.2.3'") && yml.contains("outro: '@outro@ a@b.com'")
        assert new File(dir, 'build/resources/main/dados.txt').text == '@info.app.version@'
    }

    private void file(String path, String text) {
        File f = new File(dir, path)
        f.parentFile.mkdirs()
        f.text = text
    }
}
