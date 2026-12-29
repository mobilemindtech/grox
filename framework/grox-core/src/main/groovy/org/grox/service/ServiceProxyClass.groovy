package org.grox.service

import groovy.transform.CompileStatic
import groovyjarjarasm.asm.ClassWriter
import groovyjarjarasm.asm.Label
import groovyjarjarasm.asm.MethodVisitor
import groovyjarjarasm.asm.Opcodes
import groovyjarjarasm.asm.Type

import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicInteger

/**
 * Gera a subclasse-proxy de um service ({@code UsuarioService$GroxProxy1}), no pacote e no classloader do service:
 * <ul>
 *   <li>método sem interceptador (e fora de ator): chama o mesmo método do alvo direto ({@code invokevirtual});</li>
 *   <li>os demais: {@link ServiceDispatcher#invoke} com o índice do método e os argumentos; no fim da cadeia, o
 *       dispatcher volta ao proxy ({@link ServiceDispatcher.ServiceTarget#call}), que chama o alvo direto.</li>
 * </ul>
 * Substitui o {@code ProxyGenerator} do Groovy, em que cada chamada passava por uma closure, pela
 * {@code ClosureMetaClass} e pelo {@code InvokerHelper} até o alvo (ver docs/benchmark.md).
 */
@CompileStatic
class ServiceProxyClass {

    private static final AtomicInteger SEQ = new AtomicInteger()
    private static final String DISPATCHER = Type.getInternalName(ServiceDispatcher)
    private static final String TARGET_IF = Type.getInternalName(ServiceDispatcher.ServiceTarget)

