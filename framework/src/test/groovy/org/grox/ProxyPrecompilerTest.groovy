package org.grox

import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.data.ProxyPrecompiler
import org.grox.testdomain.heranca.Adocao
import org.grox.testdomain.heranca.Animal
import org.grox.testdomain.heranca.Cachorro
import org.grox.testdomain.heranca.Filhote
import org.grox.testdomain.heranca.Gato
import org.hibernate.Hibernate
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Proxies lazy gerados no build ({@code grox { precompileProxies = true }}), sem subir a app nem abrir o banco. */
class ProxyPrecompilerTest {

    @TempDir
    File dir

    @Test
    void 'gera os proxies das entidades alvo de associacao e o Hibernate usa os do classpath'() {
        // resto de uma entidade que deixou de existir
        File antigo = new File(dir, 'org/grox/testdomain/heranca/Removida$HibernateProxy.class')
        antigo.parentFile.mkdirs()
        antigo.bytes = [1] as byte[]

        List<String> nomes = ProxyPrecompiler.run('org.grox.testdomain.heranca.Application', dir, getClass().classLoader)
        // Adocao.animal: a hierarquia inteira; Adocao, que ninguém referencia, fica de fora
        assert nomes == ['Animal', 'Cachorro', 'Filhote', 'Gato'].collect { "org.grox.testdomain.heranca.${it}\$HibernateProxy".toString() }
        assert !antigo.exists()

        // os drivers JDBC são registrados uma vez por JVM: antes de trocar o classloader, para os outros testes os acharem
        java.sql.DriverManager.getDrivers()
        // classloader próprio: na JVM dos testes, outra classe pode já ter gerado os mesmos proxies em memória
        URL[] urls = [dir.toURI().toURL()] + System.getProperty('java.class.path').split(File.pathSeparator).collect { new File(it).toURI().toURL() }
        new URLClassLoader(urls, ClassLoader.platformClassLoader).withCloseable { loader ->
            Thread t = Thread.currentThread()
            ClassLoader antes = t.contextClassLoader
            t.contextClassLoader = loader
            try {
                String origem = loader.loadClass(ProxyPrecompilerTest.name).getMethod('usa').invoke(null)
                assert origem == dir.toURI().toURL().toString()
            } finally {
                t.contextClassLoader = antes
            }
        }
    }

    /** Roda no classloader próprio. @return de onde veio a classe do proxy de {@code adocao.animal} */
    static String usa() {
        def config = new Config([dataSource: [driverClassName: 'org.h2.Driver', url: 'jdbc:h2:mem:proxies;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop']])
        def datastore = new Datastore(config, [Animal, Cachorro, Filhote, Gato, Adocao], ProxyPrecompilerTest.classLoader)
        Gorm.init(datastore)
        try {
            Long id = Adocao.withTransaction {
                def rex = new Cachorro(nome: 'Rex').save(failOnError: true)
                new Adocao(adotante: 'Ana', animal: rex).save(failOnError: true).id
            }
            Adocao.withNewSession {
                def animal = Adocao.get(id).animal
                assert !Hibernate.isInitialized(animal)
                assert animal.nome == 'Rex'
                assert Hibernate.isInitialized(animal)
                animal.getClass().protectionDomain.codeSource.location.toString()
            }
        } finally {
            Gorm.reset()
        }
    }
}
