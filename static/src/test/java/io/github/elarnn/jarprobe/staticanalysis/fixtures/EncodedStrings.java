package io.github.elarnn.jarprobe.staticanalysis.fixtures;

/** Strings for Base64BlobRule. Not executed. */
public class EncodedStrings {

    /** base64 of "http://localhost:8080/jarprobe-fake-exfil?data=fake-token-value&user=fake-user". */
    String encodedUrl() {
        return "aHR0cDovL2xvY2FsaG9zdDo4MDgwL2phcnByb2JlLWZha2UtZXhmaWw/ZGF0YT1mYWtlLXRva2VuLXZhbHVlJnVzZXI9ZmFrZS11c2Vy";
    }

    /** A long class name: base64 alphabet, length a multiple of 4, but it is not base64. */
    String longClassName() {
        return "org/apache/logging/log4j/core/config/plugins/util/PluginBuilderAttribute";
    }
}
