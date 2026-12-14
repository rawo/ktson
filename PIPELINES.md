# Pipelines · Test

## What was generated

- System: Test
- Characteristics: Durability, Security, Maintainability
- Stack: jvm
- Build tool: gradle
- Test framework: kotest
- Runtime version: 21 (matches `jvmToolchain(21)` in build.gradle.kts)
- Files: `.github/workflows/pr.yml`, `.github/workflows/ci.yml`, `.github/workflows/nightly.yml`

ci.yml runs on pull requests, the merge queue and pushes to `master`. It replaces the former build.yml: its "Test suite"
and "Mutation testing" jobs fetch the JSON Schema Test Suite at `TEST_SUITE_REF` (workflow-level `env` in ci.yml),
which `OfficialTestSuiteRunner` requires when `CI` is set, and release.yml calls it through `workflow_call` with
`upload-jar: true` to get the `ktson-jars` artifact.

nightly.yml runs `./gradlew build` against the newest JSON Schema Test Suite the runners can read ("Latest official
test suite", `LATEST_SUITE_REF`; the suite commit is in the run summary), so an upstream addition KtSON fails shows up
before `TEST_SUITE_REF` is bumped. Upstream `main` switched to a unified layout (`validation/tests`, per-case
`compatibility`, no output-tests) after `245a45ab` (2026-11-03); until `OfficialTestSuiteRunner` is ported (#117) the job
is pinned to that commit, and `LATEST_SUITE_REF` goes back to `main` afterwards. Its "Currency and drift" job scans
history, the SBOM and versions. It runs Gradle on Java 25, the latest LTS, because its long-term-support check (DC-4)
reads the build's runtime; the library still compiles for Java 21 (`jvmToolchain(21)`, with 21 installed alongside), so
callers on 21 keep working. `.github/dependabot.yml` opens weekly update pull requests for Gradle dependencies and the
pinned actions (DC-2). The generated load, soak and dynamic security
jobs were removed: they need a running service at `TARGET_URL`, which a library does not have.

The generated japicmp step (RU-3) was replaced: japicmp treats Kotlin `internal` declarations as public, and it wanted a
major version bump in the same pull request, while KtSON bumps the version at release time. "Public API compatibility
(Kotlin ABI dump)" in pr.yml instead compares `api/ktson.api` with the base commit and, when a declaration is removed
or changed, requires a commit marked breaking (`type!:` or a `BREAKING CHANGE:` footer) and a `CHANGELOG.md` entry.
`checkKotlinAbi`, part of `check`, keeps the dump in step with the code.

Adjustments to the generated checks, after the first run on a pull request:

- The CycloneDX SBOM (pr.yml and nightly.yml) covers only `runtimeClasspath`, what the library ships. Covering every
  configuration listed ktlint's own kotlin-stdlib 2.2.0 and failed the end-of-life check on build tooling.
- "Unused code" compares jar file names: `jdeps -summary` prints full paths, so every declared jar it checked looked
  unused (here `kotlin-stdlib`).
- "File size and package coupling" holds main code to `MAX_FILE_LINES`, as it already did for coupling; test sources
  (`src/test`, `src/it`, ...) are not. `JsonValidator.kt` (about 1,630 lines) is over the maximum, so a change that
  makes it longer still fails.

## Branch protection

In Settings > Branches, add a protection rule for your default branch and mark these checks as required:

- `Static analysis rules`
- `Configuration policy`
- `Lint, types and code metrics`
- `Architecture rules`
- `Secret scan`
- `Dependency changes`
- `Repository files`
- `Test suite`
- `Concurrency and shutdown`
- `Mutation testing`

Some required jobs run only in the merge queue and after merge; on a pull request they are skipped, and GitHub counts a skipped required check as passed. Enable the merge queue in the same rule, or those checks never block a merge.

## Variables and secrets

- `MAX_FILE_LINES` (variable): Maximum lines in one source file (1500 when not set, the default in pr.yml); used by File size and package coupling
- `MAX_MODULE_DEPENDENCIES` (variable): Maximum number of other modules (Node: directories, JVM: packages) one module may depend on (10 when not set); used by File size and package coupling
- `MUTATION_SCOPE` (variable): The core modules to mutate instead of the changed files. Node and sbt: file globs, comma-separated (e.g. src/core/**/*.ts); Maven and Gradle: class patterns, comma-separated (e.g. com.acme.core.*); used by Mutation testing

## Requirement-tagged tests

Each spec that proves a requirement calls `tags(...)` with a tag from `src/test/kotlin/org/ktson/RequirementTags.kt`:

```kotlin
class IpLengthTest :
    DescribeSpec({
        tags(RequirementTags.OVERSIZED_INPUT)
        // ...
    })
```

The step for a requirement fails when no test with its tag ran.

The workflows expect tests for:

- `OL-1`: Send oversized input and assert it is rejected or bounded (`IpLengthTest`, `IdnLabelLengthTest`, `RegexFormatScanTest`, `DepthLimitTest`)
- `CF-2`: Trigger errors and assert responses carry no stack traces, internal identifiers, or sensitive fields (`PatternStackTest`)
- `IN-1`: Send malformed and oversized input and assert it is rejected (`SchemaMetadataTest`, `MetaSchemaValidationTest`)
- `TE-1`: Run the tests for critical business paths and block the merge on failure (`Draft201909ValidationTest`, `Draft202012ValidationTest`, `OfficialTestSuiteRunner`)
- `CC-2`: Run the test suite under the race detector (`ConcurrentLoadingTest`, `EdgeCaseAndThreadSafetyTest`; the JVM has no race detector, so these are the concurrency tests)

Removed because they assume a running service, which a library does not have: `AC-1` (audit log fields), `AU-1` and
`AU-2` (authorization), `RC-1` (SIGKILL and restart), `RC-3` (SIGTERM under
load) and `RS-4` (runtime blocking detectors). Also removed: `MO-4` (no architecture fitness tests) and `TE-7` (no legacy
modules with characterization tests).

## Outside CI

Checks done outside CI:

### Maintainability

- [ ] Track the coupling and cohesion trend across releases (production; MO-4)
- [ ] Combine change frequency from version control with complexity to find hotspots (production; AN-6)
- [ ] Track the flaky test rate and pull request suite duration from the CI test history (production; TE-3)
- [ ] Find frequently changed legacy modules without characterization tests (production; TE-7)
- [ ] Confirm the list of cross-cutting concerns and their shared implementations is current (evidence; RU-2)
- [ ] Confirm the written deprecation policy exists and is followed (evidence; RU-4)
- [ ] Confirm the list of critical paths is current and each has a test (evidence; TE-1)
- [ ] Confirm an upgrade plan exists for each pending long-term-support release (evidence; DC-4)
- [ ] Confirm the architecture views are current and significant changes have a decision record (evidence; KC-2)

### Durability

- [ ] Provide documented availability and latency objectives (evidence; OB-1)
