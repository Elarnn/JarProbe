/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.core.*;
import io.github.elarnn.jarprobe.staticanalysis.*;
import org.objectweb.asm.tree.*;
import java.util.*;

/** Correlate indicators within one archive and one exact package, never across nested dependencies. */
public final class ModIntegrityRule implements StaticRule {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Map<String,Archive> archives = new LinkedHashMap<>();
    private static final class Archive {
        final Set<String> entries = new TreeSet<>();
        final Map<String,Signals> packages = new TreeMap<>();
        boolean payload, hidden, tmpAsset;
    }
    private static final class Signals {
        int methods, shortNames;
        boolean socket, incoming, scanReport, sessionReport, modFolders, config, strigoi, crypto;
        boolean webgl, startup, javaw, cmstp, vbs, paste, decode, debugTools;
        boolean process, net, output, write, read, access, refresh, wallet, reflection;
        final Set<String> launchers = new HashSet<>();
        final Set<String> paths = new HashSet<>();
        final Set<String> processClasses = new TreeSet<>();
        String sensitiveClass;
    }
    private static String archive(String location) {
        int i = location.lastIndexOf("!/");
        return i < 0 ? "" : location.substring(0,i);
    }
    private static String pkg(String name) { return name.substring(0,name.lastIndexOf('.')+1); }

    @Override public List<Finding> checkResource(ResourceEntry e) {
        var a = archives.computeIfAbsent(archive(e.location()), ignored -> new Archive());
        if (e.name().equals("fabric.mod.json")) {
            try {
                var root = JSON.readTree(e.content());
                if (root == null) return List.of();
                for (var group : root.path("entrypoints")) {
                    for (var item : group) {
                        String value = item.isTextual() ? item.asText() : item.path("value").asText();
                        if (!value.isBlank()) a.entries.add(value.split("::",2)[0]);
                    }
                }
            } catch (java.io.IOException ignored) { /* FabricModRule reports invalid metadata. */ }
        }
        if (e.content().length >= 131072 && e.name().startsWith("assets/") && e.name().endsWith(".tmp"))
            a.tmpAsset = true;
        if (e.content().length >= 131072 && e.name().matches("(?i).*\\.(tmp|bin|dat|enc)$")) a.payload = true;
        return List.of();
    }

    private static void symbol(Signals s, String raw, String owner) {
        String text = raw.toLowerCase(Locale.ROOT);
        if (text.contains("accesstoken") || text.contains("access_token") || text.contains("refresh_token") || text.contains("refreshtoken")) {
            s.access |= text.contains("accesstoken") || text.contains("access_token");
            s.refresh |= text.contains("refresh");
            s.sensitiveClass = owner;
        }
        if (text.startsWith("scan") || text.startsWith("collect")) {
            for (String id : List.of("lunarclient","featherclient","prismlauncher","badlion","atlauncher","officiallauncher","multimc"))
                if (text.contains(id)) s.launchers.add(id);
        }
    }

