# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

KtSON is a JSON Schema validator for Kotlin with comprehensive support for JSON Schema Draft 2019-09 and 2020-12. The project is a **playground for testing AI agents** in programming, with most code refactoring performed by AI with human supervision.

**Package**: `org.ktson`
**Tech Stack**: Kotlin 2.4.0, Java 21, Gradle 9.1.0, kotlinx-serialization-json, Kotest
**Status**: 5.0.0, 100% official test suite coverage

## Common Commands

### Build Commands
```bash
# Full build (compile + test + lint)
./gradlew build

# Compile only
./gradlew compileKotlin

# Create JAR
./gradlew jar
```

### Testing Commands
```bash
# Run all tests (excludes performance tests by default)
./gradlew test

# Run specific test suite
./gradlew test --tests "Draft201909ValidationTest"
./gradlew test --tests "Draft202012ValidationTest"
./gradlew test --tests "EdgeCaseAndThreadSafetyTest"
./gradlew test --tests "OfficialTestSuiteRunner"

# Run performance tests (separate task)
./gradlew performanceTest

# Run all tests including performance
./gradlew test performanceTest
```

### Code Quality
```bash
# Check code style with ktlint
./gradlew ktlintCheck

# Auto-format code with ktlint
./gradlew ktlintFormat

# Rewrite the public API dump (api/ktson.api) after a public API change
./gradlew updateKotlinAbi
```

## Architecture

### Core Components

The validator architecture is straightforward with minimal abstractions:

1. **JsonValidator** (`JsonValidator.kt`) - The validation engine (~1,600 lines, ~78KB)
   - Thread-safe synchronous validation
   - Evaluates every keyword in a single class; the format grammars live in `Formats`, `UriSyntax` and `Idna`,
     the ECMA 262 regex dialect in `EcmaRegex`, and the `validateSchema()` worker in `MetaSchemaCheck`
   - Creates a per-validation `Evaluation` (`Evaluation.kt`) holding a `ReferenceResolver` for `$ref` resolution
   - Entry point: `validate(instance: JsonElement, schema: JsonSchema): ValidationResult`

2. **JsonSchema** (`JsonSchema.kt`) - Schema representation
   - Wraps `JsonElement` with version metadata
   - Auto-detects schema version from `$schema` property
   - Factory methods: `fromString()`, `fromElement()`
   - `absoluteBaseUri()` is the base references resolve against (and what `schemaLoader` URIs derive from);
     `effectiveBaseUri` (`$id ?: baseUri`, unresolved) is deprecated

3. **ValidationResult** (`ValidationError.kt`) - Sealed class result type
   - `Valid` - validation succeeded
   - `Invalid(validationErrors: List<ValidationError>)` - validation failed
   - Each error contains: instanceLocation (RFC 6901), message, keyword, schemaPath, causes, absoluteKeywordLocation
   - `path` is a deprecated computed legacy display string; never use it for navigation

4. **SchemaKeywords** (`SchemaKeywords.kt`) - Constants object
   - All JSON Schema keywords as constants (REF, TYPE, PROPERTIES, etc.)
   - Valid type names and format types
   - Use these constants instead of string literals

5. **JsonPointer** (`JsonPointer.kt`) - JSON Pointer (RFC 6901) implementation
   - Resolves paths like `/properties/name` or `#/$defs/address`
   - Also contains `SchemaStore` (remote schemas, per validator) and `ReferenceResolver` (per validation)

