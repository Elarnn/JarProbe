/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.objectweb.asm.Opcodes.*;

/** In-memory instruction graphs only. No classes are emitted or loaded. */
class FlowRuleTest {
    private final ClassEntry entry = new ClassEntry("a.jar!/Example.class",new ClassNode());
    private final MethodNode method = new MethodNode(ACC_STATIC,"example","()V",null,null);
    private final InsnList code = method.instructions;
    FlowRuleTest() {
        entry.classNode().name = "Example";
        entry.classNode().methods.add(method);
        method.maxStack = 8;
        method.maxLocals = 2;
    }
    private void call(int op,String owner,String name,String desc) {
        code.add(new MethodInsnNode(op,owner,name,desc,false));
    }
    private void path(String name) {
        code.add(new LdcInsnNode(name));
        code.add(new InsnNode(ACONST_NULL));
        call(INVOKESTATIC,"java/nio/file/Path","of","(Ljava/lang/String;[Ljava/lang/String;)Ljava/nio/file/Path;");
    }
    private void send(String name, boolean replace, boolean local) {
        path(name);
        call(INVOKESTATIC,"java/nio/file/Files","readAllBytes","(Ljava/nio/file/Path;)[B");
        code.add(new VarInsnNode(ASTORE,0));
        if (replace) {
            code.add(new InsnNode(ACONST_NULL));
            code.add(new VarInsnNode(ASTORE,0));
        }
        code.add(new InsnNode(ACONST_NULL));
        if (!local) call(INVOKEVIRTUAL,"javax/net/ssl/SSLSocket","getOutputStream","()Ljava/io/OutputStream;");
        code.add(new VarInsnNode(ALOAD,0));
        call(INVOKEVIRTUAL,"java/io/OutputStream","write","([B)V");
        code.add(new InsnNode(RETURN));
    }
    private void remoteClass(boolean replace) {
        code.add(new InsnNode(ACONST_NULL));
        call(INVOKEVIRTUAL,"java/net/URL","openStream","()Ljava/io/InputStream;");
        call(INVOKEVIRTUAL,"java/io/InputStream","readAllBytes","()[B");
        code.add(new VarInsnNode(ASTORE,0));
        code.add(new InsnNode(ACONST_NULL));
        if (replace) code.add(new InsnNode(ACONST_NULL)); else code.add(new VarInsnNode(ALOAD,0));
        call(INVOKEVIRTUAL,"java/lang/invoke/MethodHandles$Lookup","defineClass","([B)Ljava/lang/Class;");
        code.add(new InsnNode(POP));
        code.add(new InsnNode(RETURN));
    }
    @Test void remoteClassBytes() {
        remoteClass(false);
        assertTrue(new FlowRule().checkClass(entry).getFirst().evidence().contains("chain=NETWORK_CLASS"));
    }
    @Test void independentClassBytes() {
        remoteClass(true);
        assertTrue(new FlowRule().checkClass(entry).isEmpty());
    }
    @Test void linkedSecret() {
        send("launcher_accounts.json",false,false);
        assertTrue(new FlowRule().checkClass(entry).getFirst().evidence().contains("chain=SECRET_SEND"));
    }
    @Test void zipStreamToNetwork() {
        send("launcher_accounts.json",false,false);
        var write = code.getLast().getPrevious();
        var socket = write.getPrevious().getPrevious();
        code.insertBefore(socket.getPrevious(),new TypeInsnNode(NEW,"java/util/zip/ZipOutputStream"));
        code.insertBefore(socket.getPrevious(),new InsnNode(DUP));
        code.insert(socket,new MethodInsnNode(INVOKESPECIAL,"java/util/zip/ZipOutputStream","<init>","(Ljava/io/OutputStream;)V",false));
        ((MethodInsnNode)write).owner = "java/util/zip/ZipOutputStream";
        assertTrue(new FlowRule().checkClass(entry).getFirst().evidence().contains("chain=SECRET_SEND"));
    }
    @Test void overwrittenBuffer() {
        send("launcher_accounts.json",true,false);
        assertTrue(new FlowRule().checkClass(entry).isEmpty());
    }
    @Test void localBackup() {
        send("launcher_accounts.json",false,true);
        assertTrue(new FlowRule().checkClass(entry).isEmpty());
    }
    @Test void ordinaryData() {
        send("options.json",false,false);
        assertTrue(new FlowRule().checkClass(entry).isEmpty());
    }
    private void download(boolean same) {
        path("example");
        code.add(new VarInsnNode(ASTORE,0));
        code.add(new InsnNode(ACONST_NULL));
        call(INVOKEVIRTUAL,"java/net/URL","openStream","()Ljava/io/InputStream;");
        code.add(new VarInsnNode(ALOAD,0));
        code.add(new InsnNode(ACONST_NULL));
        call(INVOKESTATIC,"java/nio/file/Files","copy","(Ljava/io/InputStream;Ljava/nio/file/Path;[Ljava/nio/file/CopyOption;)J");
        code.add(new InsnNode(POP2));
        code.add(new InsnNode(ACONST_NULL));
        if (same) code.add(new VarInsnNode(ALOAD,0)); else path("unrelated");
        call(INVOKEINTERFACE,"java/nio/file/Path","toString","()Ljava/lang/String;");
        call(INVOKEVIRTUAL,"java/lang/Runtime","exec","(Ljava/lang/String;)Ljava/lang/Process;");
        code.add(new InsnNode(POP));
        code.add(new InsnNode(RETURN));
    }
    @Test void linkedDownload() {
        download(true);
        assertTrue(new FlowRule().checkClass(entry).getFirst().evidence().contains("chain=DOWNLOAD_EXEC"));
    }
    @Test void separatePaths() {
        download(false);
        assertTrue(new FlowRule().checkClass(entry).isEmpty());
    }
}
