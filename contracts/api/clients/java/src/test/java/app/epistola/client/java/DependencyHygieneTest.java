// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What a consumer has to put on their classpath is the whole reason this client exists as a separate
 * artifact, so it is asserted rather than reviewed.
 *
 * <p>The {@code generateDependencyReport} Gradle task resolves the runtime classpath and writes it to
 * a test resource; this test reads that.
 */
class DependencyHygieneTest {

    @Test
    void the_published_artifact_brings_jackson_and_nothing_else() throws IOException {
        try (InputStream report = DependencyHygieneTest.class.getResourceAsStream("/dependency-report.txt")) {
            assertNotNull(report, "run the generateDependencyReport Gradle task");
            assertEquals(
                    List.of(
                            "com.fasterxml.jackson.core:jackson-annotations",
                            "com.fasterxml.jackson.core:jackson-core",
                            "com.fasterxml.jackson.core:jackson-databind",
                            "com.fasterxml.jackson.datatype:jackson-datatype-jsr310"),
                    new String(report.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
        }
    }
}
