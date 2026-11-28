/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.staticanalysis.rules;

import io.github.elarnn.jarprobe.core.Finding;
import io.github.elarnn.jarprobe.core.Libraries.Library;
import io.github.elarnn.jarprobe.core.RiskLevel;
import io.github.elarnn.jarprobe.staticanalysis.ClassEntry;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How much of the jar is somebody else's code. The package list comes from the configuration. */
class LibraryBloatRuleTest {

    private static final List<Library> FAKE = List.of(new Library("fake.lib.", "Фейковая библиотека"));

    @Test
    void anArchiveMadeOfLibrariesBecomesANote() {
        LibraryBloatRule rule = new LibraryBloatRule(FAKE);
        feed(rule, "fake.lib.Class", 900);
        feed(rule, "a.mod.Class", 100);

        List<Finding> findings = rule.finish();

        assertEquals(1, findings.size(), findings.toString());
        Finding bloat = findings.get(0);
        assertEquals(RiskLevel.INFO, bloat.risk());
        assertEquals("библиотечные классы", evidence(bloat, "bloat="));
        assertEquals("900", evidence(bloat, "libraryClasses="));
        assertEquals("1000", evidence(bloat, "totalClasses="));
        assertEquals("Фейковая библиотека: 900", evidence(bloat, "library="));
        // finish() forgets what was counted: the same scanner goes on to the next jar.
        assertTrue(rule.finish().isEmpty());
    }

    @Test
    void aSmallJarAndAJarWithItsOwnCodeAreNotANote() {
        LibraryBloatRule small = new LibraryBloatRule(FAKE);
        feed(small, "fake.lib.Class", LibraryBloatRule.MIN_CLASSES - 50);
        feed(small, "a.mod.Class", 40);
        assertTrue(small.finish().isEmpty());

        LibraryBloatRule own = new LibraryBloatRule(FAKE);
        feed(own, "fake.lib.Class", 500);
        feed(own, "a.mod.Class", 500);
        assertTrue(own.finish().isEmpty());
    }

    @Test
    void anArchiveThatIsEntirelyOneLibraryIsTheLibraryItself() {
        LibraryBloatRule rule = new LibraryBloatRule(FAKE);
        feed(rule, "fake.lib.Class", 465);

        List<Finding> findings = rule.finish();

        assertEquals(1, findings.size(), findings.toString());
        assertEquals("Фейковая библиотека", evidence(findings.get(0), "self="));
        assertEquals("465", evidence(findings.get(0), "totalClasses="));

        // A handful of classes is not enough to say what the archive is.
        LibraryBloatRule tiny = new LibraryBloatRule(FAKE);
        feed(tiny, "fake.lib.Class", LibraryBloatRule.MIN_SELF_CLASSES - 1);
        assertTrue(tiny.finish().isEmpty());
    }

    private static void feed(LibraryBloatRule rule, String prefix, int count) {
        for (int i = 0; i < count; i++) {
            assertTrue(rule.checkClass(entry(prefix + i)).isEmpty());
        }
    }

    /** An empty class with the given binary name: the rule only looks at the name. */
    private static ClassEntry entry(String className) {
        String internal = className.replace('.', '/');
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        writer.visitEnd();

        ClassNode classNode = new ClassNode();
        new org.objectweb.asm.ClassReader(writer.toByteArray()).accept(classNode, 0);
        return new ClassEntry("mod.jar!/" + internal + ".class", classNode);
    }

    private static String evidence(Finding finding, String prefix) {
        return finding.evidence().stream().filter(e -> e.startsWith(prefix))
                .map(e -> e.substring(prefix.length())).findFirst().orElse(null);
    }
}
