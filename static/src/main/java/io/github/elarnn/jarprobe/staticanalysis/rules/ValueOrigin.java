/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import static org.objectweb.asm.Opcodes.*;

/**
 * Finds the instruction that pushed onto the stack the value used by the call. Goes backwards over
 * a linear section of code, accounting for how much each instruction pops and pushes; through
 * local variables it goes to the last store into them. This is a heuristic without full data-flow
 * analysis: at jumps and rare instructions it stops and returns null.
 */
final class ValueOrigin {

    private static final int MAX_HOPS = 8;

    private ValueOrigin() {
    }

    /**
     * @param consumer the instruction that uses the value
     * @param depth    position of the value on the stack before consumer: 0 - the top
     */
    static AbstractInsnNode of(AbstractInsnNode consumer, int depth) {
        AbstractInsnNode origin = producer(consumer, depth);
        for (int hop = 0; origin != null && hop < MAX_HOPS; hop++) {
            int opcode = origin.getOpcode();
            if (opcode == DUP || opcode == CHECKCAST) {
                origin = producer(origin, 0);
            } else if (opcode == ALOAD) {
                AbstractInsnNode store = lastStore(origin, ((VarInsnNode) origin).var);
                if (store == null) {
                    return origin;
                }
                origin = producer(store, 0);
            } else {
                return origin;
            }
        }
        return origin;
    }

    private static AbstractInsnNode producer(AbstractInsnNode consumer, int depth) {
        int remaining = depth;
        for (AbstractInsnNode insn = consumer.getPrevious(); insn != null; insn = insn.getPrevious()) {
            if (insn.getOpcode() < 0) {
                continue;
            }
            int[] effect = stackEffect(insn);
            if (effect == null) {
                return null;
            }
            int pops = effect[0];
            int pushes = effect[1];
            if (remaining < pushes) {
                return insn;
            }
            remaining += pops - pushes;
        }
        return null;
    }

    private static AbstractInsnNode lastStore(AbstractInsnNode from, int variable) {
        for (AbstractInsnNode insn = from.getPrevious(); insn != null; insn = insn.getPrevious()) {
            if (insn.getOpcode() == ASTORE && ((VarInsnNode) insn).var == variable) {
                return insn;
            }
        }
        return null;
    }

    /** {pops, pushes} in stack slots; null - the instruction is not supported or it is a jump. */
    private static int[] stackEffect(AbstractInsnNode insn) {
        int opcode = insn.getOpcode();
        if (insn instanceof MethodInsnNode call) {
            int sizes = Type.getArgumentsAndReturnSizes(call.desc);
            int arguments = (sizes >> 2) - (opcode == INVOKESTATIC ? 1 : 0);
            return new int[]{arguments, sizes & 3};
        }
        if (insn instanceof InvokeDynamicInsnNode indy) {
            int sizes = Type.getArgumentsAndReturnSizes(indy.desc);
            return new int[]{(sizes >> 2) - 1, sizes & 3};
        }
        if (insn instanceof FieldInsnNode field) {
            int size = Type.getType(field.desc).getSize();
            return switch (opcode) {
                case GETSTATIC -> new int[]{0, size};
                case PUTSTATIC -> new int[]{size, 0};
                case GETFIELD -> new int[]{1, size};
                default -> new int[]{1 + size, 0};
            };
        }
        if (insn instanceof LdcInsnNode ldc) {
            return new int[]{0, ldc.cst instanceof Long || ldc.cst instanceof Double ? 2 : 1};
        }
        if (insn instanceof VarInsnNode) {
            return switch (opcode) {
                case ILOAD, FLOAD, ALOAD -> new int[]{0, 1};
                case LLOAD, DLOAD -> new int[]{0, 2};
                case ISTORE, FSTORE, ASTORE -> new int[]{1, 0};
                case LSTORE, DSTORE -> new int[]{2, 0};
                default -> null;
            };
        }
        if (insn instanceof TypeInsnNode) {
            return opcode == NEW ? new int[]{0, 1} : new int[]{1, 1};
        }
        if (insn instanceof IntInsnNode) {
            return opcode == NEWARRAY ? new int[]{1, 1} : new int[]{0, 1};
        }
        if (insn instanceof IincInsnNode) {
            return new int[]{0, 0};
        }
        if (insn instanceof InsnNode) {
            return switch (opcode) {
                case ACONST_NULL, ICONST_M1, ICONST_0, ICONST_1, ICONST_2, ICONST_3, ICONST_4, ICONST_5,
                     FCONST_0, FCONST_1, FCONST_2 -> new int[]{0, 1};
                case LCONST_0, LCONST_1, DCONST_0, DCONST_1 -> new int[]{0, 2};
                case DUP -> new int[]{1, 2};
                case POP -> new int[]{1, 0};
                case POP2 -> new int[]{2, 0};
                case AALOAD, IALOAD, BALOAD, CALOAD, SALOAD, FALOAD -> new int[]{2, 1};
                case AASTORE, IASTORE, BASTORE, CASTORE, SASTORE, FASTORE -> new int[]{3, 0};
                case ARRAYLENGTH -> new int[]{1, 1};
                default -> null;
            };
        }
        return null;
    }
}
