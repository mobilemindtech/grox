package org.grox.data

import org.grox.core.ClassScanner
import org.grox.core.GroxApplication
import org.hibernate.bytecode.internal.bytebuddy.BytecodeProviderImpl
import org.hibernate.proxy.HibernateProxy

/**
 * Gera no build os proxies lazy do Hibernate (tarefa {@code compileProxies} do plugin {@code org.grox.app}, com
 * {@code grox { precompileProxies = true }}): {@code Livro$HibernateProxy}, com o próprio gerador do Hibernate, que na
 * subida procura a classe pelo nome antes de gerar. Só lê as domain classes compiladas: não sobe a app nem abre o banco.
 * As entidades são as de {@code grox.data.proxies: auto}; o que faltar o Hibernate gera na subida, como sem a tarefa.
 *
 * Argumentos: classe principal da aplicação e diretório de saída.
 */
class ProxyPrecompiler {

    static void main(String[] args) {
        if (args.length != 2) {
            System.err.println('uso: ProxyPrecompiler <classe principal> <outputDir>')
            System.exit(2)
        }
        List<String> names = run(args[0], new File(args[1]), Thread.currentThread().contextClassLoader)
        println "${names.size()} proxies lazy gerados"
    }

    /** @return as classes geradas; as de uma execução anterior são apagadas */
    static List<String> run(String mainClass, File outputDir, ClassLoader loader) {
        if (outputDir.directory) {
            outputDir.eachFileRecurse(groovy.io.FileType.FILES) { if (it.name.endsWith('$HibernateProxy.class')) it.delete() }
        }
        outputDir.mkdirs()
        String basePackage = mainClass.contains('.') ? mainClass.substring(0, mainClass.lastIndexOf('.')) : ''
        List<Class<?>> types = GroxApplication.classNames(loader, basePackage)
                .collect { Class.forName(it, false, loader) }.findAll { GormModule.entity(it) }
        Set<String> targets = Datastore.proxyTargets(DomainClass.buildAll(types).values())
        // bytecode do Java 17, o mínimo do Hibernate: a JVM do build pode ser mais nova que a da produção
        def version = Class.forName('net.bytebuddy.ClassFileVersion').getField('JAVA_V17').get(null)
        def helper = new BytecodeProviderImpl(version).byteBuddyProxyHelper
        types.findAll { it.name in targets }.collect { Class<?> type ->
            def proxy = helper.buildUnloadedProxy(type, [HibernateProxy] as Class[])
            proxy.saveIn(outputDir)
            proxy.typeDescription.name
        }.sort()
    }
}
