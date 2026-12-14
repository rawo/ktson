package org.ktson

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

/**
 * OfficialTestSuiteRunner selects the unified suite's test cases per dialect from their `compatibility` property,
 * with the matching algorithm of the suite's validation/README.md (#117). Releases are numbered as in the suite:
 * drafts by their number, date-based releases by their year.
 */
class SuiteCompatibilityTest :
    DescribeSpec({
        val releases = listOf(3, 4, 6, 7, 2019, 2020, 2027)

        fun compatibleWith(compatibility: String?) = releases.filter { isCompatible(compatibility, it) }

        it("treats a missing compatibility as every release") {
            compatibleWith(null) shouldBe releases
        }

        // Each example from the suite's README
        it("reads a bare number as a minimum release") {
            compatibleWith("7") shouldBe listOf(7, 2019, 2020, 2027)
        }

        it("reads <= as a maximum release") {
            compatibleWith("<=2019") shouldBe listOf(3, 4, 6, 7, 2019)
        }

        it("combines constraints, smallest first") {
            compatibleWith("6,<=2019") shouldBe listOf(6, 7, 2019)
        }

        it("reads = as a single release") {
            compatibleWith("=2020") shouldBe listOf(2020)
        }

        it("matches any of several ranges") {
            compatibleWith("=3,7,<=2020") shouldBe listOf(3, 7, 2019, 2020)
            compatibleWith("<=3,7") shouldBe listOf(3, 7, 2019, 2020, 2027)
        }

        it("excludes 2019-09 and 2020-12 from releases after them") {
            compatibleWith("9999") shouldBe emptyList()
            compatibleWith("2027") shouldBe listOf(2027)
        }
    })
