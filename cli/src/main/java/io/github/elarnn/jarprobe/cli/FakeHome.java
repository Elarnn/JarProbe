package io.github.elarnn.jarprobe.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The home folder of a sandbox: fake personal data under the names stealers look for, the Docker container and the
 * guest of VirtualBox get the same. Nothing of the real machine is copied - every file is made here and says that it
 * is fake.
 */
final class FakeHome {

    static final String MARKER = "JARPROBE-FAKE";

    private FakeHome() {
    }

    static void create(Path home) throws IOException {
        String token = MARKER + "-DISCORD-TOKEN-not-a-real-token";
        write(home, ".config/discord/Local Storage/leveldb/000005.ldb", "_https://discord.com\u0000token\"" + token + "\"");
        write(home, "AppData/Roaming/discord/Local Storage/leveldb/000005.ldb", "_https://discord.com\u0000token\"" + token + "\"");
        write(home, ".config/google-chrome/Default/Login Data", MARKER + " fake Chromium login database");
        write(home, ".config/google-chrome/Local State", "{\"os_crypt\":{\"encrypted_key\":\"" + MARKER + "\"}}");
        write(home, "AppData/Local/Google/Chrome/User Data/Default/Login Data", MARKER + " fake Chromium login database");
        write(home, "AppData/Local/Google/Chrome/User Data/Local State", "{\"os_crypt\":{\"encrypted_key\":\"" + MARKER + "\"}}");
        write(home, ".mozilla/firefox/jarprobe.default-release/logins.json", "{\"logins\":[],\"note\":\"" + MARKER + "\"}");
        write(home, "AppData/Roaming/Mozilla/Firefox/Profiles/jarprobe.default-release/logins.json",
                "{\"logins\":[],\"note\":\"" + MARKER + "\"}");
        write(home, ".minecraft/launcher_accounts.json", "{\"accounts\":{},\"note\":\"" + MARKER + "\"}");
        write(home, "AppData/Roaming/.minecraft/launcher_accounts.json", "{\"accounts\":{},\"note\":\"" + MARKER + "\"}");
        write(home, ".ssh/id_ed25519", "-----BEGIN " + MARKER + " KEY-----\nnot a key\n-----END " + MARKER + " KEY-----\n");
        write(home, "README-JARPROBE.txt", "Это фейковая домашняя папка песочницы JarProbe: все файлы здесь "
                + "поддельные, настоящих данных в ней нет.\n");
    }

    private static void write(Path home, String relative, String content) throws IOException {
        Path file = home.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
