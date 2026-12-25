package sample

/** Scaffold dinâmico: as actions vêm do RestfulController e as views, dos templates de scaffold. */
class GrupoController {

    static scaffold = Grupo

    /** {@code <f:field>} com label, com corpo e sem bean (views/grupo/campos.gsp). */
    def campos() {
        [grupo: new Grupo(nome: 'Campos')]
    }

    /** {@code <g:form resource="..." useToken="true">} (views/grupo/token.gsp). */
    def token(Long id) {
        [grupo: id ? Grupo.get(id) : new Grupo(nome: 'Novo')]
    }

    /** {@code withForm}: o mesmo formulário só vale uma vez. */
    def comToken() {
        withForm {
            render 'gravado'
        }.invalidToken {
            render 'repetido'
        }
    }

    /** {@code redirect grupo}: vai para a action show do grupo, como no Grails. */
    def redirecionar(Long id) {
        redirect Grupo.get(id)
    }

    /** Domain como parâmetro: binding só em POST/PUT/PATCH; sem id num GET, null (não salva nada). */
    def binding(Grupo grupo) {
        render "nome=${grupo?.nome}|sujo=${grupo?.isDirty('nome')}"
        grupo?.discard()
    }

    /** {@code respond x.errors, view:}: como no Grails, a view recebe o objeto validado (views/grupo/invalido.gsp). */
    def invalido() {
        def grupo = new Grupo(nome: '', sede: new Sede(cidade: 'Natal', uf: 'RN'))
        grupo.validate()
        respond grupo.errors, view: 'invalido', model: [extra: 'ok']
    }
}
