// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.error;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ProblemMediaTypeTest {

    @Test
    void recognises_the_problem_media_type_and_only_that() {
        assertTrue(ProblemDetailParser.isProblemJson("application/problem+json"));
        assertTrue(ProblemDetailParser.isProblemJson("application/problem+json;charset=UTF-8"));
        assertTrue(ProblemDetailParser.isProblemJson("APPLICATION/PROBLEM+JSON"));

        assertFalse(ProblemDetailParser.isProblemJson(null));
        assertFalse(ProblemDetailParser.isProblemJson("application/json"));
        assertFalse(ProblemDetailParser.isProblemJson("application/vnd.epistola.v2+json"));
        assertFalse(ProblemDetailParser.isProblemJson("text/plain"));
    }
}
