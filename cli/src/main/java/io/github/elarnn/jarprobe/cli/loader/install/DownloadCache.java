/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.cli.loader.JavaRuntimes;
import io.github.elarnn.jarprobe.cli.loader.ServerTemplate;
import io.github.elarnn.jarprobe.cli.loader.TemplateLibrary;
import io.github.elarnn.jarprobe.core.Lang;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * What JarProbe downloaded and can download again: servers, Minecraft clients and the Javas for the servers.
 * Servers the user prepared themselves lie in the same library; they are never listed and never deleted here.
 */
public final class DownloadCache {

    public enum Kind { SERVER, CLIENT, JAVA, LEFTOVER }

    public record Item(Kind kind, Path dir, String title, long bytes) {
    }

    private static final String TRASH = ".jarprobe-delete-";
    private static final List<String> UNFINISHED = List.of(".jarprobe-install-", ".client-", ".jarprobe-java-");
    /** A younger folder may belong to a download that another JarProbe is running right now. */
    private static final Duration ABANDONED = Duration.ofHours(1);

    private final List<Path> libraries;
    private final Path clients;
    private final Path javas;

    public DownloadCache(List<Path> libraries, Path clients, Path javas) {
        this.libraries = libraries.stream().map(path -> path.toAbsolutePath().normalize()).distinct().toList();
        this.clients = clients.toAbsolutePath().normalize();
        this.javas = javas.toAbsolutePath().normalize();
    }

    /** @param library the template library chosen in the window; null - only the default one */
    public static DownloadCache of(Path library) {
        Path standard = TemplateLibrary.defaultDir();
        return new DownloadCache(library == null ? List.of(standard) : List.of(standard, library),
                ClientInstaller.cache(), JavaRuntimes.managedDir());
    }

    public List<Item> list() throws IOException {
        List<Item> items = new ArrayList<>();
        List<Item> leftovers = new ArrayList<>();
        for (Path library : libraries) {
            for (Path dir : folders(library, leftovers)) {
                if (ServerInstaller.installed(dir)) {
                    items.add(item(Kind.SERVER, dir, ServerTemplate.describe(dir).map(ServerTemplate.Info::title)
                            .orElse(dir.getFileName().toString())));
                }
            }
        }
        for (Path root : List.of(clients, clients.resolve(ClientInstaller.WINDOWS_DIR))) {
            for (Path dir : folders(root, leftovers)) {
                if (dir.getFileName().toString().startsWith("fabric-")) {
                    items.add(item(Kind.CLIENT, dir, clientTitle(dir) + (root.equals(clients) ? "" : " · Windows")));
                }
            }
        }
        for (Path dir : folders(javas, leftovers)) {
            // JarProbe itself may run on this Java.
            if (dir.getFileName().toString().matches("[0-9]+")
                    && !Path.of(System.getProperty("java.home")).toRealPath().startsWith(dir.toRealPath())) {
                items.add(item(Kind.JAVA, dir, "Java " + dir.getFileName() + " (Eclipse Temurin)"));
            }
        }
        items.addAll(leftovers);
        return items;
    }

    /**
     * Deletes one downloaded folder. It is moved aside first: if a running program holds it, the move fails and the
     * folder stays whole, and a deletion cut short leaves no half of a server for the next scan to pick.
     */
    public void delete(Item item) throws IOException {
        if (!Files.exists(item.dir(), LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (item.kind() == Kind.LEFTOVER) {
            ServerInstaller.deleteTree(item.dir());
            return;
        }
        Path trash = Files.createTempDirectory(item.dir().getParent(), TRASH);
        try {
            Files.move(item.dir(), trash.resolve(item.dir().getFileName()));
        } catch (IOException e) {
            Files.delete(trash);
            throw new IOException(Lang.t("the folder is in use: ", "папка занята: ") + item.dir(), e);
        }
        ServerInstaller.deleteTree(trash);
    }

    /** The ordinary subfolders, without links; what an interrupted install or deletion left goes to leftovers. */
    private static List<Path> folders(Path root, List<Item> leftovers) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<Path> folders = new ArrayList<>();
        List<Path> children;
        try (Stream<Path> list = Files.list(root)) {
            children = list.sorted().toList();
        }
        for (Path child : children) {
            BasicFileAttributes attrs = Files.readAttributes(child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isDirectory() || attrs.isOther()) {
                continue;
            }
            String name = child.getFileName().toString();
            if (name.startsWith(TRASH) || UNFINISHED.stream().anyMatch(name::startsWith)) {
                if (name.startsWith(TRASH)
                        || attrs.lastModifiedTime().toInstant().isBefore(Instant.now().minus(ABANDONED))) {
                    leftovers.add(item(Kind.LEFTOVER, child, name));
                }
            } else {
                folders.add(child);
            }
        }
        return folders;
    }

    private static String clientTitle(Path dir) throws IOException {
        Path info = dir.resolve("client.info");
        List<String> lines = Files.isRegularFile(info) ? Files.readAllLines(info) : List.of();
        return lines.size() < 2 ? dir.getFileName().toString()
                : "Fabric " + lines.get(1) + Lang.t(" for Minecraft ", " для Minecraft ") + lines.get(0);
    }

    private static Item item(Kind kind, Path dir, String title) throws IOException {
        long[] bytes = {0};
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) {
                return attrs.isOther() ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) {
                bytes[0] += attrs.size();
                return FileVisitResult.CONTINUE;
            }
        });
        return new Item(kind, dir, title, bytes[0]);
    }
}