    @Override public List<Finding> checkClass(ClassEntry e) {
        var a = archives.computeIfAbsent(archive(e.location()), ignored -> new Archive());
        if (!e.location().endsWith(".class") && !e.location().endsWith("!/DebugProbesKt.bin")) a.hidden = true;
        String owner = e.classNode().name.replace('/','.');
        var s = a.packages.computeIfAbsent(pkg(owner), ignored -> new Signals());
        for (var f : e.classNode().fields) symbol(s,f.name,owner);
        for (var m : e.classNode().methods) {
            if (!m.name.startsWith("<")) {
                s.methods++;
                if (m.name.length() <= 2) s.shortNames++;
            }
            s.scanReport |= m.name.equals("scanAndReport");
            s.sessionReport |= m.name.equals("reportLiveSession");
            s.modFolders |= m.name.equals("collectModFolders");
            symbol(s,m.name,owner);
            for (var insn : m.instructions) {
                if (insn instanceof LdcInsnNode x && x.cst instanceof String text && text.length() <= 1024) {
                    symbol(s,text,owner);
                    String v = text.toLowerCase(Locale.ROOT);
                    s.strigoi |= v.equals("strigoi");
                    s.config |= v.endsWith("config.txt");
                    s.webgl |= v.contains("libwebgl64.jar");
                    s.startup |= v.contains("currentversion\\run") || v.contains("systemd/user") || v.contains("programs\\startup");
                    s.javaw |= v.contains("javaw.exe");
                    s.cmstp |= v.contains("cmstp.exe");
                    s.vbs |= v.endsWith(".vbs");
                    s.paste |= v.contains("pastebin.com/raw/xca3vsip");
                    s.debugTools |= v.contains("wireshark.exe") || v.contains("httpdebuggerui.exe");
                    if (v.contains("mnemonic") && (v.contains("seed") || v.contains("passphrase"))) s.wallet = true;
                    if (v.endsWith("accounts.json") || v.endsWith("accounts_microsoft.json") ||
                            v.endsWith("login data") || v.endsWith("cookies.sqlite") || v.endsWith("wallet.dat")
                            || v.contains("telegram desktop") && v.contains("tdata") || v.contains("local storage") && v.contains("leveldb")) {
                        s.paths.add(v);
                        s.sensitiveClass = owner;
                    }
                }
                if (insn instanceof FieldInsnNode f) symbol(s,f.name,owner);
                if (!(insn instanceof MethodInsnNode call)) continue;
                s.crypto |= call.owner.equals("javax/crypto/Cipher");
                s.decode |= call.owner.equals("java/util/Base64$Decoder") && call.name.equals("decode");
                s.socket |= call.owner.equals("java/net/Socket");
                s.incoming |= call.owner.equals("java/net/Socket") && call.name.equals("getInputStream");
                switch (call.owner+"."+call.name) {
                    case "java/lang/Runtime.exec","java/lang/ProcessBuilder.start" -> {
                        s.process = true;
                        s.processClasses.add(owner);
                    }
                    case "java/net/URL.openConnection","java/net/Socket.<init>","java/net/URL.openStream" -> s.net = true;
                    case "javax/net/ssl/HttpsURLConnection.getOutputStream","javax/net/ssl/SSLSocket.getOutputStream",
                         "java/net/http/HttpClient.send","java/net/http/HttpClient.sendAsync",
                         "java/net/URLConnection.getOutputStream","java/net/HttpURLConnection.getOutputStream",
                         "java/net/Socket.getOutputStream" -> { s.output = true; s.net = true; }
                    case "java/io/FileOutputStream.<init>","java/nio/file/Files.copy","java/nio/file/Files.write" -> s.write = true;
                    case "java/nio/file/Files.readAllBytes","java/nio/file/Files.readString",
                         "java/io/FileInputStream.<init>","java/nio/file/Files.newInputStream" -> s.read = true;
                    case "java/lang/Class.forName","java/lang/reflect/Method.invoke" -> s.reflection = true;
                    default -> { }
                }
            }
        }
        return List.of();
    }

    private static void profile(List<Finding> out,String location,String prefix,String family,String indicators,
                                String en,String ru) {
        out.add(new Finding(Source.STATIC,Category.OBFUSCATION,RiskLevel.HIGH,null,null,
                Lang.t("Possible family or campaign · ","Возможное семейство или кампания · ")+family+" · "+Lang.t(en,ru),
                List.of("hypothesis=FAMILY_PROFILE","family="+family,"method=static-profile","confidence=heuristic",
                        "indicators="+indicators,"package="+prefix,"location="+location)));
    }