6. **UriResolver** (`UriResolver.kt`) - RFC 3986 URI resolution
   - Resolves reference URIs against base URIs, used when following `$id`/`$ref` chains
   - `resolveUri()` implements RFC 3986 §5.2 on raw components itself; never delegate to `java.net.URI.resolve`
     (RFC 2396: drops the last segment for `?q`, collapses `//`, ignores opaque bases)
   - Its public functions are `@JvmStatic` (`normalizeUri` also `@JvmOverloads`), covered by `JavaApiUsage.java`
   - Parsing uses `UriSyntax` (`UriSyntax.kt`), the same grammar as the `uri`/`iri` formats; `src/main` does not use
     `java.net.URI` at all, whose host grammar rejects valid IPvFuture hosts (#71). Invalid input throws
     `URISyntaxException`

7. **SchemaVersion** (`SchemaVersion.kt`) - Enum of supported drafts (`DRAFT_2019_09`, `DRAFT_2020_12`)

8. **OutputFormat** (`OutputFormat.kt`) - Standard JSON Schema output (2020-12 §12)
   - `FlagOutput`, `BasicOutput`/`BasicUnit`, `DetailedOutput`, selected by the `OutputFormat<T>` token
   - `validate(instance, schema, format)` / `result.toOutput(format)`; a pure mapping over `ValidationResult`
   - Serialise with `toJson()`, never through the `ValidationOutput` interface. `DetailedOutput.toJson()` is a hand-written
     iterative writer (#85): a new `DetailedOutput` field must be added to it, in declaration order, and to its test
   - `@file:JvmName("ValidationOutputs")`: Java calls `ValidationOutputs.toOutput(...)`; renaming it breaks Java callers

9. **AbsoluteLocations** (`AbsoluteLocations.kt`) - Fills `ValidationError.absoluteKeywordLocation`
   - After each `$ref`/`$dynamicRef`/`$recursiveRef` hop, `stamp()` locates the target in its resource and stamps the hop's new errors; the innermost hop wins
   - `finish()` in `validateInternal()` stamps the rest against the root URI (absolute `$id`, else `JsonSchema.baseUri`)
   - Only runs when a hop produced errors; an unknown or unparsable URI leaves the field null, never fails validation

10. **MetaSchemas** (`MetaSchemas.kt`) - The official 2019-09 and 2020-12 meta-schemas, embedded as source
   - Used by `validateSchema()`, which validates the schema against its draft's meta-schema with a separate,
     lazily created validator (format assertion on) on a thread with a 64 MB stack, after an iterative
     nesting check against `maxValidationDepth`. Its depth budget is `metaSchemaDepth()`: (limit + 1) × 16, in Long,
     capped at `Int.MAX_VALUE` (#73). The worker inherits no thread-locals and is joined
     uninterruptibly (interrupt status restored), so it never outlives the call (#56)
   - The worker lives in `MetaSchemaCheck.kt`: an `internal class MetaSchemaCheck(maxValidationDepth)`, created lazily
     by each `JsonValidator`, so the meta-schema validator dies with it; `validateSchema()` keeps the
     `enableMetaSchemaValidation` check and delegates
   - Generated from `src/test/resources/schemas/draft/`; `MetaSchemasSyncTest` fails when the two differ (no runtime resources).
     Each draft's meta-schema URI is `SchemaVersion.uri`; do not write it out again

11. **Idna** (`Idna.kt`) - Internationalized domain names for `hostname`, `idn-hostname`, `email` and `idn-email`
   - RFC 3492 Punycode, the RFC 5890-5893 label rules (contextual and Bidi) and the UTS 46 mapping, with their tables
   - `internal object`; `JsonValidator` calls only `Idna.isValidHostname()` and `Idna.isValidIdnHostname()`

12. **EcmaRegex** (`EcmaRegex.kt`) - The ECMA 262 regex dialect shared by the `regex` format and `pattern`/`patternProperties`
   - The `regex` format's syntax check and the translation of ECMA 262 constructs Java reads differently, with their tables
   - `internal object`; `JsonValidator` calls only `EcmaRegex.isValidEcmaRegex()` and `EcmaRegex.translatePatternToJava()`;
     `patternCache`, `compiledPattern()`, `patternMatches()` and `matchesAnyPattern()` stay in the validator (per-validator
     cache #40, undecided handling #32/#51)

13. **Formats** (`Formats.kt`) - The format vocabulary: the grammars behind the `format` keyword
   - `isValid(format, value)` dispatches on the format name (unknown formats are valid) to date/time, email, idn-email,
     JSON pointers, uuid, uri-template and duration, and to `UriSyntax`, `Idna` and `EcmaRegex` for the rest
   - `internal object`; `JsonValidator` calls only `Formats.isValid()`, and keeps `formatAssertion` and the error
     (message, `format` keyword location) in `validateFormat()`

### Validation Flow

```
validate()
  → validateInternal()
    → validateElement() [MAIN RECURSIVE FUNCTION]
      → Resolves $ref/$recursiveRef/$dynamicRef
      → Validates type, const, enum
      → Dispatches to type-specific validators:
        - validateObject() → recursively validates properties
        - validateArray() → recursively validates items
        - validateString()
        - validateNumber()
      → Validates combiners (allOf/anyOf/oneOf/not) → recursive
      → Validates conditionals (if/then/else) → recursive
```

**CRITICAL**: `validateElement()` has **22 recursive call sites** (plus one entry point from `validateInternal()`). See "Known Limitations" below.

### Test Structure

- **Draft201909ValidationTest.kt** - 47 tests for Draft 2019-09 features
- **Draft202012ValidationTest.kt** - 54 tests for Draft 2020-12 features
- **EdgeCaseAndThreadSafetyTest.kt** - 39 edge case and concurrency tests
- **FormatValidationTest.kt** - 418 tests covering all supported format validators
- **UriResolverTest.kt** - 93 tests for RFC 3986 URI resolution, including every §5.4 example and empty path segments
- **DepthLimitTest.kt** - 19 tests for `maxValidationDepth` protection
- **DeepStructureTest.kt** - 10 tests: value comparison, schema checks and anchor/`$id` searches walk 10,000-level JSON iteratively (#31); JSON text deeper than 400 levels fails to parse with a `SerializationException`
- **PatternStackTest.kt** - 4 tests: a `pattern` or `patternProperties` regex that overflows the engine's stack fails as "could not be checked" instead of throwing (#32)
- **ErrorMessageTest.kt** - 33 tests for error content (instance path, keyword, keyword location, wording)
- **MessagePreviewTest.kt** - 8 tests: `const`/`enum` messages quote values within a fixed budget; strings and member names are cut before escaping, at exactly the prefix of the full rendering (#48, #93)
- **NumericPrecisionTest.kt** - 88 tests for exact numeric comparisons and concurrent numeric validation
- **JsonPointerTest.kt** - 12 tests: RFC 6901 canonical array indices in `JsonPointer.resolve` and `$ref` fragments (#47)
- **InstanceLocationTest.kt** - 116 tests for instance pointers, schema-structure locations, causes and legacy access
- **OutputFormatTest.kt** - 40 tests for the Flag, Basic and Detailed output formats
- **DetailedOutputJsonTest.kt** - 5 tests: `DetailedOutput.toJson()` matches the generated serializer and writes a 100,000-level tree without recursion (#85)
- **BasicOutputFlatteningTest.kt** - 3 tests: Basic units in pre-order, a 100,000-level chain, allocation linear in the units (#75)
- **ValidatorLifecycleTest.kt** - 4 tests: a dropped validator frees its schema, remote schemas, caches, `MetaSchemaCheck` and meta-schema validator; a live one does not keep schemas with `$id` it validated, and its pattern and numeric-limit caches stay bounded
- **FormatAssertionOptionTest.kt** - 4 tests: `formatAssertion` true asserts and false does not, in both drafts
- **SchemaMetadataTest.kt** - 22 tests: non-string `$id`/`$schema` construct, are reported by `validateSchema` and never make `validate()` throw;
  a non-string `$id` starts no resource, for the verdict and `unevaluated*` alike (#104)
- **DynamicRefResourceTest.kt** - 7 tests: `$dynamicRef` targets evaluated in their own resource; percent-encoded anchors keep the dynamic override; id-less roots and loaded documents are in the dynamic scope
- **ConcurrentLoadingTest.kt** - 7 tests: one `schemaLoader` call per URI under concurrency; loaders may validate through the same validator (#55); waiters rethrow the loader's exception (#65); load cycles across threads are broken (#63)
- **ValidateSchemaWorkerTest.kt** - 3 tests: the `validateSchema` worker inherits no thread-locals and never outlives an interrupted call
- **IndeterminateResultTest.kt** - 17 tests: undecided results (depth limit, unevaluable regex) are never inverted into Valid
- **EcmaPatternTest.kt** - 44 tests: ECMA 262 semantics of `\s`, `\S`, `\c`, `$`, `.` and `\p` aliases in `pattern`
- **IdnEmailTest.kt** - 38 tests: `email`/`idn-email` local parts; quoted strings follow RFC 5321 qtext/quoted-pair (no tab), non-ASCII only for idn-email
- **MultipleOfTest.kt** - 6 tests: `multipleOf` stays exact and bounded for compact numbers such as `1e2147483647` and divisors such as `5^16000` (#87)
- **ScaleBoundaryTest.kt** - 4 tests: `type` and `multipleOf` decide `100e2147483647`, whose stripped scale would overflow, without throwing (#86)
- **AnyOfEvaluationTest.kt** - 3 tests: `anyOf` stops at the first valid branch; all branches still feed `unevaluated*` (#78)
- **ContainsEvaluationTest.kt** - 6 tests: `contains` without `maxContains` stops at `minContains` matches; `maxContains`, failure messages and `unevaluatedItems` still see every match (#89)
- **DialectKeywordsTest.kt** - 7 tests: `prefixItems` and `$dynamicRef` apply only in 2020-12, `$recursiveRef` only in 2019-09 (#43)
- **MetaSchemasSyncTest.kt** - 17 tests: every meta-schema embedded in `MetaSchemas` equals its file in `src/test/resources/schemas/draft`, and none is missing on either side (#113)
- **ExampleTest.kt** - 1 test: runs the usage examples in `src/test/kotlin/org/ktson/Example.kt`, which are not part of the library (#113)
- **MetaSchemaValidationTest.kt** - 36 tests: `validateSchema` against the official meta-schemas, error locations, deep schemas and the depth limit (#38)
- **SchemaVersionTest.kt** - 11 tests: `$schema` selects a draft only for its exact meta-schema identifier (#81)
- **RegexFormatScanTest.kt** - 4 tests: the `regex` format scan recognises ECMA group forms and stays linear (#80); a 200,000-character literal run is checked in time, and the same patterns are accepted (#112)
- **IdnLabelLengthTest.kt** - 4 tests: the 63-character A-label limit is exact, and oversized labels are rejected before Punycode work (#79)
- **IpLengthTest.kt** - 4 tests: `ipv4`/`ipv6` accept the 15- and 45-character longest forms and reject 1 MB candidates without allocating in proportion (#88)
- **HostnameBidiTest.kt** - 9 tests: in a Bidi domain `hostname` applies the Bidi rule to ASCII labels too; a valid hostname is a valid idn-hostname (#82)
- **NumericParsingTest.kt** - 15 tests: numbers are converted only for `SchemaKeywords.NUMERIC_KEYWORDS`; integer tokens are classified without parsing (#84); `const`/`enum`/`uniqueItems` decide 400,000-digit numbers in time, exactly as `BigDecimal` equality did (#107); `type` classifies 400,000-digit decimals in time, exactly as `BigDecimal` did (#111)
- **BoundedCacheTest.kt** - 4 tests for `BoundedCache` (compute once, null not cached, size bound, concurrent bound)
- **ReferenceResolutionTest.kt** - 54 tests for percent-decoded `$ref` fragments, `JsonSchema.baseUri` resolution and stable `$id` registration; an `$id` ending in an empty fragment names the same resource (#110)
- **ReferenceLookupCostTest.kt** - 10 tests: anchor, `$id` and loaded-document references applied to 100 items walk a 2,000-definition schema once; equal anchor names in different resources stay apart (#92); `schemaLoader` is asked once per validation for a URI it cannot provide (#108); a URI-based `$ref` parses its URIs once per validation, not once per item (#114)
- **LoadedIdAliasTest.kt** - 14 tests: the `$id` of a document loaded earlier in a validation resolves when `schemaLoader` cannot provide it; the loader stays authoritative, a URI two documents claim resolves to neither, a URI keeps its first answer for every item, nothing carries over between validations (#66)
- **SharedDocumentBaseTest.kt** - 4 tests: a relative `$id` in one parsed document loaded under two URIs resolves in each retrieval context, in either order (#91)
- **KeywordNamedPropertyTest.kt** - 15 tests: properties named `$id`/`$anchor`/`$dynamicAnchor` neither throw nor hide anchors
- **UnevaluatedAcrossResourcesTest.kt** - 24 tests: `unevaluated*` sees what subschemas behind URI-based `$ref`s evaluated, and evaluates the branches of an inline `$id` subschema in its own resource and dynamic scope; a relative `$id` inside a URI-based hop resolves against the hop's base in the collectors too (#90, #98, #105)
- **UnevaluatedNestingTest.kt** - 22 tests: 40 levels of `anyOf`/`oneOf`/`if` with `unevaluated*` at one location stay fast, as do 400 levels of `allOf` over 2,000 evaluated members; reused branch verdicts respect the dynamic scope and are never undecided (#30, #106); `unevaluated*` and `contains` over 24 levels of nested members validate each member once (#109)
- **AbsoluteKeywordLocationTest.kt** - 53 tests for `absoluteKeywordLocation` across `$ref`, anchors, relative `$id`, remote refs, `$dynamicRef`, `$recursiveRef`, URN `$id` and base URIs
- **JavaOutputUsageTest.kt** - 2 tests running `src/test/java/org/ktson/JavaOutputUsage.java`, a Java caller of the output API
- **JavaApiUsageTest.kt** - 13 tests running `src/test/java/org/ktson/JavaApiUsage.java`, a Java caller of `JsonSchema`, `JsonValidator` and `JsonPointer`
- **OfficialOutputTestRunner.kt** - Runs the suite's `output-tests` content files, kept in `src/test/resources/output-tests` since upstream dropped them (#117), against Basic output (skips `readOnly.json`, which needs annotations); fails if a draft has no runnable files; also checks KtSON's Basic output for a `$ref` schema against the output schema's `basic` definition
- **OutputTestFilesTest.kt** - 4 tests for the runner's file discovery (missing, empty or fully skipped `content/` must fail)
- **OfficialTestSuiteRunner.kt** - Runs the official JSON Schema Test Suite's `validation/tests` for 2019-09 and 2020-12, selecting cases by `compatibility` and format tags, with `optional/bignum.json` and `optional/ecmascript-regex.json` (#117)
- **SuiteCompatibilityTest.kt** - 7 tests: the runner's `compatibility` matching follows the suite README's algorithm and examples (#117)
- **PerformanceTest.kt** - 9 performance tests, including three numeric benchmarks (excluded from default test run)
- **RequirementTags.kt** - not a test: the Kotest tags (OL-1, IN-1, CF-2, TE-1, CC-2) that specs carry; `ci.yml` runs each tag and fails when no test with it ran (see `PIPELINES.md`)

The official suite is **not vendored** - it must be cloned as a sibling of this project:

```bash
git clone https://github.com/json-schema-org/JSON-Schema-Test-Suite.git ../JSON-Schema-Test-Suite
```

Without it, `OfficialTestSuiteRunner` prints a warning and passes locally, but **fails** when `CI` is set.

CI fetches the suite pinned to a SHA - `TEST_SUITE_REF` in `.github/workflows/ci.yml` - so upstream additions cannot turn a build red on their own. Bump that SHA periodically; keep the local clone near it (`git -C ../JSON-Schema-Test-Suite fetch && git checkout <ref>`) or local and CI results will diverge. `nightly.yml` builds against the suite's latest `main` every night (`LATEST_SUITE_REF`), so a failing upstream addition shows up there first

The suite keeps one set of test cases for every dialect in `validation/tests` (#117). The runner runs, for 2019-09
and 2020-12 each, the cases whose `compatibility` admits that release (`isCompatible()`, the README's algorithm) and
whose tags it knows: `format-assertion` cases run with `formatAssertion = true`, `format-annotation` and untagged ones
with `false` (format is an annotation by default in both drafts), and a case with any other tag is skipped. A case's
`externalSchemas` (the old `remotes/`) are served by a schema loader of that case only, since two cases may give one
URI different documents; meta-schemas come from `src/test/resources/schemas`. Skipped: `vocabulary.json`,
`infinite-loop-detection*.json`, `proposals/` and `optional/` apart from `optional/bignum.json` and
`optional/ecmascript-regex.json`. At the pinned SHA that leaves 215 of 4,666 assertions excluded; the 4,451 that run
pass 100%. `.claude/skills/bump-test-suite/scripts/count_assertions.py` counts them the same way; keep it in step with
the runner.

Test memory configuration: min 512MB, max 2GB heap

## Known Limitations

### 1. Stack Overflow Risk (RESOLVED ✅)
~~The validator has **no global recursion depth limit**.~~

**FIXED**: The validator now has configurable depth limiting with comprehensive protection.

**Configuration:**
```kotlin
val validator = JsonValidator(
    maxValidationDepth = 1000  // Default: 1000, adjust based on needs; must be >= 0
)
```

**Protection covers:**
- Deeply nested schemas (properties, arrays)
- Circular `$ref` references
- Complex combiner nesting (allOf/anyOf/oneOf)
- All recursive validation paths

**Recommendation**: Use default (1000) for most cases. Lower for untrusted schemas (e.g., 100-500).

**Stack size caveat (#50):** whether a limit fits depends on the thread's stack. On a 1 MB stack a recursive tree
schema (`{"properties":{"c":{"$ref":"#"}}}`) overflows around 700 levels, before the default limit. `validateInternal()`
catches `StackOverflowError` and reports a `depth` error, so `validate()` never throws it. Comparisons, schema checks,
anchor/`$id` searches and error-location walks are iterative and need no limit; `validateSchema()` runs on its own
64 MB-stack thread. JSON text is parsed by kotlinx-serialization-json, which since 1.12 rejects more than 400 levels of
nesting with a `SerializationException`: `JsonSchema.fromString()` and `validate(instanceJson, schemaJson)` throw it, and
tests that need deeper JSON build it as `JsonElement`s.

### 2. Partial Support
- IDNA validation (`hostname`, `idn-hostname`, `idn-email`) implements the hyphen rules, Punycode
  round-tripping, the RFC 5892 Appendix A contextual rules and the RFC 5893 Bidi rule, but decides
  PVALID/DISALLOWED from Unicode categories plus an exception list rather than the full IDNA
  derived-property table. It passes the official suite; exotic code points may still be misjudged.
- `Joining_Type` is approximated by script for the CONTEXTJ rule on ZERO WIDTH NON-JOINER, since
  the JDK exposes no joining-type data.

### 3. Numeric Precision
Bounds, integer classification and `multipleOf` use exact `Long`/`BigDecimal` arithmetic. Numeric equality (`const`,
`enum`, `uniqueItems`) compares `DecimalToken`s (`DecimalToken.kt`): sign, significant digits and exponent, linear in the
digits, since converting to `BigDecimal` is quadratic in them (#107). `type` classifies non-integer tokens with
`DecimalToken.isInteger` for the same reason (#111). A number `BigDecimal` rejects (scale outside `Int`)
still equals only its own text; keep that, or equality verdicts change. `multipleOf` uses `BigDecimal.isMultipleOf()` (`Divisibility.kt`): exact, and never expands powers of ten,
so `1e2147483647` neither allocates gigabytes nor throws (#70); do not use `BigDecimal.remainder`. Never call
`stripTrailingZeros()` on a number with a nonpositive scale: for `100e2147483647` it overflows the scale and throws (#86). Integer tokens
within `Long` range take a fast path; parsed decimal schema limits are
cached in a `ConcurrentHashMap` (instance numbers are never cached). `optional/bignum.json` runs
for both drafts. Decimal validation costs more than approximate `Double` arithmetic; see
`docs/SPEC_ARBITRARY_PRECISION_NUMBERS.md` for benchmarks and `BigDecimal` range limitations.

### 4. Other Notes
- API is synchronous (migrated from async coroutines)
- `format` asserts only when `formatAssertion` is true (the default), in both drafts (#61)
- Thread-safe (immutable validator configuration; `SchemaStore` holds the concurrent per-validator remote-schema cache, and each validation gets its own `Evaluation`)
- No global state: every cache is an instance field, so a dropped validator is fully collectible (`ValidatorLifecycleTest`)
- Caches keyed by schema content (`patternCache`, `numericLimitCache`) are `BoundedCache`s (1,024 entries each); the
  remote-schema cache holds one document per distinct URI and is not evicted (evicting would reload with a new identity)

## Development Guidelines

### Releasing
Use the `/release` skill (`.claude/skills/release/`), which follows these steps. Bump `version` in `build.gradle.kts` (and the README/CLAUDE.md version references, CHANGELOG section),
commit, then push a tag `v<version>`. `.github/workflows/release.yml` then:
1. `check` - fails unless the tag is on master and equals `v` + the `build.gradle.kts` version
2. `build` - calls `ci.yml` (the same build and checks as CI on master: tests, official suite at `TEST_SUITE_REF`, ktlint, coverage and mutation gates)
3. `release` - creates the GitHub release with generated notes and attaches the JAR and sources JAR

Only tags matching `v*` trigger it. KtSON is not published to Maven Central (out of scope for now).

### Keeping docs current
Every change updates, in the same commit, whatever it makes stale: `CHANGELOG.md`, the README (test counts, test
list, features), `docs/IMPLEMENTATION_STATUS.md`, `docs/FEATURES.md`, the test list in this file and
`memory/MEMORY.md` (project state, test counts, review decisions). Take test counts from the last run with
`python3 .claude/skills/fix-issue/scripts/test_counts.py --write`, never by adding to the old total. Issues are reviewed
and fixed with the `/fix-issue` skill (`.claude/skills/fix-issue/`).

### Commit Messages
Release notes are generated from the commit log, so commits must follow Conventional Commits:
- `feat: ...` and `fix: ...` become the **What's New** and **Bug Fixes** sections; a scope
  (`feat(format): ...`) is rendered as a bold label. Other types (`chore`, `docs`, `ci`, `test`,
  `refactor`) are not listed.
- **Mark breaking changes**, or they will not appear: either `!` after the type
  (`feat(errors)!: ...`) or a `BREAKING CHANGE: ...` footer in the body. Either one moves the
  commit into a **Breaking Changes** section, whatever its type, and the footer text is included.
  Verdict changes in a validator count as breaking even when the API is untouched.
- A pull request that removes or changes a declaration in `api/ktson.api` fails `pr.yml` ("Public API compatibility")
  unless one of its commits is marked breaking and it changes `CHANGELOG.md`. The version is not bumped in the PR;
  `/release` picks the major version from the breaking commits.

### Code Style
- Use ktlint with IntelliJ IDEA default Kotlin conventions
- Always run `./gradlew ktlintFormat` before committing
- Use constants from `SchemaKeywords` instead of string literals
- Values in error messages are quoted as JSON (`quoted()`/`preview()`), never as raw text: instance text must not
  break a message's line in `toString()` (#113)
- Keep public API Java-friendly: `@JvmStatic` on companion/object functions, `@JvmOverloads` on
  functions and constructors with default arguments. Cover new public calls in
  `src/test/java/org/ktson/JavaApiUsage.java` (run by `JavaApiUsageTest`)
- The public API is dumped to `api/ktson.api` (Kotlin ABI validation, `abiValidation()` in `build.gradle.kts`;
  `internal` declarations are left out). `checkKotlinAbi` runs in `check`, so a public API change must run
  `./gradlew updateKotlinAbi` and commit the dump in the same commit
- Keep `src/main` native-image friendly: no reflection (`Class.forName`, `::class.java`, kotlin-reflect,
  reified `serializer<T>()` lookups), no runtime resources (`getResource`, `src/main/resources`), no
  `ServiceLoader` or dynamic proxies. The README's "Native images" section promises this

### Testing Approach
1. Run standard tests during development: `./gradlew test`
2. Run performance tests only when needed: `./gradlew performanceTest`
3. Official test suite is included in standard test run
4. Thread safety is critical - use `EdgeCaseAndThreadSafetyTest` as reference

### When Modifying Validation Logic
1. Changes to `validateElement()` affect 22 recursive call sites
2. Test against both Draft 2019-09 and 2020-12 test suites
3. Consider stack depth implications for recursive changes
4. Pass the keyword location on every error: `ValidationError(path, msg, KEYWORD, at(schemaPath, KEYWORD))`.
   `at()` appends a keyword, `at(schemaPath, keyword, token)` appends a keyword and an escaped token
   (`properties/name`, `anyOf/0`). Recursive calls pass the sub-schema's location, so `$ref` hops are
   visible in the result (`/properties/n/$ref/minimum`)
5. A result that could not be decided (depth limit, regex engine overflow) calls `evaluation.markUndecided()`.
   An applicator that turns failure into success (`not`, the `if` condition, `oneOf`, `maxContains`) wraps the
   subschema in `evaluation.leftUndecided { }` and reports `undecidedError(...)` instead of inverting an
   undecided failure (#51). A new such applicator, or a new source of undecided results, must do the same
6. Maintain thread safety (avoid mutable shared state)
   - Never add mutable state to a companion object, singleton or top-level value: caches must be
     instance fields so a dropped validator is collectible. `ValidatorLifecycleTest` fails otherwise
7. Instance paths are RFC 6901 pointers. Use `childOf(path, token)` for properties and array
   indices; the root is `""`. `propertyNames` errors stay at the owning object's location.
   Construct errors with `instanceLocation`, and migrate `copy(path = ...)` to
   `copy(instanceLocation = ...)`. `toString()` prints canonical pointers.
8. Reference keywords (`$ref`, `$recursiveRef`, `$dynamicRef`) are resolved only in `resolveReferences()`,
   which returns each hop's target, resource root and dynamic scope. `validateElement()` and both
   `collectEvaluated*()` functions use it, so validation and `unevaluated*` always agree on where a
   reference leads, and `validateElement()` stamps `absoluteKeywordLocation` for every hop. A new
   reference keyword goes into `resolveReferences()`, never into a copy. Below a schema with `$id`, every call passes
   its effective resource root and dynamic scope, in the collectors as in `validateElement()` (#90); all three derive
   them from `resourceRootAt()`/`scopeAt()` (one `startsResource()` test), never from their own copy (#98), and all three
   call `enterResource()` there to register the resource's absolute URI: a hop's registrations are undone when it
   ends (#91), so a collector re-entering it must register again (#105)
9. Verdict passes may stop early (`anyOf` returns at its first valid branch, #78; `contains` without `maxContains`
   at `minContains` matches, #89) because `unevaluated*`
   annotations come only from the separate `collectEvaluated*()` passes, which visit every branch. Keep that split:
   never make annotation collection depend on what the verdict pass evaluated
10. The collection passes ask whether an `anyOf`/`oneOf` branch or an `if` condition is valid through `isValidBranch()`,
   and the verdict pass validates them through `validateBranch()`, which remembers decided verdicts in the `Evaluation`
   while a schema with `unevaluated*` is evaluated at that instance (#30). Re-validating them instead made each nesting
   level cost ~2.6× the one below. The `Application` key holds everything a verdict depends on (schema, instance,
   resource and its base, dynamic scope, depth); a new input to a verdict must be added to it. Undecided verdicts are
   never remembered, so they are reached and marked again. The collected sets themselves are remembered the same way,
   per `Application` while the instance is collected (`knownEvaluated()`/`rememberEvaluated()`), so an outer level's
   collection does not walk every level below it again (#106); a collection with an undecided result inside is not
   remembered. Members are validated once too (#109): the verdict pass hands `collectEvaluated*()` an
   `unevaluatedMember` function that validates a member against the schema's own `unevaluated*` subschema with the
   real errors, and `contains` item verdicts are remembered at the collected array (`rememberVerdict(..., collected)`).
   Validating a member in both passes doubled the cost per level of nesting

### Reference Resolution
- `$ref` resolution uses `ReferenceResolver` in `JsonPointer.kt`, one per validation: `validateInternal()` creates an
  `Evaluation` (root schema, `ReferenceResolver`, `AbsoluteLocations`) and threads it through every recursive call
- Fragment references (`#/...`, `#/$defs/...`) and external URIs supported
- External schemas resolved via `schemaLoader: ((String) -> JsonElement?)?` on `JsonValidator`
- Schema cache: `SchemaStore` (per validator, shared by its validations): `ConcurrentHashMap<String, JsonElement>` keyed by absolute URI.
  Loads are single-flight through per-URI in-flight records; never call `schemaLoader` inside a map callback
  (`computeIfAbsent`): a loader may validate through the same validator (#55). Before waiting for a load, a thread
  checks the wait-for graph (`waitingFor`, `leadsBackTo()`) under its lock; a wait that would close a cycle makes the
  URI unresolvable instead (#63)
- Absolute URI tracking: `IdentityHashMap<JsonElement, String>` in the per-validation `ReferenceResolver`. It must stay
  per validation: one element can be validated under different `JsonSchema.baseUri`s (#37)
- `resourceRoot` passed through recursive calls so fragment refs resolve in the correct document
- The dynamic scope starts with the root schema and grows with every resource entered (a schema with `$id`, or a
  hop into another resource), whether or not it has `$id`; use `entering()`, which compares by identity (#64)
- `resolveRef()` returns a `ResolvedReference` (target, the resource holding it, that resource's base) from one lookup;
  never re-derive the resource with a second, root-relative search (#52). A hop evaluates (and stamps) inside
  `withBase(resource, base)`, so a loaded document's `$id`, resolved against its retrieval URI, applies before refs
  in its fragments are followed. `SchemaStore` keeps no element→URI map: a loader may return one parsed object for
  several URIs, so the base must travel with the reference (#54). Registrations made during a hop (a relative `$id`
  below the resource) are undone with it, so another retrieval context of the same document derives its own (#91)
- URI resolutions and absoluteness checks are memoized per validation in `ReferenceResolver` (`resolved()`, `absolute()`,
  #114); inside it, call those rather than `UriResolver` directly, so a reference applied to every item parses once
- A loaded document's canonical URI (its `$id` resolved against the retrieval URI) is remembered per validation in
  `ReferenceResolver` (`canonicalUris`) and used only after the store fails to load that URI, so `schemaLoader` stays
  authoritative; a URI two documents claim maps to null, and a URI already looked up (in `unloadable`) gets no alias
  later, so identical items never get different verdicts. Never move it to `SchemaStore`: verdicts would depend on what
  earlier validations loaded (#66)
- An absolute URI the store could not load is remembered per validation in `ReferenceResolver` (`unloadable`), so
  the loader is asked once per validation, not once per use (#108); `SchemaStore` still caches no miss, so the next
  validation retries
- Anchor and `$id` searches are remembered per validation in `ReferenceResolver` (#92), keyed by the searched element's
  identity, the kind of search or the document's base, and the target. A new input to a search must join the key; never
  move these caches to the validator (#37, #40)
- When adding new ref types, update `ReferenceResolver` in `JsonPointer.kt` and `resolveReferences()` in `JsonValidator.kt`
- The root's absolute base (`JsonSchema.absoluteBaseUri()`: absolute `$id`, else `$id` resolved against `baseUri`, else `baseUri`) is registered before validation, so `schemaLoader` receives absolute URIs
- A `$id` becomes its resource's URI through `resourceUriOf()` (resolved, fragment dropped), so `item.json#` and
  `item.json` name one resource (#110); never register a resolved `$id` with its fragment
- `$id` registrations only improve: an absolute URI is never replaced by a relative one, and a registered resource is not re-resolved (its relative `$id` would otherwise nest again)
- `$id`, `$anchor`, `$dynamicAnchor` and `$schema` count only when their value is a string (`stringKeyword()`): a property may be named `$id`, and a malformed value is left to `validateSchema` (#57). That includes
  `startsResource()`: a non-string `$id` starts no resource, so refs below it resolve in the enclosing one (#104)

### Format Validation
- Format validation controlled by `formatAssertion` constructor parameter (default: true); `false` makes it an annotation in both drafts
- Currently supported (19): email, uri, uri-reference, uri-template, date, time, date-time, duration, ipv4, ipv6, uuid, hostname, idn-hostname, idn-email, iri, iri-reference, json-pointer, relative-json-pointer, regex
- Formats are validated in `Formats.isValid()` (`Formats.kt`); `JsonValidator.validateFormat()` only turns a failure into an error
- Add new formats by extending the when expression in `Formats.isValid()`
- Helper validators live in `Formats.kt`, grouped by family, except the URI/IP grammar in `UriSyntax.kt`, the IDNA
  ones in `Idna.kt` and the regex dialect in `EcmaRegex.kt`:
  - In `Formats.kt`: date/time (`isValidDate()`, `isValidTime()`, `isValidDateTime()`), email and idn-email
    (`isValidEmail()`, `isValidIdnEmail()` and their local-part and domain helpers), json-pointer and
    `isValidRelativeJsonPointer()`, uuid, `isValidUriTemplate()` and its helpers, and `isValidDuration()`
  - `isValidUriLike()` backs uri, uri-reference, iri and iri-reference from one RFC 3986/3987 parse
    (in `UriSyntax.kt`); IRI components admit only RFC 3987 `ucschar`, read by code point, and `iprivate` only in the query (#76)
  - `Idna.isValidHostname()` / `Idna.isValidIdnHostname()` (in `Idna.kt`, also used by email and idn-email) share
    `isValidULabel()`, `punycodeDecode()`, `punycodeEncode()` and `idnaMap()` (UTS 46 mapping: drop ignorables, NFKC,
    case-fold)
  - `EcmaRegex.isValidEcmaRegex()` (in `EcmaRegex.kt`) rejects Java-only regex syntax (inline flags, `\a`, `(?#...)`), while
    `translateEcmaSyntax()` rewrites ECMA 262 constructs Java reads differently for both `format` and
    `pattern`: `[]`/`[^]`, `\s`/`\S` (ECMA whitespace), `\cx`, `$` (end of input), `.`; `translatePatternToJava()`
    also maps `\p{...}` General_Category aliases (#69)

## Important Files

### Documentation
- `docs/STACK_OVERFLOW_RISK_ANALYSIS.md` - **Read this before production deployment**
- `docs/SPEC_INSTANCE_LOCATION.md` - implemented in 3.0.0: RFC 6901 instance locations and legacy `path` deprecation
- `docs/SPEC_OUTPUT_FORMATS.md` - Flag/Basic/Detailed implemented in 3.1.0; absoluteKeywordLocation implemented in 4.0.0; annotations deferred; Verbose dropped
- `docs/SPEC_ARBITRARY_PRECISION_NUMBERS.md` - implemented: exact numeric comparisons, regression coverage and benchmarks
- `docs/IMPLEMENTATION_STATUS.md` - Feature completeness tracking; update with every change (see Keeping docs current)
- `docs/OFFICIAL_TEST_SUITE_RESULTS.md` - Detailed test results (100% pass rate)
- `docs/TESTING.md` - Testing methodology
- `docs/FEATURES.md` - Complete feature list; update with every change (see Keeping docs current)

### Configuration
- `build.gradle.kts` - Gradle build configuration with test memory settings
- Performance tests excluded from default test task via `excludeTestsMatching("org.ktson.PerformanceTest")`
- ktlint version 1.7.1 configured in the `ktlint { }` block
