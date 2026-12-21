package org.grox.view.gsp

/**
 * Localiza {@code <path>.gsp} (ou outra extensão, para os {@link org.grox.view.ViewEngine}): primeiro no diretório de desenvolvimento
 * ({@code grails-app/views}, com reload), depois no classpath ({@code views/}).
 */
class ViewLocator {

    static class ViewSource {
        File file
        URL url
        /** Fonte gerada em memória (views de scaffold), com o nome que aparece nos erros. */
        String content
        String name

        String getText() {
            content != null ? content : file ? file.getText('UTF-8') : url.getText('UTF-8')
        }

        long getLastModified() {
            file ? file.lastModified() : 0L
        }

        String toString() {
            content != null ? name : file ? file.path : url.toString()
        }
    }

    /** O primeiro diretório de fontes (o de maior prioridade), ou null. */
    final File directory
    /** Os diretórios de fontes em ordem de prioridade: o build paralelo tem um por raiz ({@code grox { source }}). */
    final List<File> directories
    final ClassLoader loader

    ViewLocator(File directory, ClassLoader loader) {
        this(directory ? [directory] : [], loader)
    }

    ViewLocator(List<File> directories, ClassLoader loader) {
        this.directories = directories.findAll { it != null }.asImmutable()
        this.directory = this.directories ? this.directories.first() : null
        this.loader = loader
    }

    ViewSource find(String path, String extension = 'gsp') {
        if (!path || path.contains('..')) return null
        String rel = (path.startsWith('/') ? path.substring(1) : path) + '.' + extension
        for (File dir : directories) {
            File f = new File(dir, rel)
            if (f.file) return new ViewSource(file: f)
        }
        URL u = loader.getResource('views/' + rel)
        u ? new ViewSource(url: u) : null
    }
}
