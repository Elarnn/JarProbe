/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.agent.boot;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;

/**
 * Shifted time for testing code that "sleeps" until a certain date. Lives on the bootstrap
 * classpath, so mod classes (of any loader) can call it after
 * TimeShiftTransformer redirects calls to System.currentTimeMillis, Instant.now, etc. to it.
 *
 * The shift is a constant addition in milliseconds: time still moves forward, it is just moved
 * into the future. This way code waiting for a date fires, while code measuring intervals does not hang.
 */
public final class TimeProvider {

    private static volatile long offsetMillis;

    private TimeProvider() {
    }

    public static void setOffsetMillis(long offset) {
        offsetMillis = offset;
    }

    public static boolean isActive() {
        return offsetMillis != 0;
    }

    public static long currentTimeMillis() {
        return System.currentTimeMillis() + offsetMillis;
    }

    public static Instant instantNow() {
        return Instant.now().plusMillis(offsetMillis);
    }

    public static LocalDate localDateNow() {
        return LocalDate.now(shiftedClock());
    }

    public static LocalDateTime localDateTimeNow() {
        return LocalDateTime.now(shiftedClock());
    }

    public static ZonedDateTime zonedDateTimeNow() {
        return ZonedDateTime.now(shiftedClock());
    }

    /** System clock shifted by offset, so that LocalDate.now and the like also "travel" into the future. */
    private static Clock shiftedClock() {
        return Clock.offset(Clock.systemDefaultZone(), Duration.ofMillis(offsetMillis));
    }
}
