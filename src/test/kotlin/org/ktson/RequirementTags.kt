package org.ktson

import io.kotest.core.NamedTag

/**
 * The requirement ids the CI workflows run by Kotest tag (`.github/workflows/ci.yml`, `PIPELINES.md`): a step for a
 * requirement fails when no test with its tag ran.
 */
object RequirementTags {
    /** OL-1: oversized input is rejected or bounded. */
    val OVERSIZED_INPUT = NamedTag("OL-1")

    /** IN-1: malformed input is rejected. */
    val MALFORMED_INPUT = NamedTag("IN-1")

    /** CF-2: failures are reported as errors, never as thrown exceptions or stack traces. */
    val ERRORS_WITHOUT_TRACES = NamedTag("CF-2")

    /** TE-1: the critical paths, validation against both drafts. */
    val CRITICAL_PATHS = NamedTag("TE-1")

    /** CC-2: concurrent use of one validator. */
    val CONCURRENCY = NamedTag("CC-2")
}
