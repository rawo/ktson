package org.ktson

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.core.spec.style.scopes.DescribeSpecContainerScope
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.*
import java.io.File

/**
 * Test runner for the official JSON Schema Test Suite
 * https://github.com/json-schema-org/JSON-Schema-Test-Suite
 *
 * The suite keeps one set of test cases for every dialect in validation/tests (#117). Each case names the releases it
 * applies to in `compatibility`, the `format` behaviour it expects in `tags`, and the documents its references load in
 * `externalSchemas`; validation/README.md describes how a runner reads them.
 */
class OfficialTestSuiteRunner :
    DescribeSpec({
        tags(RequirementTags.CRITICAL_PATHS)

        val testSuiteBase = File("../JSON-Schema-Test-Suite/validation/tests")

        if (testSuiteBase.exists()) {
            val files = suiteFiles(testSuiteBase)
            DIALECTS.forEach { dialect ->
                describe("Official Test Suite: ${dialect.name}") {
                    files.forEach { file -> runTestsFromFile(file, file.relativeTo(testSuiteBase).path, dialect) }
                }
            }
        } else {
            describe("Test Suite Not Found") {
                it("should have test suite at ${testSuiteBase.absolutePath}") {
                    val message = buildString {
                        appendLine("JSON Schema Test Suite not found at ${testSuiteBase.absolutePath}")
                        appendLine("Clone it next to this project:")
                        appendLine("  git clone https://github.com/json-schema-org/JSON-Schema-Test-Suite.git ../JSON-Schema-Test-Suite")
                    }
                    // On CI a missing suite means the official tests silently did not run, so fail loudly.
                    check(System.getenv("CI") == null) { message }
                    println("WARNING: $message")
                }
            }
        }
    })

/** A dialect KtSON supports, with the release number the suite's `compatibility` uses for it. */
private class Dialect(val name: String, val release: Int, val version: SchemaVersion)

private val DIALECTS = listOf(
    Dialect("Draft 2019-09", 2019, SchemaVersion.DRAFT_2019_09),
    Dialect("Draft 2020-12", 2020, SchemaVersion.DRAFT_2020_12),
)

/** Files in validation/tests that are not run: vocabularies and infinite-loop detection are not supported. */
private val SKIPPED_FILES = setOf("vocabulary.json", "infinite-loop-detection.json", "infinite-loop-detection-legacy.json")

/**
 * The optional files KtSON supports: arbitrary-precision numbers (bignum.json) and the ECMA 262 regex dialect of
 * `pattern` and `patternProperties` (ecmascript-regex.json, #69). The rest of optional/ and proposals/ are not run.
 */
private val OPTIONAL_FILES = listOf("bignum.json", "ecmascript-regex.json")

/**
 * The suite files to run: the JSON files directly in [testSuiteBase] that are not skipped, then the supported optional
 * ones. Fails when there are none, so a checkout that moves or renames them turns the runner red instead of letting it
 * pass with zero tests.
 */
private fun suiteFiles(testSuiteBase: File): List<File> {
    val required = testSuiteBase.listFiles { file -> file.isFile && file.extension == "json" && file.name !in SKIPPED_FILES }.orEmpty().sortedBy { it.name }
    check(required.isNotEmpty()) { "No test files in ${testSuiteBase.absolutePath}" }
    return required + OPTIONAL_FILES.map { File(testSuiteBase, "optional/$it") }.filter { it.isFile }
}

/**
 * Whether a test case whose `compatibility` is [compatibility] applies to [release], by the algorithm of the suite's
 * validation/README.md: each constraint is a minimum (`7`), a maximum (`<=2019`) or a single release (`=2020`), the
 * constraints are ordered smallest first, and the first one whose release is not below [release] decides.
 */
internal fun isCompatible(compatibility: String?, release: Int): Boolean {
    if (compatibility == null) return true
    var compatible = true
    for (constraint in compatibility.split(',').map { it.trim() }) {
        val (operator, version) = when {
            constraint.startsWith("<=") -> "<=" to constraint.removePrefix("<=").trim().toInt()
            constraint.startsWith("=") -> "=" to constraint.removePrefix("=").trim().toInt()
            else -> "" to constraint.toInt()
        }
        compatible = when (operator) {
            "<=" -> release <= version
            "=" -> release == version
            else -> release >= version
        }
        if (release <= version) break
    }
    return compatible
}

