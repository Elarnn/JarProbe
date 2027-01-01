/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.elarnn.jarprobe.core.Lang;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.BiConsumer;

/** Process files in series so a folder never starts processes or a loader server. */
public final class BatchScan {
    private BatchScan() {}

    public record Row(String file, ScanReport report, String error) {
        public int points() { return report == null ? -1 : report.assessment().score().points(); }
        public String band() { return report == null ? "ERROR" : report.assessment().score().band().name(); }
        public String family() { return report == null ? "—" : report.identification().familyLabel(); }
    }

    public static List<Row> run(List<Path> inputs, BiConsumer<Integer,Integer> progress)
            throws IOException, InterruptedException {
        var rows = new ArrayList<Row>();
        var paths = collect(inputs,rows);
        Scan.Options options = new Scan.Options(Scan.DEFAULT_TIMEOUT,true,null);
        int n = 0;
        progress.accept(n,paths.size());
        for (Path path : paths) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            try {
                rows.add(new Row(path.toString(),Scan.run(path,options),null));
            } catch (IOException | RuntimeException e) {
                rows.add(new Row(path.toString(),null,e.toString()));
            }
            progress.accept(++n,paths.size());
        }
        return sorted(rows);
    }

    /** The highest score first. */
    public static List<Row> sorted(Collection<Row> rows) {
        return rows.stream().sorted(Comparator.comparingInt(Row::points).reversed().thenComparing(Row::file)).toList();
    }

    /** The jars of the folders with everything inside them; what could not be read goes to rows. */
    static SortedSet<Path> collect(List<Path> inputs,List<Row> rows) throws IOException, InterruptedException {
        var paths = new TreeSet<Path>();
        for (Path input : inputs) {
            Path path = input.toAbsolutePath().normalize();
            if (Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)) {
                Files.walkFileTree(path,new SimpleFileVisitor<>() {
                    @Override public FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
                        if (attrs.isRegularFile() && jar(file)) paths.add(file);
                        return Thread.currentThread().isInterrupted() ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                    }
                    @Override public FileVisitResult visitFileFailed(Path file,IOException error) {
                        rows.add(new Row(file.toString(),null,error.toString()));
                        return FileVisitResult.CONTINUE;
                    }
                });
            } else if (jar(path) && Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) paths.add(path);
            else rows.add(new Row(path.toString(),null,Lang.t("Invalid input","Недоступный файл или папка")));
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        }
        if (paths.isEmpty() && rows.isEmpty()) throw new IOException(Lang.t("No JAR files","В папке нет JAR-файлов"));
        return paths;
    }

    private static boolean jar(Path path) {
        return path.getFileName()!=null && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar");
    }

    public static void write(List<Row> rows,Path file) throws IOException {
        for (Row row: rows) if (Files.exists(file) && Files.isSameFile(file,Path.of(row.file())))
            throw new IOException(Lang.t("Cannot overwrite scan input","Нельзя перезаписать проверяемый файл"));
        Files.createDirectories(file.toAbsolutePath().getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(file.toFile(),rows);
    }
}
