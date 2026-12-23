package org.grox.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Grava {@code META-INF/grox/packages}: os pacotes declarados nos fontes de {@code grails-app/} e, para fontes sem
 * {@code package} (pacote padrão, aceito pelo Grails), uma linha {@code class:Nome} por arquivo.
 * A aplicação procura artefatos no pacote da sua classe {@code Application} e nos pacotes de todos
 * esses índices do classpath (os seus e os das bibliotecas {@code org.grox.lib}).
 * Grava também {@code META-INF/grails/i18n.properties}, o índice dos bundles de {@code i18n/} no formato dos plugins
 * do Grails 8 ({@code basenames=...}): o {@code messageSource} carrega todos eles, qualquer que seja o nome.
 */
abstract class PackageIndexTask extends DefaultTask {

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    abstract ConfigurableFileCollection getSources()

    /** Arquivos {@code .properties} de {@code i18n/} (o layout e as raízes externas). */
    @InputFiles
    @PathSensitive(PathSensitivity.NAME_ONLY)
    abstract ConfigurableFileCollection getI18n()

    @OutputDirectory
    abstract DirectoryProperty getOutputDir()

    /** {@code messages_pt_BR} → {@code messages}; {@code minha-lib} fica como está. */
    static String basename(String fileName) {
        fileName.replaceAll(/\.properties$/, '').replaceAll(/_[a-z]{2,3}(_[A-Z]{2})?$/, '')
    }

    @TaskAction
    void write() {
        Set<String> packages = new TreeSet<>()
        sources.files.each { File f ->
            String line = f.withReader('UTF-8') { r -> r.readLines().find { it.trim().startsWith('package ') } }
            if (line) packages << line.trim().substring(8).replace(';', '').trim()
            else packages << 'class:' + f.name.replaceAll(/\.(groovy|java)$/, '')
        }
        File out = new File(outputDir.get().asFile, 'META-INF/grox/packages')
        out.parentFile.mkdirs()
        out.setText(packages.join('\n') + (packages ? '\n' : ''), 'UTF-8')

        Set<String> basenames = new TreeSet<>(i18n.files.findAll { it.name.endsWith('.properties') }.collect { basename(it.name) })
        File i18nIndex = new File(outputDir.get().asFile, 'META-INF/grails/i18n.properties')
        if (basenames) {
            i18nIndex.parentFile.mkdirs()
            i18nIndex.setText("# Gerado pelo plugin Gradle do Grox (mesmo formato dos plugins do Grails 8)\nformat.version=1\nbasenames=${basenames.join(',')}\n", 'UTF-8')
        } else {
            i18nIndex.delete()
        }
    }
}
