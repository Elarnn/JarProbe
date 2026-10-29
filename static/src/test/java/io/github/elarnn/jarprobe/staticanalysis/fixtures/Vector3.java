package io.github.elarnn.jarprobe.staticanalysis.fixtures;

/** An ordinary class with legitimately short names - ObfuscatedNamesRule must not flag it. */
public class Vector3 {

    double x;
    double y;
    double z;

    Vector3 add(Vector3 other) {
        Vector3 result = new Vector3();
        result.x = x + other.x;
        result.y = y + other.y;
        result.z = z + other.z;
        return result;
    }

    double length() {
        return Math.sqrt(x * x + y * y + z * z);
    }
}
