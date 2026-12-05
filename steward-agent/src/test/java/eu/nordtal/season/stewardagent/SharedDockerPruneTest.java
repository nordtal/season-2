package eu.nordtal.season.stewardagent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.stewardagent.docker.Containers;
import eu.nordtal.season.stewardagent.docker.Docker;
import eu.nordtal.season.stewardagent.docker.DockerSocket;
import eu.nordtal.season.stewardagent.topology.ComposeTopology;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Tests that a stack on a shared Docker host never prunes the images and build cache of other stacks. */
class SharedDockerPruneTest {

    private final Compose compose =
            new Compose(Path.of("/app/compose.yml"), Path.of("/does/not/exist/.env"), Path.of("/app"), "nordtal-s2");

    @Test
    void aSharedHostSkipsThePruneWithoutAskingTheDaemon() {
        assertEquals(
                "Docker is shared with other stacks", stack(true).pruneImages().failure());
    }

    @Test
    void anOwnHostAsksTheDaemonToPrune() {
        assertNotEquals(
                "Docker is shared with other stacks", stack(false).pruneImages().failure());
    }

    private LocalStack stack(final boolean sharedDocker) {
        final Docker docker = new Docker(
                new DockerSocket(Path.of("/does/not/exist.sock"), Duration.ofSeconds(1), TestScheduler.SHARED));
        return new LocalStack(
                docker,
                new Containers(docker, "nordtal-s2"),
                new ComposeTopology(compose::definitions, "/backup-sources", Clock.systemUTC()),
                compose,
                sharedDocker);
    }
}
