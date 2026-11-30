package dev.railguard.archiveservice;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ArchiveStoreTest {
    @Test
    void archiveEscapesCsvAndUsesStandardSha256() {
        assertThat(ArchiveStore.csvField("A,\"B\"")).isEqualTo("\"A,\"\"B\"\"\"");
        assertThat(ArchiveObjects.sha256("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
