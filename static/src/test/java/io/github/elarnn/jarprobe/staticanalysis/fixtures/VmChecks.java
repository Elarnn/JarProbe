package io.github.elarnn.jarprobe.staticanalysis.fixtures;

/** Strings and calls for AnalysisEvasionRule. Not executed. */
public class VmChecks {

    private static final String[] BLACKLIST = {"vmware", "vbox", "qemu"};

    /** Markers and a property read in one method. */
    boolean osLooksLikeVm() {
        String os = System.getProperty("os.name");
        return os.toLowerCase().contains("virtualbox") || os.contains("Xen");
    }

    /** The blacklist lives in a field, the property read is elsewhere: found at class scope. */
    boolean vendorInBlacklist() {
        String vendor = System.getProperty("java.vm.vendor");
        for (String word : BLACKLIST) {
            if (vendor.contains(word)) {
                return true;
            }
        }
        return false;
    }

    /** Analyzer names next to a process listing. */
    ProcessBuilder analyzerRunning() {
        String tool = "Wireshark.exe";
        return new ProcessBuilder("tasklist", "/fi", "imagename eq " + tool);
    }

    /** A property read without a marker of its own: counted too, because the class holds a whole blacklist. */
    String javaVersion() {
        return System.getProperty("java.version");
    }
}
