package io.github.elarnn.jarprobe.staticanalysis;

import io.github.elarnn.jarprobe.staticanalysis.rules.AnalysisEvasionRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.Base64BlobRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.BlockchainDropRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.DangerousApiCallRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.FabricModRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.ForgeEntryPointRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.ForgeModRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.InvokeDynamicDensityRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.LibraryBloatRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.LocalServerSocketRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.MixinConfigRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.ObfuscatedNamesRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.RuntimeStringRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.SensitivePathRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.StagedPayloadRule;
import io.github.elarnn.jarprobe.staticanalysis.rules.SuspiciousStringRule;

import java.util.List;

/** The default rule set. To add a new rule it is enough to add it to this list. */
public final class DefaultRules {

    private DefaultRules() {
    }

    public static List<StaticRule> create() {
        return List.of(
                new DangerousApiCallRule(),
                new SuspiciousStringRule(),
                new SensitivePathRule(),
                new Base64BlobRule(),
                new StagedPayloadRule(),
                new BlockchainDropRule(),
                new LocalServerSocketRule(),
                new ObfuscatedNamesRule(),
                new InvokeDynamicDensityRule(),
                new RuntimeStringRule(),
                new AnalysisEvasionRule(),
                new FabricModRule(),
                new ForgeModRule(),
                new ForgeEntryPointRule(),
                new MixinConfigRule(),
                new LibraryBloatRule()
        );
    }
}
