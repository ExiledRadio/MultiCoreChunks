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
 * Every class's reads and writes of {@code World.captureBlockSnapshots} and {@code World.capturedBlockSnapshots}
 * become calls to {@link SnapshotFields} (same stack effect, so no frames change). Classes that never name them pass
 * through untouched.
 */
public final class SnapshotTransformer implements IClassTransformer {

    private static final String HOLDER = "com/exiledradio/multicore/asm/SnapshotFields";
    private static final String WORLD = "Lnet/minecraft/world/World;";
    private static final String LIST = "Ljava/util/ArrayList;";
    private static final byte[] FLAG = "captureBlockSnapshots".getBytes();
    private static final byte[] LIST_NAME = "capturedBlockSnapshots".getBytes();

    static long transformed;


    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        // OTG's chunk generator: RLTweaker patches out its write of the flag by finding that PUTFIELD, and its
        // transformer can run after this one (OTG then failed to load).
        if (bytes == null || transformedName.startsWith("com.exiledradio.multicore.asm.") || transformedName.startsWith("com.pg85.otg.")
                || (indexOf(bytes, FLAG) < 0 && indexOf(bytes, LIST_NAME) < 0)) {
            return bytes;
        }
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(0);
        final boolean[] changed = {false};
        reader.accept(new ClassVisitor(Opcodes.ASM5, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String mName, String desc, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM5, super.visitMethod(access, mName, desc, signature, exceptions)) {
                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fName, String fDesc) {
                        if ("captureBlockSnapshots".equals(fName) && "Z".equals(fDesc)) {
                            if (opcode == Opcodes.GETFIELD) {
                                changed[0] = true;
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, HOLDER, "capture", "(" + WORLD + ")Z", false);
                                return;
                            }
                            if (opcode == Opcodes.PUTFIELD) {
                                changed[0] = true;
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, HOLDER, "setCapture", "(" + WORLD + "Z)V", false);
                                return;
                            }
                        } else if ("capturedBlockSnapshots".equals(fName) && LIST.equals(fDesc)) {
                            if (opcode == Opcodes.GETFIELD) {
                                changed[0] = true;
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, HOLDER, "captured", "(" + WORLD + ")" + LIST, false);
                                return;
                            }
                            if (opcode == Opcodes.PUTFIELD) {
                                changed[0] = true;
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, HOLDER, "setCaptured", "(" + WORLD + LIST + ")V", false);
                                return;
                            }
                        }
                        super.visitFieldInsn(opcode, owner, fName, fDesc);
                    }
                };
            }
        }, 0);
        if (!changed[0]) {
            return bytes;
        }
        transformed++;
        return writer.toByteArray();
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0, n = hay.length - needle.length; i <= n; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
