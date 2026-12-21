package sample

/** Scaffold dinâmico: as actions vêm do RestfulController e as views, dos templates de scaffold. */
class GrupoController {

    static scaffold = Grupo

    /** {@code <f:field>} com label, com corpo e sem bean (views/grupo/campos.gsp). */
    def campos() {
        [grupo: new Grupo(nome: 'Campos')]
    }
}
