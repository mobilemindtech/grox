package org.grox.data.binding

import org.grox.core.ClassUtils
import org.grox.core.Conversions
import org.grox.data.DomainProperty
import org.grox.data.Gorm
import org.codehaus.groovy.runtime.InvokerHelper
import org.springframework.web.multipart.MultipartFile
import org.grox.data.validation.FieldError
import org.grox.data.validation.ConstraintsBuilder
import org.grox.data.validation.ValidationSupport

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime

/**
 * Conversão de tipos e binding de mapas (params/JSON) em objetos, estilo Grails. Os editores da
 * aplicação ({@code PropertyEditorRegistrar}) entram pelo gancho {@link Conversions#editors}, que o
 * módulo Grails preenche.
 */
class DataBinder {

    static final Map<Class, Object> PRIMITIVE_DEFAULTS = Conversions.PRIMITIVE_DEFAULTS
    static final Map<Class, Closure> CONVERTERS = Conversions.CONVERTERS

    static boolean isSimple(Class<?> type) {
        Conversions.isSimple(type)
    }

    static Object primitiveDefault(Class<?> type) {
        Conversions.primitiveDefault(type)
    }

    /** Conversão do binding de dados da requisição: considera os editores dos beans PropertyEditorRegistrar. */
    static Object bindValue(Object value, Class<?> type) {
        convert(local(value, type), type, true)
    }

    /** Texto numérico no formato do locale da requisição ({@link Conversions#localNumber}); os demais valores, como vieram. */
    private static Object local(Object value, Class<?> type) {
        Object v = value instanceof Collection ? (((Collection) value) ? ((Collection) value).iterator().next() : null) : value
        v instanceof CharSequence && !Collection.isAssignableFrom(type) ?
                Conversions.localNumber(v.toString().trim(), type, org.grox.http.CurrentRequest.orNull()?.locale) : value
    }

    /** @param editors só no binding de dados ({@link #bindValue}); conversões internas do framework não os usam */
    static Object convert(Object value, Class<?> type, boolean editors = false) {
        Conversions.convert(value, type, editors ? Conversions.editors : null)
    }

    /** {@code grupo.id=3} / {@code {"grupo": {"id": 3}}} / {@code grupo=3} → {@code Grupo.get(3)}. */
    static Object resolveAssociation(Class<?> type, Object raw) {
        if (Gorm.isDomain(raw?.getClass())) return raw
        Object id = raw instanceof Map ? ((Map) raw).get('id') : raw
        if (id instanceof Collection) id = ((Collection) id) ? ((Collection) id).iterator().next() : null
        if (id == null || id.toString().trim().isEmpty() || id.toString() == 'null') return null
        Gorm.api(type).get(id)
    }