/** Tags a test case may carry, mapped to the `formatAssertion` setting they expect; a case with another tag is not run. */
private val FORMAT_TAGS = mapOf("format-assertion" to true, "format-annotation" to false)

/**
 * A schema loader for one test case: its `externalSchemas` by retrieval URI (they are scoped to the case, since two
 * cases may give one URI different documents) and the meta-schemas from the bundled resources.
 */
private fun schemaLoader(externalSchemas: JsonObject?): (String) -> JsonElement? = { uri ->
    val retrievalUri = uri.removeSuffix("#")
    externalSchemas?.entries?.firstOrNull { it.key.removeSuffix("#") == retrievalUri }?.value
        ?: if (retrievalUri.startsWith("https://json-schema.org/")) {
            val resourcePath = "/schemas/" + retrievalUri.removePrefix("https://json-schema.org/") + ".json"
            OfficialTestSuiteRunner::class.java.getResourceAsStream(resourcePath)
                ?.use { Json.parseToJsonElement(it.bufferedReader().readText()) }
        } else {
            null
        }
}

/**
 * Runs the test cases in [file] that apply to [dialect]. The schema gets the dialect by configuration, as the suite's
 * schemas carry no `$schema`. Untagged cases run with format as an annotation, the default of both drafts.
 */
private suspend fun DescribeSpecContainerScope.runTestsFromFile(file: File, name: String, dialect: Dialect) {
    val testCases = try {
        Json.parseToJsonElement(file.readText()).jsonObject["tests"]!!.jsonArray
    } catch (e: Exception) {
        it("ERROR: Failed to parse $name: ${e.message}") { throw e }
        return
    }
    val applicable = testCases.map { it.jsonObject }.filter { testCase ->
        val tags = testCase["tags"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        isCompatible(testCase["compatibility"]?.jsonPrimitive?.content, dialect.release) && tags.all { it in FORMAT_TAGS }
    }
    if (applicable.isEmpty()) return

    describe(name.removeSuffix(".json")) {
        applicable.forEachIndexed { caseIndex, testCase ->
            val description = testCase["description"]?.jsonPrimitive?.content ?: "Test case $caseIndex"
            val schema = testCase["schema"] ?: JsonObject(emptyMap())
            val formatAssertion = testCase["tags"]?.jsonArray?.firstNotNullOfOrNull { FORMAT_TAGS[it.jsonPrimitive.content] } ?: false
            val validator = JsonValidator(formatAssertion = formatAssertion, schemaLoader = schemaLoader(testCase["externalSchemas"]?.jsonObject))

            describe(description) {
                testCase["tests"]!!.jsonArray.forEachIndexed { testIndex, testElement ->
                    val test = testElement.jsonObject
                    val testDescription = test["description"]?.jsonPrimitive?.content ?: "Test $testIndex"
                    val data = test["data"] ?: JsonNull
                    val expectedValid = test["valid"]!!.jsonPrimitive.boolean

                    it(testDescription) {
                        val result = validator.validate(data, JsonSchema.fromElement(schema, dialect.version))
                        if (result.isValid != expectedValid) {
                            println("\n=== FAILED TEST ===")
                            println("File: $name (${dialect.name})")
                            println("Test Case: $description")
                            println("Test: $testDescription")
                            println("Schema: $schema")
                            println("Data: $data")
                            println("Expected: ${if (expectedValid) "VALID" else "INVALID"}")
                            println("Actual: ${if (result.isValid) "VALID" else "INVALID"}")
                            if (result is ValidationResult.Invalid) {
                                println("Validation errors:\n" + result.validationErrors.joinToString("\n") { "  - ${it.instanceLocation}: ${it.message}" })
                            }
                            println("==================\n")
                        }
                        result.isValid shouldBe expectedValid
                    }
                }
            }
        }
    }
}
