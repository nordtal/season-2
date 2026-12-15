package eu.nordtal.season.steward.backup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Generates an age X25519 keypair by invoking {@code age-keygen}. */
public final class AgeKeygen {

    private static final String PUBLIC_PREFIX = "# public key: ";
    private static final String SECRET_PREFIX = "AGE-SECRET-KEY-1";
    private static final long TIMEOUT_SECONDS = 15;

    private AgeKeygen() {}

    /** Generates a fresh age keypair; replaceable in tests. */
    @FunctionalInterface
    public interface Generator {

        KeyPair generate();
    }

    /** An age public recipient and its matching private identity. */
    public record KeyPair(String recipient, String identity) {

        /** Keeps the private identity out of logs. */
        @Override
        public String toString() {
            return "KeyPair[" + recipient + "]";
        }
    }

    /** Runs {@code age-keygen} and parses its public recipient and private identity. */
    public static KeyPair generate() {
        java.nio.file.Path outputFile = null;
        try {
            outputFile = java.nio.file.Files.createTempFile("age-keygen-", ".out");
            final Process process = new ProcessBuilder("age-keygen")
                    .redirectErrorStream(true)
                    .redirectOutput(outputFile.toFile())
                    .start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("age-keygen timed out");
            }
            final String output = java.nio.file.Files.readString(outputFile, StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                throw new IllegalStateException("age-keygen failed with exit " + process.exitValue() + ": " + output);
            }
            return parse(output);
        } catch (final IOException failure) {
            throw new IllegalStateException("age-keygen could not run: " + failure.getMessage(), failure);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("age-keygen interrupted", interrupted);
        } finally {
            if (outputFile != null) {
                try {
                    java.nio.file.Files.deleteIfExists(outputFile);
                } catch (final IOException ignored) {
                    // Best-effort cleanup of temp output.
                }
            }
        }
    }

    static KeyPair parse(final String output) {
        String recipient = null;
        String identity = null;
        for (final String raw : output.lines().toList()) {
            final String line = raw.strip();
            if (line.startsWith(PUBLIC_PREFIX)) {
                recipient = line.substring(PUBLIC_PREFIX.length()).strip();
            } else if (line.startsWith(SECRET_PREFIX)) {
                identity = line;
            }
        }
        if (recipient == null || !recipient.startsWith("age1") || identity == null) {
            throw new IllegalStateException("age-keygen output did not contain an age keypair");
        }
        return new KeyPair(recipient, identity);
    }
}
