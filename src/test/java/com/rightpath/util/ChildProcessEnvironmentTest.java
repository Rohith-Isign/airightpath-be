package com.rightpath.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

class ChildProcessEnvironmentTest {

    @Test
    void secretsAreRemovedAndPathIsKept() {
        ProcessBuilder builder = new ProcessBuilder("true");
        Map<String, String> env = builder.environment();
        env.put("MYSQL_PASSWORD", "x");
        env.put("JWT_TOKEN", "x");
        env.put("AWS_SECRET_KEY", "x");
        env.put("PATH", "/usr/bin");

        assertSame(builder, ChildProcessEnvironment.scrub(builder));

        assertFalse(env.containsKey("MYSQL_PASSWORD"));
        assertFalse(env.containsKey("JWT_TOKEN"));
        assertFalse(env.containsKey("AWS_SECRET_KEY"));
        assertEquals("/usr/bin", env.get("PATH"));
    }

    @Test
    void onlyAllowlistedNamesSurvive() {
        ProcessBuilder builder = ChildProcessEnvironment.scrub(new ProcessBuilder("true"));
        for (String name : builder.environment().keySet()) {
            String upper = name.toUpperCase(java.util.Locale.ROOT);
            assertTrue(upper.equals("PATH") || upper.equals("HOME") || upper.startsWith("TMP")
                    || upper.equals("TEMP") || upper.startsWith("LC_") || upper.equals("LANG")
                    || upper.equals("JAVA_HOME") || upper.equals("SYSTEMROOT") || upper.equals("WINDIR")
                    || upper.equals("COMSPEC") || upper.equals("PATHEXT") || upper.equals("SYSTEMDRIVE")
                    || upper.equals("USERPROFILE") || upper.equals("PROCESSOR_ARCHITECTURE")
                    || upper.equals("NUMBER_OF_PROCESSORS"),
                    "unexpected variable kept: " + name);
        }
    }
}
