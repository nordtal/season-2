package eu.nordtal.season.stewardagent.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests bounded, UTF-8-safe stderr handling in {@link Pipeline}. */
class PipelineTest {

    @Test
    void invalidUtf8OnStderrDoesNotCrashPipelineAndReplacesMalformedBytes() throws Exception {
        final Pipeline.Result result = Pipeline.run(
                Duration.ofSeconds(10),
                null,
                List.of(List.of("sh", "-c", "printf 'bad \\377\\376 bytes\\n' >&2; exit 2")));

        assertEquals(List.of(2), result.exitCodes());
        assertTrue(result.stderr().contains("bad "), result.stderr());
        assertTrue(result.stderr().contains("\uFFFD"), result.stderr());
    }

    @Test
    void oversizedStderrIsBoundedInsteadOfLoadingUnlimitedHeap() throws Exception {
        final Pipeline.Result result = Pipeline.run(
                Duration.ofSeconds(10),
                null,
                List.of(List.of("sh", "-c", "yes '0123456789abcdef' | head -c 200000 >&2; exit 1")));

        assertEquals(List.of(1), result.exitCodes());
        assertTrue(
                result.stderr().length() <= 66_000,
                "stderr length was " + result.stderr().length());
        assertTrue(result.stderr().contains("truncated"), result.stderr());
        assertFalse(result.stderr().isBlank());
    }
}