    /** O proxy, ou null se não der para gerar (sem construtor sem argumentos acessível, outro módulo...). */
    static Object create(Class<?> type, Object target, ServiceDispatcher dispatcher, List<Method> methods, boolean[] direct) {
        try {
            Constructor<?> ctor = type.getDeclaredConstructor()
            if (Modifier.isPrivate(ctor.modifiers) || Modifier.isFinal(type.modifiers)) return null
            for (Method m : methods) if (!accessible(m, type)) return null
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup())
            Class<?> cls = lookup.defineClass(generate(type, methods, direct))
            return lookup.findConstructor(cls, MethodType.methodType(void.class, type, ServiceDispatcher))
                    .invokeWithArguments(target, dispatcher)
        } catch (Throwable ignored) {
            return null
        }
    }

    /** Os tipos da assinatura precisam ser visíveis do pacote do service. */
    private static boolean accessible(Method m, Class<?> type) {
        List<Class<?>> tipos = new ArrayList<Class<?>>(Arrays.asList(m.parameterTypes))
        tipos.add(m.returnType)
        for (Class<?> t : tipos) {
            Class<?> c = t
            while (c.isArray()) c = c.componentType
            if (!c.isPrimitive() && !Modifier.isPublic(c.modifiers) && c.packageName != type.packageName) return false
        }
        true
    }

    static byte[] generate(Class<?> type, List<Method> methods, boolean[] direct) {
        String sup = Type.getInternalName(type)
        String name = sup + '$GroxProxy' + SEQ.incrementAndGet()
        String supDesc = Type.getDescriptor(type)
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            // só há junções com this, int e Object[] nos locais e pilha vazia: nenhum tipo para unir
            @Override
            protected String getCommonSuperClass(String a, String b) { 'java/lang/Object' }
        }
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER | Opcodes.ACC_SYNTHETIC, name, null, sup, [TARGET_IF] as String[])
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, 'grox$target', supDesc, null, null).visitEnd()
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, 'grox$dispatcher', 'L' + DISPATCHER + ';', null, null).visitEnd()

        // construtor: super() e os dois campos
        MethodVisitor c = cw.visitMethod(Opcodes.ACC_PUBLIC, '<init>', '(' + supDesc + 'L' + DISPATCHER + ';)V', null, null)
        c.visitCode()
        c.visitVarInsn(Opcodes.ALOAD, 0)
        c.visitMethodInsn(Opcodes.INVOKESPECIAL, sup, '<init>', '()V', false)
        c.visitVarInsn(Opcodes.ALOAD, 0)
        c.visitVarInsn(Opcodes.ALOAD, 1)
        c.visitFieldInsn(Opcodes.PUTFIELD, name, 'grox$target', supDesc)
        c.visitVarInsn(Opcodes.ALOAD, 0)
        c.visitVarInsn(Opcodes.ALOAD, 2)
        c.visitFieldInsn(Opcodes.PUTFIELD, name, 'grox$dispatcher', 'L' + DISPATCHER + ';')
        c.visitInsn(Opcodes.RETURN)
        c.visitMaxs(0, 0)
        c.visitEnd()

        for (int i = 0; i < methods.size(); i++) {
            Method m = methods.get(i)
            String desc = Type.getMethodDescriptor(m)
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, m.name, desc, null, exceptions(m))
            mv.visitCode()
            Class<?>[] params = m.parameterTypes
            if (direct[i]) {
                mv.visitVarInsn(Opcodes.ALOAD, 0)
                mv.visitFieldInsn(Opcodes.GETFIELD, name, 'grox$target', supDesc)
                int slot = 1
                for (Class<?> p : params) {
                    Type t = Type.getType(p)
                    mv.visitVarInsn(t.getOpcode(Opcodes.ILOAD), slot)
                    slot += t.size
                }
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, sup, m.name, desc, false)
                mv.visitInsn(Type.getType(m.returnType).getOpcode(Opcodes.IRETURN))
            } else {
                mv.visitVarInsn(Opcodes.ALOAD, 0)
                mv.visitFieldInsn(Opcodes.GETFIELD, name, 'grox$dispatcher', 'L' + DISPATCHER + ';')
                push(mv, i)
                push(mv, params.length)
                mv.visitTypeInsn(Opcodes.ANEWARRAY, 'java/lang/Object')
                int slot = 1
                for (int j = 0; j < params.length; j++) {
                    Type t = Type.getType(params[j])
                    mv.visitInsn(Opcodes.DUP)
                    push(mv, j)
                    mv.visitVarInsn(t.getOpcode(Opcodes.ILOAD), slot)
                    box(mv, params[j])
                    mv.visitInsn(Opcodes.AASTORE)
                    slot += t.size
                }
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, DISPATCHER, 'invoke', '(I[Ljava/lang/Object;)Ljava/lang/Object;', false)
                if (m.returnType === void.class) {
                    mv.visitInsn(Opcodes.POP)
                    mv.visitInsn(Opcodes.RETURN)
                } else {
                    unbox(mv, m.returnType)
                    mv.visitInsn(Type.getType(m.returnType).getOpcode(Opcodes.IRETURN))
                }
            }
            mv.visitMaxs(0, 0)
            mv.visitEnd()
        }

        // ServiceTarget.call(int, Object[]): o fim da cadeia, com a chamada direta ao alvo
        MethodVisitor call = cw.visitMethod(Opcodes.ACC_PUBLIC, 'call', '(I[Ljava/lang/Object;)Ljava/lang/Object;', null, null)
        call.visitCode()
        Label padrao = new Label()
        Label[] casos = new Label[methods.size()]
        for (int i = 0; i < casos.length; i++) casos[i] = new Label()
        call.visitVarInsn(Opcodes.ILOAD, 1)
        if (casos.length > 0) call.visitTableSwitchInsn(0, casos.length - 1, padrao, casos)
        for (int i = 0; i < casos.length; i++) {
            Method m = methods.get(i)
            call.visitLabel(casos[i])
            call.visitVarInsn(Opcodes.ALOAD, 0)
            call.visitFieldInsn(Opcodes.GETFIELD, name, 'grox$target', supDesc)
            Class<?>[] params = m.parameterTypes
            for (int j = 0; j < params.length; j++) {
                call.visitVarInsn(Opcodes.ALOAD, 2)
                push(call, j)
                call.visitInsn(Opcodes.AALOAD)
                unbox(call, params[j])
            }
            call.visitMethodInsn(Opcodes.INVOKEVIRTUAL, sup, m.name, Type.getMethodDescriptor(m), false)
            if (m.returnType === void.class) call.visitInsn(Opcodes.ACONST_NULL)
            else box(call, m.returnType)
            call.visitInsn(Opcodes.ARETURN)
        }
        if (casos.length > 0) call.visitLabel(padrao)
        else call.visitInsn(Opcodes.POP)   // sem métodos, o índice ficou na pilha
        call.visitTypeInsn(Opcodes.NEW, 'java/lang/IllegalArgumentException')
        call.visitInsn(Opcodes.DUP)
        call.visitMethodInsn(Opcodes.INVOKESPECIAL, 'java/lang/IllegalArgumentException', '<init>', '()V', false)
        call.visitInsn(Opcodes.ATHROW)
        call.visitMaxs(0, 0)
        call.visitEnd()

        cw.visitEnd()
        cw.toByteArray()
    }

    private static String[] exceptions(Method m) {
        Class<?>[] ex = m.exceptionTypes
        if (ex.length == 0) return null
        String[] r = new String[ex.length]
        for (int i = 0; i < ex.length; i++) r[i] = Type.getInternalName(ex[i])
        r
    }

    private static void push(MethodVisitor mv, int n) {
        if (n <= 5) mv.visitInsn(Opcodes.ICONST_0 + n)
        else if (n <= Byte.MAX_VALUE) mv.visitIntInsn(Opcodes.BIPUSH, n)
        else mv.visitIntInsn(Opcodes.SIPUSH, n)
    }

    /**
     * {@code if}s, não {@code switch} sobre {@code Class} (armadilha do Groovy 6, ver docs/desenvolvimento.md), e com
     * {@code ===}: o {@code ==} entre classes passa pelo runtime do Groovy, mesmo estático.
     */
    private static Class<?> wrapper(Class<?> p) {
        if (p === int.class) return Integer
        if (p === long.class) return Long
        if (p === boolean.class) return Boolean
        if (p === double.class) return Double
        if (p === float.class) return Float
        if (p === char.class) return Character
        if (p === byte.class) return Byte
        if (p === short.class) return Short
        null
    }

    private static void box(MethodVisitor mv, Class<?> p) {
        if (!p.isPrimitive()) return
        Class<?> w = wrapper(p)
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, Type.getInternalName(w), 'valueOf',
                '(' + Type.getDescriptor(p) + ')' + Type.getDescriptor(w), false)
    }

    private static void unbox(MethodVisitor mv, Class<?> p) {
        if (!p.isPrimitive()) {
            if (p !== Object) mv.visitTypeInsn(Opcodes.CHECKCAST, Type.getInternalName(p))
            return
        }
        Class<?> w = wrapper(p)
        mv.visitTypeInsn(Opcodes.CHECKCAST, Type.getInternalName(w))
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, Type.getInternalName(w), p.name + 'Value', '()' + Type.getDescriptor(p), false)
    }
}
