/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.core.Lang;

import java.net.URI;
import java.nio.file.Path;
import java.util.Locale;

/**
 * A Java that JarProbe will download when the machine has none that the server needs - everything the user has to
 * see before they agree: the version, the exact archive, its host and size, and where it will be unpacked.
 *
 * Nothing is downloaded while this is only being shown.
 *
 * @param major   the major version: 17, 21, 25
 * @param archive the archive of Eclipse Temurin, as the Adoptium API names it
 * @param bytes   its size; -1 - not published
 * @param sha256  the checksum the Adoptium API publishes for the archive
 * @param release the name of the build, «jdk-21.0.13+9»
 * @param target  the folder the Java is unpacked into
 */
public record JavaDownload(int major, URI archive, long bytes, String sha256, String release, Path target) {

    public String host() {
        return archive.getHost();
    }

    /** «49,1 МБ» or «размер не указан». */
    public String size() {
        if (bytes < 0) {
            return Lang.t("size not given", "размер не указан");
        }
        return InstallPlan.megabytes(bytes);
    }

    /** What the dialog and the console show before the download starts. */
    public String line() {
        return "Java " + major + " (Eclipse Temurin " + release + "): " + archive + " (" + size() + Lang.t(", host "
                + host() + ", https only, the sha256 checksum is checked) - it is unpacked into "
                + target.toAbsolutePath() + " and stays there for the next checks", ", хост "
                + host() + ", только https, контрольная сумма sha256 сверяется) — будет распакована в "
                + target.toAbsolutePath() + " и останется там для следующих проверок");
    }
}
