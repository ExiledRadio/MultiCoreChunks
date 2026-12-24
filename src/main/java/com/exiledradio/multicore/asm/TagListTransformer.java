/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.asm;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Makes NBTTagList a {@code DeferredList}: a field for the pending worker job, its getter and setter, and a wait at the
 * start of every method. The field is set before the list is published (through the chunk loader's synchronized pending
 * map) and cleared once the job is done (volatile, so a reader that sees it cleared also sees the entries).
 *
 * <p>Not a mixin: other coremods load NBTTagList before Mixin has prepared its configs (Quark r1.6-179 does while it
 * computes stack frames for ItemStack), and Mixin stops the launch over a target that is already loaded. No frames
 * change: the wait is one static call.
 */
public final class TagListTransformer implements IClassTransformer {

    private static final String LIST = "com/exiledradio/multicore/chunksave/DeferredList";
    private static final String JOB = "Lcom/exiledradio/multicore/chunksave/DeferredSections;";
    private static final String WAITS = "com/exiledradio/multicore/chunksave/DeferredWait";
    private static final String FIELD = "multicore$pending";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !"net.minecraft.nbt.NBTTagList".equals(transformedName)) {
            return bytes;
        }
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM5, writer) {
            private String self;

            @Override
            public void visit(int version, int access, String cName, String signature, String superName, String[] interfaces) {
                self = cName;
                String[] all = java.util.Arrays.copyOf(interfaces, interfaces.length + 1);
                all[interfaces.length] = LIST;
                // The generic signature, where there is one, has to name the same interfaces.
                super.visit(version, access, cName, signature == null ? null : signature + "L" + LIST + ";", superName, all);
            }

            @Override
            public MethodVisitor visitMethod(int access, String mName, String desc, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, mName, desc, signature, exceptions);
                // Not the constructor, and not getId, which reads nothing of the list.
                if ((access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT)) != 0 || mName.startsWith("<") || "()B".equals(desc)) {
                    return mv;
                }
                return new MethodVisitor(Opcodes.ASM5, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        super.visitVarInsn(Opcodes.ALOAD, 0);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, WAITS, "ensure", "(L" + LIST + ";)V", false);
                    }

                    @Override
                    public void visitMaxs(int maxStack, int maxLocals) {
                        super.visitMaxs(Math.max(1, maxStack), maxLocals);
                    }
                };
            }

            @Override
            public void visitEnd() {
                super.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_VOLATILE | Opcodes.ACC_TRANSIENT | Opcodes.ACC_SYNTHETIC,
                        FIELD, JOB, null, null).visitEnd();
                MethodVisitor get = super.visitMethod(Opcodes.ACC_PUBLIC, FIELD, "()" + JOB, null, null);
                get.visitCode();
                get.visitVarInsn(Opcodes.ALOAD, 0);
                get.visitFieldInsn(Opcodes.GETFIELD, self, FIELD, JOB);
                get.visitInsn(Opcodes.ARETURN);
                get.visitMaxs(1, 1);
                get.visitEnd();
                MethodVisitor set = super.visitMethod(Opcodes.ACC_PUBLIC, FIELD, "(" + JOB + ")V", null, null);
                set.visitCode();
                set.visitVarInsn(Opcodes.ALOAD, 0);
                set.visitVarInsn(Opcodes.ALOAD, 1);
                set.visitFieldInsn(Opcodes.PUTFIELD, self, FIELD, JOB);
                set.visitInsn(Opcodes.RETURN);
                set.visitMaxs(2, 2);
                set.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }
}
