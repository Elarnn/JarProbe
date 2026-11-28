/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import io.github.elarnn.jarprobe.core.Lang;

/** Final verdict for the jar, in ascending order of danger. */
public enum Verdict {
    CLEAN("No threats found", "Угроз не найдено"),
    REVIEW("Worth checking", "Есть что проверить"),
    SUSPICIOUS("Suspicious", "Подозрительно"),
    DANGEROUS("Dangerous", "Опасно");

    private final String english;
    private final String russian;

    Verdict(String english, String russian) {
        this.english = english;
        this.russian = russian;
    }

    public String title() {
        return Lang.t(english, russian);
    }
}
