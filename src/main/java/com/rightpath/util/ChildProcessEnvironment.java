package com.rightpath.util;

import java.util.Locale;
import java.util.Set;

/**
 * Strips the environment a child process inherits down to what a compiler or
 * interpreter needs to start.
 *
 * <p>Candidate code runs as a child of this server. By default a child inherits
 * every environment variable of the parent, which here includes the database
 * password, the JWT signing secret and cloud credentials, so a one-line
 * {@code print(os.environ)} would leak them. Every process that compiles or
 * runs submitted code must be passed through {@link #scrub(ProcessBuilder)}.</p>
 *
 * <p>This is one layer, not a sandbox: the child still runs as the same OS user
 * with the same network access. Isolating it properly (separate user or
 * container, no network) is still needed.</p>
 */
public final class ChildProcessEnvironment {

    /**
     * Variables kept, compared case-insensitively because Windows names are.
     * The Windows entries are needed for gcc/javac/python to start there at all.
     */
    private static final Set<String> ALLOWED = Set.of(
            "PATH", "HOME", "TMPDIR", "TMP", "TEMP",
            "LANG", "LC_ALL", "LC_CTYPE", "JAVA_HOME",
            "SYSTEMROOT", "WINDIR", "COMSPEC", "PATHEXT", "SYSTEMDRIVE",
            "USERPROFILE", "PROCESSOR_ARCHITECTURE", "NUMBER_OF_PROCESSORS");

    private ChildProcessEnvironment() {
    }

    /** Removes every inherited variable not on the allowlist; returns the same builder. */
    public static ProcessBuilder scrub(ProcessBuilder builder) {
        builder.environment().keySet()
                .removeIf(name -> !ALLOWED.contains(name.toUpperCase(Locale.ROOT)));
        return builder;
    }
}