    /**
     * {@code hasMany} de domain classes, como o {@code GrailsWebDataBinder}: cada id vira a entidade; um mapa com
     * {@code id} encontrado vira a entidade com as demais chaves vinculadas nela (pela lista branca da classe dela),
     * e um mapa sem {@code id} (ou com um que não existe) vira uma instância nova vinculada. A coleção existente é
     * atualizada com {@code addTo}/{@code removeFrom} (o lado {@code belongsTo} também), sem trocar a coleção persistente.
     */
    private static void bindAssociations(Object target, String name, MetaProperty mp, Class<?> type, Object raw, Map nested) {
        Collection items = raw instanceof Collection ? (Collection) raw : raw == null || raw.toString().trim().isEmpty() ? [] : [raw]
        List wanted = []
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>())
        for (Object it : items) {
            Object item
            if (it instanceof Map && !Gorm.isDomain(it.getClass())) {
                Object id = idOf((Map) it)
                item = id != null ? Gorm.api(type).get(id) : null
                if (item == null) item = type.getDeclaredConstructor().newInstance()
                bind(item, it, nested)
            } else {
                item = resolveAssociation(type, it)
            }
            if (item != null && seen.add(item)) wanted << item
        }
        String suffix = name.capitalize()
        Collection current = (Collection) mp.getProperty(target)
        if (current != null) {
            new ArrayList(current).findAll { Object c -> !seen.contains(c) }.each { InvokerHelper.invokeMethod(target, 'removeFrom' + suffix, it) }
        }
        wanted.each { Object item ->
            if (current == null || !current.any { it.is(item) }) InvokerHelper.invokeMethod(target, 'addTo' + suffix, item)
            current = (Collection) mp.getProperty(target)
        }
    }

    /**
     * Associação to-one recebida como mapa ({@code {"grupo": {"id": 3, "nome": "x"}}}, {@code grupo.id=3&grupo.nome=x}),
     * como o {@code GrailsWebDataBinder}:
     * <ul>
     *   <li>{@code id} encontrado: associa a entidade e vincula nela as demais chaves, pela lista branca da classe
     *       dela ({@code id}, {@code version}, {@code dateCreated}, {@code lastUpdated}, {@code bindable: false} e
     *       propriedades sem setter ficam de fora, como no Grails 7 e no 8.0.2);</li>
     *   <li>{@code id} vazio ou {@code 'null'}: desassocia;</li>
     *   <li>sem {@code id}, ou com um que não existe: vincula as chaves na entidade já associada, ou numa nova.</li>
     * </ul>
     */
    private static void bindToOne(Object target, MetaProperty mp, Class<?> type, Object raw, Map nested) {
        if (!(raw instanceof Map) || Gorm.isDomain(raw.getClass())) {
            mp.setProperty(target, resolveAssociation(type, raw))
            return
        }
        Map m = (Map) raw
        Object id = idOf(m)
        if (id != null) {
            Object found = Gorm.api(type).get(id)
            if (found != null) {
                mp.setProperty(target, found)
                bind(found, m, nested)
                return
            }
        } else if (m.containsKey('id')) {
            mp.setProperty(target, null)
            return
        }
        Object current = mp.getProperty(target)
        if (current == null) {
            current = type.getDeclaredConstructor().newInstance()
            mp.setProperty(target, current)
        }
        bind(current, m, nested)
    }

    /** O {@code id} de um mapa aninhado, ou null se ausente, vazio ou {@code 'null'}. */
    private static Object idOf(Map m) {
        Object id = m.get('id')
        if (id instanceof Collection) id = ((Collection) id) ? ((Collection) id).iterator().next() : null
        if (id == null || id.toString().trim().isEmpty() || id.toString() == 'null') return null
        id
    }

    /**
     * Opções do binding aninhado em {@code prop}: {@code include: ['grupo.nome']} vira {@code include: ['nome']} (o
     * {@code 'grupo.*'} ou só {@code 'grupo'}: a lista branca da classe aninhada) e {@code exclude: ['grupo.nome']}
     * vira {@code exclude: ['nome']}.
     */
    private static Map nestedOptions(String prop, List include, List exclude) {
        String p = prop + '.'
        List inc = include?.collect { it.toString() }?.findAll { it.startsWith(p) }?.collect { it.substring(p.length()) }?.findAll { it != '*' }
        List exc = exclude?.collect { it.toString() }?.findAll { it.startsWith(p) }?.collect { it.substring(p.length()) }
        [include: inc ?: null, exclude: exc ?: []]
    }

    /** {@code include} com {@code prop} ou com um caminho dentro dela ({@code prop.x}, {@code prop.*}). */
    private static boolean included(List include, String n) {
        n in include || include.any { it.toString().startsWith(n + '.') }
    }

    static List<String> getDateFormats() { Conversions.dateFormats }

    static void setDateFormats(List<String> formats) { Conversions.dateFormats = formats }

    static Date parseDate(String s) {
        Conversions.parseDate(s)
    }

    static final Set<String> NEVER_BIND = ['class', 'metaClass', 'properties'] as Set

    /**
     * {@code bindData(target, params, [include: [...], exclude: [...]])}.
     * Mapas aninhados (JSON) ou chaves com ponto ({@code endereco.cidade}) populam
     * propriedades de objetos.
     */
    /** Nunca vinculados em entidades, a menos que listados em {@code include}. */
    static final Set<String> ENTITY_PROTECTED = ['id', 'version', 'dateCreated', 'lastUpdated', 'errors', 'attached'] as Set

    static Object bind(Object target, Object source, Map options = [:]) {
        if (source == null) return target
        Map src = source instanceof Map ? (Map) source : source.properties
        List include = options?.include as List
        List exclude = (options?.exclude ?: []) as List
        boolean entity = Gorm.isDomain(target.getClass())
        String tenantProp = entity ? Gorm.domain(target.getClass()).tenantProperty?.name : null
        // constraint bindable: false (domain classes e command objects), como no Grails; include explícito vence
        Map<String, Map<String, Object>> rules = ConstraintsBuilder.declared(ClassUtils.userClass(target.getClass()))
        for (MetaProperty mp : target.metaClass.properties) {
            String n = mp.name
            if (n in NEVER_BIND || n in exclude || (include && !included(include, n))) continue
            if (entity && n in ENTITY_PROTECTED && !(include && n in include)) continue
            if (n == tenantProp) continue
            if (rules[n]?.bindable == false && !(include && n in include)) continue
            if (!(mp instanceof MetaBeanProperty) || ((MetaBeanProperty) mp).setter == null) continue
            Object raw = src.get(n)
            if ((raw == 'date.struct' || (raw == null && src.containsKey(n + '_year'))) && (mp.type == Date || mp.type == LocalDate || mp.type == LocalDateTime)) {
                // <g:datePicker>: nome_year, nome_month, nome_day [, nome_hour, nome_minute]
                Object date = dateStruct(src, n, mp.type)
                if (date.is(INVALID_DATE)) {
                    // valor do usuário fora do formato ou do calendário: erro de validação no campo, como no Grails
                    mp.setProperty(target, null)
                    recordMismatch(target, n, mp.type, dateStructText(src, n))
                } else {
                    mp.setProperty(target, date)
                }
                continue
            }
            if (raw == null && !src.containsKey(n)) {
                // <g:checkBox> desmarcado envia apenas "_campo"
                if (src.containsKey('_' + n) && (mp.type == Boolean || mp.type == boolean)) mp.setProperty(target, false)
                continue
            }
            Class<?> t = mp.type
            if (raw instanceof MultipartFile) {
                MultipartFile f = (MultipartFile) raw
                if (t == byte[]) {
                    if (!f.empty) mp.setProperty(target, f.bytes)
                } else if (t.isInstance(f)) {
                    mp.setProperty(target, f)
                }
                continue
            }
            if (Gorm.isDomain(t)) {
                bindToOne(target, mp, t, raw, nestedOptions(n, include, exclude))
                continue
            }
            if (entity && Collection.isAssignableFrom(t)) {
                DomainProperty dp = Gorm.domain(ClassUtils.userClass(target.getClass())).persistentProperties[n]
                if (dp != null && (dp.kind == DomainProperty.Kind.ONE_TO_MANY || dp.kind == DomainProperty.Kind.MANY_TO_MANY) && dp.referencedType != null) {
                    bindAssociations(target, n, mp, dp.referencedType, raw, nestedOptions(n, include, exclude))
                    continue
                }
            }
            if (t == String && raw instanceof CharSequence) {
                // como no Grails: trim e string vazia vira null
                String s = raw.toString().trim()
                mp.setProperty(target, s.isEmpty() ? null : s)
                continue
            }
            String format = bindingFormat(target.getClass(), n)
            if (format && raw != null && !(raw instanceof Map)) {
                Object v = raw instanceof Collection ? (((Collection) raw) ? ((Collection) raw).iterator().next() : null) : raw
                if (v == null || v.toString().trim().isEmpty()) { if (!t.primitive) mp.setProperty(target, null); continue }
                if (t.isInstance(v)) { mp.setProperty(target, v); continue }
                try {
                    mp.setProperty(target, formatted(v.toString().trim(), format, t))
                } catch (Exception ignored) {
                    if (!t.primitive) mp.setProperty(target, null)
                    recordMismatch(target, n, t, raw)
                }
                continue
            }
            if (raw instanceof Map && !Map.isAssignableFrom(t) && !isSimple(t) && t != Object) {
                Object nested = mp.getProperty(target) ?: t.getDeclaredConstructor().newInstance()
                bind(nested, raw, nestedOptions(n, include, exclude))
                mp.setProperty(target, nested)
            } else if (raw == null && t.primitive) {
                continue
            } else if (t != Object && isSimple(t) && mismatch(raw, t)) {
                // como no Grails: valor não conversível vira erro typeMismatch (e a propriedade fica null)
                if (!t.primitive) mp.setProperty(target, null)
                recordMismatch(target, n, t, raw)
            } else {
                mp.setProperty(target, t == Object ? raw : bindValue(raw, t))
            }
        }
        target
    }

    /** Data inválida num {@code <g:datePicker>} (o {@link #dateStruct} não lança exceção por entrada do usuário). */
    static final Object INVALID_DATE = new Object()

    /** As partes do {@code <g:datePicker>}; {@link #INVALID_DATE} se não forem números ou não formarem uma data. */
    static Object dateStruct(Map src, String name, Class<?> type) {
        Closure<String> text = { String p ->
            Object v = src.get("${name}_${p}".toString())
            if (v instanceof Collection) v = ((Collection) v) ? ((Collection) v).iterator().next() : null
            v?.toString()?.trim() ?: null
        }
        String y = text('year')
        if (y == null) return null
        List<String> raw = [y, text('month'), text('day'), text('hour'), text('minute')]
        if (raw.any { it != null && !(it ==~ /\d{1,4}/) }) return INVALID_DATE
        int year = y as int
        int month = raw[1] != null ? raw[1] as int : 1, day = raw[2] != null ? raw[2] as int : 1
        int hour = raw[3] != null ? raw[3] as int : 0, minute = raw[4] != null ? raw[4] as int : 0
        if (month < 1 || month > 12 || day < 1 || day > java.time.YearMonth.of(year, month).lengthOfMonth() || hour > 23 || minute > 59) {
            return INVALID_DATE
        }
        if (type == LocalDate) return LocalDate.of(year, month, day)
        if (type == LocalDateTime) return LocalDateTime.of(year, month, day, hour, minute)
        Calendar c = Calendar.instance
        c.clear()
        c.set(year, month - 1, day, hour, minute, 0)
        c.time
    }

    /** O valor rejeitado de um {@code <g:datePicker>} inválido, para a mensagem de erro. */
    private static String dateStructText(Map src, String name) {
        ['year', 'month', 'day', 'hour', 'minute'].collect { src.get("${name}_${it}".toString()) }.findAll { it != null }.join('-')
    }

    private static final Map<List, String> FORMATS = new java.util.concurrent.ConcurrentHashMap<>()

    /** Valor de {@code @BindingFormat} do campo (procurando nas superclasses), ou vazio. */
    static String bindingFormat(Class<?> type, String property) {
        FORMATS.computeIfAbsent([type, property]) {
            for (Class<?> k = type; k != null && k != Object; k = k.superclass) {
                java.lang.reflect.Field f = k.declaredFields.find { it.name == property }
                if (f != null) return f.getAnnotation(grails.databinding.BindingFormat)?.value() ?: ''
            }
            ''
        }
    }

    static Object formatted(String s, String format, Class<?> type) {
        if (type == Date) {
            def fmt = new SimpleDateFormat(format)
            fmt.lenient = false
            return fmt.parse(s)
        }
        def f = java.time.format.DateTimeFormatter.ofPattern(format)
        if (type == LocalDate) return LocalDate.parse(s, f)
        if (type == LocalDateTime) return LocalDateTime.parse(s, f)
        if (type == LocalTime) return LocalTime.parse(s, f)
        if (Number.isAssignableFrom(type) || type.primitive) {
            Number num = new java.text.DecimalFormat(format).parse(s)
            return convert(num.toString(), type)
        }
        convert(s, type)
    }

    /** true se {@code raw} tem conteúdo mas não converte para {@code type}. */
    static boolean mismatch(Object raw, Class<?> type) {
        Object v = raw instanceof Collection ? (((Collection) raw) ? ((Collection) raw).iterator().next() : null) : raw
        if (v == null || type.isInstance(v) || Collection.isAssignableFrom(type)) return false
        String s = v.toString().trim()
        if (s.isEmpty()) return false
        s = Conversions.localNumber(s, type, org.grox.http.CurrentRequest.orNull()?.locale)
        Closure conv = CONVERTERS[type]
        try {
            if (conv != null) conv.call(type == String ? v.toString() : s)
            else if (type.enum) Enum.valueOf((Class<Enum>) type, s)
            return false
        } catch (Exception ignored) {
            return true
        }
    }

    static final Map<Class, Class> WRAPPERS = [(int): Integer, (long): Long, (double): Double, (float): Float,
                                               (boolean): Boolean, (short): Short, (byte): Byte, (char): Character]

    private static void recordMismatch(Object target, String prop, Class<?> type, Object raw) {
        if (!(target instanceof ValidationSupport)) return
        Class<?> owner = ClassUtils.userClass(target.getClass())
        String typeName = (WRAPPERS[type] ?: type).name
        ((ValidationSupport) target).addBindingError(new FieldError(objectName: owner.name, field: prop, rejectedValue: raw,
                codes: ["typeMismatch.${owner.name}.${prop}".toString(), "typeMismatch.${ClassUtils.propertyName(owner)}.${prop}".toString(),
                        "typeMismatch.${prop}".toString(), "typeMismatch.${typeName}".toString(), 'typeMismatch'],
                arguments: [prop, owner.simpleName, raw] as Object[]))
    }
}
