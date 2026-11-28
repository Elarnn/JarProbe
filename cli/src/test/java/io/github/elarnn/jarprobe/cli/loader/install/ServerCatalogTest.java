/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli.loader.install;

import io.github.elarnn.jarprobe.cli.loader.LoaderType;
import io.github.elarnn.jarprobe.cli.loader.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 17c: what the official lists say can be installed. The lists here are the fake ones of {@link FakeSource}:
 * Minecraft 1.21.1, 1.21, 1.20.4 and 1.16.5 plus a snapshot, with Fabric, Forge and NeoForge versions for them.
 */
class ServerCatalogTest {

    private FakeSource source;
    private ServerCatalog catalog;

    @BeforeEach
    void start() throws IOException {
        source = new FakeSource();
        source.fillLists();
        Sources sources = source.sources();
        catalog = new ServerCatalog(sources, new Downloads(sources));
    }

    @AfterEach
    void stop() {
        source.close();
    }

    @Test
    void fabricOffersEveryStableReleaseItSupports() throws Exception {
        List<ServerCatalog.Option> options = catalog.options(LoaderType.FABRIC);

        // The newest Minecraft first; 24w40a is a snapshot and 1.21 is not in the Fabric list.
        assertEquals(List.of("1.21.1", "1.20.4", "1.16.5"), minecraft(options));
        // 0.17.0 is not stable: an unstable loader is not offered.
        assertEquals(List.of("0.16.9", "0.15.11"), versions(options.get(0)));
    }

    @Test
    void forgeOffersTheRecommendedBuildBeforeTheLatest() throws Exception {
        List<ServerCatalog.Option> options = catalog.options(LoaderType.FORGE);

        assertEquals(List.of("1.21", "1.20.4"), minecraft(options));
        assertEquals(List.of("51.0.33"), versions(options.get(0)));
        assertEquals(List.of("49.0.38", "49.1.0"), versions(options.get(1)));
    }

    @Test
    void neoForgeReadsItsMavenAndSkipsTheBetas() throws Exception {
        List<ServerCatalog.Option> options = catalog.options(LoaderType.NEOFORGE);

        assertEquals(List.of("1.21.1", "1.20.4"), minecraft(options));
        assertEquals(List.of("21.1.77"), versions(options.get(0)));
        assertEquals(List.of("20.4.237"), versions(options.get(1)));
    }

    @Test
    void theInstallerAddressesComeFromTheOfficialListsAndMavens() throws Exception {
        assertEquals(source.uri("/fabric/fabric-installer-1.0.1.jar"),
                catalog.installer(LoaderType.FABRIC, Version.of("1.21.1"), Version.of("0.16.9")));
        assertEquals(source.uri("/forge/1.20.4-49.0.38/forge-1.20.4-49.0.38-installer.jar"),
                catalog.installer(LoaderType.FORGE, Version.of("1.20.4"), Version.of("49.0.38")));
        assertEquals(source.uri("/neoforge/21.1.77/neoforge-21.1.77-installer.jar"),
                catalog.installer(LoaderType.NEOFORGE, Version.of("1.21.1"), Version.of("21.1.77")));
    }

    @Test
    void withoutAStableFabricInstallerNothingIsOffered() throws Exception {
        source.put("/fabric/installer", "[{\"url\": \"http://x/i.jar\", \"version\": \"1.0.2\", \"stable\": false}]");

        IOException refused = assertThrows(IOException.class,
                () -> catalog.installer(LoaderType.FABRIC, Version.of("1.21.1"), Version.of("0.16.9")));
        assertTrue(refused.getMessage().contains("нет стабильного установщика Fabric"), refused.getMessage());
    }

    @Test
    void aListThatIsNotTheExpectedOneIsAnError() throws Exception {
        source.put("/neoforge/maven-metadata.xml", "<html><body>404</body></html>");
        assertEquals(List.of(), catalog.options(LoaderType.NEOFORGE));

        source.put("/mojang/version_manifest_v2.json", "not json at all");
        Sources sources = source.sources();
        ServerCatalog fresh = new ServerCatalog(sources, new Downloads(sources));
        assertThrows(IOException.class, () -> fresh.options(LoaderType.FABRIC));
    }

    private static List<String> minecraft(List<ServerCatalog.Option> options) {
        return options.stream().map(option -> option.minecraft().toString()).toList();
    }

    private static List<String> versions(ServerCatalog.Option option) {
        return option.loaderVersions().stream().map(Version::toString).toList();
    }
}