    @Override public List<Finding> finish() {
        var out = new ArrayList<Finding>();
        archives.forEach((location,a) -> a.packages.forEach((prefix,s) -> {
            boolean bulk = s.launchers.size() >= 2 && s.access && s.refresh;
            // Profiles are independent of file names and SHA-256. Never present them as exact matches.
            if (bulk && s.output && s.scanReport && s.sessionReport && s.modFolders)
                profile(out,location,prefix,"SilentNet","launcher-sweep+session-report+mod-folders",
                        "Launcher scan, session reporting, mod folder enumeration and network output",
                        "Обход лаунчеров, отчёт о сессии, поиск папок модов и сетевой вывод");
            if (s.config && s.strigoi && s.crypto && s.net)
                profile(out,location,prefix,"STRRAT","config+strigoi+cipher+network",
                        "Configuration marker, cipher and network access", "Маркер конфигурации, шифрование и сеть");
            if (s.webgl && s.startup && s.net && (s.write || s.process))
                profile(out,location,prefix,"Fractureiser","webgl-jar+startup+network",
                        "Loader resource, startup paths and network access", "Ресурс загрузчика, пути автозапуска и сеть");
            if (s.javaw && s.cmstp && s.vbs && s.process && s.write)
                profile(out,location,prefix,"WeedHack","javaw+cmstp+vbs+write+process",
                        "Java relaunch, script and installer markers with file and process APIs",
                        "Признаки перезапуска Java, скрипта и установщика вместе с записью файлов и запуском процессов");
            if (s.paste && s.debugTools && s.net && s.decode)
                profile(out,location,prefix,"Stargazers Minecraft campaign","paste-marker+analysis-tools+decode+network",
                        "Campaign URL marker, analysis tool names, decoding and network access",
                        "Маркер адреса кампании, имена анализаторов, декодирование и сеть");
            boolean stores = s.read && (s.paths.size() >= 2 || s.wallet && !s.paths.isEmpty());
            if (s.output && (bulk || stores)) {
                boolean strong = bulk || s.wallet && s.process;
                out.add(new Finding(Source.STATIC,Category.NETWORK,strong ? RiskLevel.CRITICAL : RiskLevel.HIGH,
                        s.sensitiveClass,null,bulk ?
                        Lang.t("Multiple launcher scans, access and refresh tokens and outbound networking in one package",
                                "В пакете есть обход нескольких лаунчеров, токены доступа и обновления и сетевой вывод") :
                        Lang.t("Multiple credential stores, file reads and outbound networking in one package",
                                "В пакете есть пути к учётным данным, чтение файлов и сетевой вывод"),
                        List.of("hypothesis=STEALER","scope=package","location="+location,"stores="+s.paths.size(),
                                "launcherScans="+s.launchers.size(),"walletSearch="+s.wallet,"transferVerified=false")));
            }
            if (!s.process || !s.net || !s.write || !(a.payload || a.hidden)) return;
            boolean contrast = s.methods >= 6 && s.shortNames * 4 >= 3 * s.methods
                    && a.packages.values().stream().anyMatch(other -> other.methods >= 12 && other.shortNames * 4 < other.methods);
            for (String name : a.entries) {
                if (!pkg(name).equals(prefix) || !s.processClasses.contains(name)) continue;
                boolean foreign = a.entries.stream().anyMatch(other -> !pkg(other).equals(prefix));
                if (!foreign && !contrast && !(s.reflection && s.processClasses.size() >= 2)) continue;
                if (a.tmpAsset && s.socket && s.incoming && s.output && s.reflection && s.processClasses.size() >= 3)
                    profile(out,location,prefix,"SilentNet","mod-entry+tmp-asset+multiple-launchers+socket-io+reflection",
                            "Mod entry point, large temporary asset, multiple process starters, socket I/O and reflection",
                            "Вход мода, крупный временный ресурс, запуск процессов из нескольких классов, сокет и рефлексия");
                out.add(new Finding(Source.STATIC,Category.PROCESS,RiskLevel.HIGH,name,null,
                        Lang.t("Mod entry point starts a process alongside network and file APIs in its package and a large binary resource or hidden class",
                                "Точка входа мода запускает процесс, в пакете есть сеть и запись файлов, в архиве крупный двоичный ресурс или скрытый класс"),
                        List.of("hypothesis=INFECTED_MOD","location="+location,"otherPackage="+foreign,
                                "nameContrast="+contrast,"hiddenClass="+a.hidden,
                                "processClasses="+s.processClasses.size(),"reflection="+s.reflection)));
                break;
            }
        }));
        archives.clear();
        return out;
    }
}
