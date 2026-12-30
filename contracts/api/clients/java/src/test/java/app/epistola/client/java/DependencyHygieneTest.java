// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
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

    /**
     * An annotation whose class is missing is ignored, unless it is a type annotation: JDK 25's
     * compiler looks those up to report a mistake in a call, and crashes when it cannot, with no word
     * on the mistake. The consumer gets no annotation jar, so there may be none. The shared protocol
     * package has them, and no consumer calls it.
     *
     * <p>This reads the class files for them, since the build's own JDK does not crash.
     */
    @Test
    void no_class_a_consumer_calls_carries_a_type_annotation() throws IOException, URISyntaxException {
        Path classes = Path.of(
                EpistolaClient.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (Stream<Path> files = Files.walk(classes.resolve("app/epistola/client/java"))) {
            List<Path> classFiles = files.filter(file -> file.toString().endsWith(".class")).toList();
            assertTrue(classFiles.size() > 200, "expected the generated classes in " + classes);
            for (Path classFile : classFiles) {
                String content = new String(Files.readAllBytes(classFile), StandardCharsets.ISO_8859_1);
                // The two attributes are RuntimeVisibleTypeAnnotations and RuntimeInvisibleTypeAnnotations.
                assertFalse(content.contains("visibleTypeAnnotations") || content.contains("VisibleTypeAnnotations"),
                        classFile::toString);
            }
        }
    }
}
