package org.ktson

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * A document loaded from one URI may declare another as its `$id`. Before #66 that canonical URI was its base only
 * while the hop into it lasted, so a later reference to it asked schemaLoader again and failed when the loader knew the
 * document only by its retrieval URI. Within one validation, the canonical URI of a document already loaded now
 * resolves to it when the loader cannot provide that URI itself: the loader stays authoritative.
 */
class LoadedIdAliasTest :
    DescribeSpec({
        fun parse(text: String): JsonElement = Json.parseToJsonElement(text.replace('@', '$'))

        val retrieval = "https://retrieval.example/schema"
        val canonical = "https://canonical.example/schema"

        fun validator(requested: MutableList<String> = mutableListOf(), documents: Map<String, String>) = JsonValidator(schemaLoader = { uri ->
            requested += uri
            documents[uri]?.let { parse(it) }
        })

        val integerAtRetrieval = mapOf(retrieval to """{"@id":"$canonical","type":"integer"}""")

        SchemaVersion.entries.forEach { version ->
            fun schema(vararg refs: String) = JsonSchema.fromString(
                """{"allOf":[${refs.joinToString(",") { """{"${'$'}ref":"$it"}""" }}]}""",
                version,
            )

            describe("$version") {
                it("resolves the canonical \$id of a document loaded earlier in the validation") {
                    val requested = mutableListOf<String>()
                    val validator = validator(requested, integerAtRetrieval)
                    validator.validate(parse("1"), schema(retrieval, canonical)).isValid shouldBe true
                    requested shouldBe listOf(retrieval, canonical)
                    // Both branches fail on the document's type, the second under its canonical URI.
                    validator.validate(parse("\"x\""), schema(retrieval, canonical)).getErrors().flatMap { it.causes }
                        .map { it.schemaPath to it.absoluteKeywordLocation } shouldBe listOf(
                            "/allOf/0/\$ref/type" to "$canonical#/type",
                            "/allOf/1/\$ref/type" to "$canonical#/type",
                        )
                }

                it("asks the loader for the canonical URI once per validation, however often it is referenced") {
                    val requested = mutableListOf<String>()
                    validator(requested, integerAtRetrieval).validate(parse("1"), schema(retrieval, canonical, canonical, canonical)).isValid shouldBe true
                    requested shouldBe listOf(retrieval, canonical)
                }

                it("resolves a relative \$id against the retrieval URI") {
                    val documents = mapOf(retrieval to """{"@id":"named.json","type":"integer"}""")
                    validator(documents = documents).validate(parse("1"), schema(retrieval, "https://retrieval.example/named.json")).isValid shouldBe true
                    validator(documents = documents).validate(parse("1.5"), schema(retrieval, "https://retrieval.example/named.json")).isValid shouldBe false
                }

                it("keeps the loader authoritative for a URI it can provide") {
                    val documents = integerAtRetrieval + (canonical to """{"type":"string"}""")
                    validator(documents = documents).validate(parse("1"), schema(retrieval, canonical)).isValid shouldBe false
                    validator(documents = documents).validate(parse("\"x\""), schema(canonical)).isValid shouldBe true
                }

                it("does not alias a canonical URI two loaded documents claim") {
                    val documents = mapOf(
                        retrieval to """{"@id":"$canonical","type":"integer"}""",
                        "https://other.example/schema" to """{"@id":"$canonical","type":"string"}""",
                    )
                    // "x" fails the first document and passes the second; the canonical URI resolves to neither.
                    validator(documents = documents).validate(parse("\"x\""), schema(retrieval, "https://other.example/schema", canonical))
                        .getErrors().flatMap { it.causes }.map { it.schemaPath to it.keyword } shouldBe listOf(
                            "/allOf/0/\$ref/type" to "type",
                            "/allOf/2/\$ref" to "\$ref",
                        )
                    validator(documents = documents).validate(parse("1"), schema(retrieval, canonical)).isValid shouldBe true
                }

                it("resolves a URI the same way for every item, once the validation has looked it up") {
                    // Item 0 looks the canonical URI up before the document is loaded: it stays unresolved for item 1.
                    val items = JsonSchema.fromString(
                        """{"items":{"oneOf":[{"${'$'}ref":"$canonical"},{"${'$'}ref":"$retrieval"}]}}""",
                        version,
                    )
                    validator(documents = integerAtRetrieval).validate(parse("[1,1]"), items).isValid shouldBe true
                    // The same holds for a conflict found after the URI was resolved: the first answer stays.
                    val documents = integerAtRetrieval + ("https://other.example/schema" to """{"@id":"$canonical","type":"string"}""")
                    val conflictLater = JsonSchema.fromString(
                        """{"items":{"allOf":[{"${'$'}ref":"$retrieval"},{"${'$'}ref":"$canonical"},{"anyOf":[{"${'$'}ref":"https://other.example/schema"},true]}]}}""",
                        version,
                    )
                    validator(documents = documents).validate(parse("[1,1]"), conflictLater).isValid shouldBe true
                }

                it("aliases only what the validation has loaded so far, and never across validations") {
                    val requested = mutableListOf<String>()
                    val validator = validator(requested, integerAtRetrieval)
                    validator.validate(parse("1"), schema(canonical, retrieval)).isValid shouldBe false
                    validator.validate(parse("1"), schema(retrieval)).isValid shouldBe true
                    validator.validate(parse("1"), schema(canonical)).isValid shouldBe false
                }
            }
        }
    })
