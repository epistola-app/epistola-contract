// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.jakarta.error;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ws.rs.core.MediaType;
import org.junit.jupiter.api.Test;

class ProblemMediaTypeTest {

    @Test
    void recognises_the_problem_media_type_and_only_that() {
        assertTrue(ProblemDetailParser.isProblemJson(MediaType.valueOf("application/problem+json")));
        assertTrue(ProblemDetailParser.isProblemJson(MediaType.valueOf("application/problem+json;charset=UTF-8")));
        assertTrue(ProblemDetailParser.isProblemJson(MediaType.valueOf("APPLICATION/PROBLEM+JSON")));

        assertFalse(ProblemDetailParser.isProblemJson(null));
        assertFalse(ProblemDetailParser.isProblemJson(MediaType.APPLICATION_JSON_TYPE));
        assertFalse(ProblemDetailParser.isProblemJson(MediaType.valueOf("application/vnd.epistola.v2+json")));
        assertFalse(ProblemDetailParser.isProblemJson(MediaType.TEXT_PLAIN_TYPE));
    }
}
