# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [5.0.0] - 2026-12-14

Major release: reference-resolution fixes that change verdicts and the URIs `schemaLoader` receives, a tidier public
API (the examples leave the JAR, `JsonSchema.absoluteBaseUri()` is public), kotlinx-serialization-json 1.13.0 with its
400-level parse limit, and performance fixes for nested `unevaluated*`, huge numbers, the `regex` format and URI-based
`$ref`s. See "Upgrading from 4.0.0" in the README.

### Fixed
- **Breaking verdict change:** a subschema whose `$id` is not a string (`{"$id":5}`, `{"$id":{}}`, `{"$id":null}`) no
  longer becomes a schema resource of its own during validation. Validation ignores a malformed `$id` everywhere else
  (#57), but the verdict pass and the `unevaluated*` collectors still made such a subschema the resource root, so a
  local `$ref` below it resolved against the subschema itself: `{"properties":{"x":{"$id":5,"$ref":"#/$defs/a"}}}`
  rejected every instance with "Could not resolve reference", and a same-named definition inside the subschema was
  credited to `unevaluatedProperties` instead of the enclosing resource's. Such refs now resolve in the enclosing
  resource (#104).
- **Breaking verdict change:** `unevaluatedProperties` and `unevaluatedItems` now see what a subschema with a relative
  `$id` evaluated when it sits inside a URI-based `$ref` hop. Only the verdict pass registered such a subschema's
  absolute URI, and the registration is undone when the hop ends (#91), so the `unevaluated*` collectors resolved its
  relative `$ref` against nothing: `{"$ref":"http://e.com/other","unevaluatedProperties":false}`, with
  `http://e.com/other` holding `{"allOf":[{"$id":"sub/","$ref":"item.json",...}]}`, rejected `{"a":1}` although
  `item.json` evaluates `a`, and in a loaded document `schemaLoader` received the relative URI `item.json`. The
  collectors now register the resource as the verdict pass does (#105).
- **Breaking verdict change:** a subschema whose `$id` ends in an empty fragment (`"http://example.com/item.json#"`,
  `"item.json#"`), which both meta-schemas allow and which names the same resource as the `$id` without it, can now be
  referenced. Only the root's `$id` dropped the fragment; a nested one was registered and searched with it, so
  `{"$defs":{"i":{"$id":"http://example.com/item.json#","type":"integer"}},"$ref":"http://example.com/item.json"}`
  rejected every instance with "Could not resolve reference", with or without the `#` in the `$ref`. Every `$id` now
  gives its resource a URI without the fragment (#110).
- **Breaking verdict change:** a reference to the `$id` of a document loaded earlier in the same validation now
  resolves to that document when `schemaLoader` cannot provide the URI itself. A loaded document's `$id` was its base
  only while the hop into it lasted, so with `https://retrieval.example/schema` declaring
  `"$id":"https://canonical.example/schema"`, `{"allOf":[{"$ref":"https://retrieval.example/schema"},{"$ref":"https://canonical.example/schema"}]}`
  asked the loader for the canonical URI, got nothing and rejected every instance. The loader is still asked first and
  wins when it provides the URI; a URI two loaded documents claim resolves to neither; the association lasts one
  validation and covers only documents loaded before the URI is first looked up, so the URI resolves the same way for
  every item of an array (#66).

### Changed
- **Breaking API change:** kotlinx-serialization-json, an `api` dependency, is now 1.13.0 (was 1.8.1), so callers
  get 1.13.0 and kotlin-stdlib 2.4.10. Since 1.12 its parser rejects JSON nested more than 400 levels deep, so
  `JsonSchema.fromString()` and `validate(instanceJson, schemaJson)` throw a `SerializationException` for such text
  where they used to parse it, or overflow the stack on extreme depth. Deeper schemas and instances can still be built
  as `JsonElement`s, or parsed with a `Json { maxNestingDepth = ... }` of the caller's own, and validated as before.
- **Breaking API change:** the usage examples (`Example.kt`: a top-level `main()` and `example1BasicValidation` …
  `example7SchemaValidation` in `org.ktson`) moved from the library to the tests, where `ExampleTest` runs them. The JAR
  no longer contains `org.ktson.ExampleKt` (#113).
- `JsonSchema.absoluteBaseUri()` is public: the base references resolve against and `schemaLoader` URIs derive from
  (an absolute `$id`, else `$id` resolved against `baseUri`, else `baseUri`; null when none is absolute).
  `effectiveBaseUri` is deprecated: it is `$id ?: baseUri`, so for `{"$id":"child.json"}` with base
  `https://x.example/a/` it was `child.json` while the validator resolved against `https://x.example/a/child.json`
  (#113).
- `UriResolver`'s functions are `@JvmStatic` and `normalizeUri` is `@JvmOverloads`, so Java calls
  `UriResolver.normalizeUri(uri)` instead of `UriResolver.INSTANCE.normalizeUri(uri, false)` (#113).
- Messages for `pattern`, `minLength`, `maxLength`, `format`, `patternProperties` and `propertyNames` quote the
  instance value as JSON, like `const` and `enum` do, instead of as raw text: a quote or line break in an instance
  string could print a forged `Validation error at ...` line in `ValidationError.toString()`. A long value is now cut
  as in `const` messages (`"zzz...`). Only message text changes (#113).
- `SchemaVersion.metaSchemaUri` is derived from `SchemaVersion.uri`, the only copy of each draft's URI; a test checks
  that the embedded meta-schemas equal the test resources they were generated from (#113).

### Performance
- A URI-based `$ref` (`"$ref":"item"` or `"https://example.com/item"`) no longer re-parses its URIs on every
  application. Each one resolved the reference against its resource's base and checked both for absoluteness, parsing
  them again each time: over 200,000 items it took 523 ms and 5.9 KB per item, against 94 ms and 0.9 KB for a JSON
  Pointer to the same target. Resolutions and absoluteness checks are now remembered per validation: 94 ms and 0.96 KB
  per item. Verdicts are unchanged (#114).
- Nested `unevaluated*` and `contains` no longer cost time exponential in the depth of the instance. A schema's own
  `unevaluatedItems`/`unevaluatedProperties` subschema was applied to each unevaluated member twice, once by the
  collection of evaluated members and once by the verdict pass, and every `contains` item was validated by both passes
  too, so each level of nesting below a member doubled the cost: `{"type":"array","unevaluatedItems":{"$ref":"#"}}`
  took 3 s for a 45-byte instance nested 22 deep, and 4x more per two levels, for valid instances too through
  `contains` with `maxContains`. The verdict pass now validates each unevaluated member once, inside the collection,
  and the collection reuses the `contains` item verdicts the verdict pass reached: 22 levels take about 1 ms and 200
  levels under 10 ms. Verdicts are unchanged (#109).
- Nested `unevaluated*` no longer costs quadratic time in the nesting depth. Each level's verdict pass collects what
  its subtree evaluated, and every level above it walked that subtree again, so 400 levels of `allOf` with
  `unevaluatedProperties` over 2,000 evaluated properties took 10.2 s, each doubling of the levels costing about 4×. What a schema evaluated at an instance is now remembered while that
  instance is collected, as the branch verdicts of #30 are: the same 400 levels take 0.16 s for
  `unevaluatedProperties` and 0.16 s for `unevaluatedItems` (6.9 s before). Verdicts are unchanged (#106).
- `const`, `enum` and `uniqueItems` compare numbers by sign, significant digits and exponent instead of converting
  both to `BigDecimal`, which is quadratic in the digits: a 400,000-digit instance took 3.6 s against `{"const":1}`,
  10.8 s against a three-value `enum` and 7.2 s in a two-item `uniqueItems` array; each now takes under 35 ms. Verdicts
  are unchanged, including for numbers `BigDecimal` rejects, which still equal only their own text (#107).
- `type` classifies a number with a point or an exponent from its digits and exponent instead of converting it to
  `BigDecimal`, which is quadratic in the digits: a 400,000-digit decimal took 3.6 s against `{"type":"number"}`, and
  again for every `type` applied to it; it now takes about 1 ms. Verdicts are unchanged, including for numbers
  `BigDecimal` rejects, which are still neither integer nor number (#111).
- The `regex` format checks a pattern that starts with a long run of literal characters in linear time. Java's
  `Pattern.compile` builds a Boyer-Moore table for such a run, quadratic in its length for repetitive text, so a
  200,000-character `"aaa…"` instance took 7.5 s per check; the check now compiles case-insensitively, which builds no
  table and accepts exactly the same patterns, and takes about 5 ms. Verdicts are unchanged (#112).
- A remote `$ref` that `schemaLoader` cannot provide is asked for once per validation instead of once per use:
  `{"items":{"$ref":"https://other.example/missing.json"}}` over 1,000 items made 1,000 loader calls, each possibly a
  network request, in one `validate()`; it now makes one. The miss is not cached across validations, so the next
  validation asks again. Verdicts are unchanged (#108).

## [4.0.0] - 2026-11-04

Major release: `absoluteKeywordLocation` in errors and output, and conformance and robustness fixes, many of which
change verdicts or the URIs `schemaLoader` receives. See "Upgrading from 3.1.0" in the README.

### Added
- `ValidationError.absoluteKeywordLocation` and the same field on `BasicUnit` and `DetailedOutput`:
  the canonical URI of the schema resource holding the failing keyword plus a JSON Pointer within
  it (JSON Schema 2020-12 §12.3.3), following `$ref`, `$dynamicRef` and `$recursiveRef`. It comes
  from the schema's absolute `$id`, else `JsonSchema.baseUri`, and is omitted when neither gives an
  absolute URI. Basic output for `$ref` schemas now satisfies the official output schema.
- `ValidationError` keeps its five-argument constructor for Java and compiled callers; code compiled
  against 3.1 that calls `ValidationError.copy(...)`, `BasicUnit.copy(...)` or
  `DetailedOutput.copy(...)` must be recompiled.

### Fixed
- **Breaking verdict changes** (bug fixes that turn wrongly rejected instances valid):
  - `unevaluatedProperties` / `unevaluatedItems` no longer reject properties and items evaluated by a
    subschema reached through a URI-based `$ref` that uses local refs of its own resource (#6).
  - References to anchors declared beside a property named `$id` now resolve (#7).
  - References whose fragment percent-encodes non-ASCII characters (`#/$defs/%C3%A9`) now resolve (#8).
  - References inside loaded documents with nested relative `$id` resolve the same way on every
    validation; before, each search re-registered the resource one directory deeper (#15).
- **Breaking verdict change:** `unevaluatedProperties` / `unevaluatedItems` evaluate the branches of an inline
  subschema with its own `$id` in that subschema's resource, as validation does. Before, a local `$ref` or
  `$dynamicRef` in such a branch resolved against the parent resource when annotations were collected, so
  properties and items the branch evaluated were rejected, or a same-named definition of the parent was credited
  and unevaluated ones were accepted (#90).
- **Breaking verdict change:** a relative `$id` inside a document that `schemaLoader` returns for several retrieval
  URIs resolves against the URI each reference reached it under. Before, the first context's base stuck to the
  nested resource for the rest of the validation, so its references led into the first document's host: instances
  were wrongly accepted or rejected depending on property order (#91).
- **Breaking loader change:** relative `$ref`s now resolve against `JsonSchema.baseUri` (and a relative
  root `$id` against it), so with a `baseUri` set `schemaLoader` receives the absolute URI
  (`https://ex.com/schemas/other.json`, not `other.json`), and schemas with different base URIs no
  longer share one cached document (#9).
- A schema with a property named `$id`, `$anchor` or `$dynamicAnchor` no longer makes `validate()` throw (#7).
- A `false` schema reports its error at its own location (`/properties/a`, not `/properties/a/false`);
  the error's `keyword` stays `"false"` (#46).
- `const` and `enum` messages render the values they quote within a fixed budget (about 100 characters
  per value) instead of embedding them whole, so a huge instance no longer produces a huge message (#48).
- Concurrent validations needing the same remote schema call `schemaLoader` once and wait for that
  load, and the schema's URI is registered before other threads can see it (#41).
- **Breaking loader change:** `$id` registrations last for one validation. A schema element validated
  under different `JsonSchema.baseUri`s resolves its nested relative `$id`s against each base, so
  `schemaLoader` now receives `https://b.example/value` for the second base instead of the first
  base's `https://a.example/value` (#37). A live validator also no longer keeps every schema with
  `$id` it has validated.
- **Breaking verdict change:** `formatAssertion = false` now turns off `format` assertion for Draft 2019-09
  too; it was ignored there, so invalid formats were still rejected (#61).
- A query-only reference keeps the base path: `?new` against `https://ex.com/a/b?old` resolves to
  `https://ex.com/a/b?new`, not `https://ex.com/a/?new`, so `$ref: "?v=2"` loads the right document (#58).
- A non-string `$id` or `$schema` (`{"$id":{}}`, `{"$schema":[]}`) no longer makes `JsonSchema` or
  `validate()` throw: `validateSchema` reports it at `/$id` or `/$schema`, and validation ignores it.
  `JsonSchema.id`, `schemaUri` and `extractId` return null for a non-string value, including a number (#57).
- **Breaking verdict change:** a `$dynamicRef` whose anchor is percent-encoded (`#%6Eode` for `#node`) now
  gets the same dynamic-scope override as the plain spelling; it used to skip the override and accept
  instances the outer schema rejects (#60).
- **Breaking verdict change:** `uri`, `uri-reference`, `iri` and `iri-reference` reject a second `#`
  (`https://example.com/a#b#c`) and IPvFuture hosts that break RFC 3986 §3.2.2 (`[v1.]`, `[v1.a^b]`) (#59).
- **Breaking verdict change:** an absolute `$ref` to the root's own `JsonSchema.baseUri` (`https://ex.com/root#/$defs/n` with that
  `baseUri` and no `$id`) resolves to the schema being validated instead of failing or calling
  `schemaLoader` (#53).
- A `schemaLoader` may validate through the same validator: loading another URI from inside the loader no
  longer throws `IllegalStateException: Recursive update` when the two URIs' hashes collide, and the loader
  no longer runs while a cache bin is locked. A nested validation that needs the URI still being loaded
  sees it as unresolvable instead of deadlocking (#55).
- `validateSchema` no longer abandons its worker thread when the caller is interrupted: it waits for the
  check to finish, returns the result and leaves the interrupt status set (it used to throw
  `InterruptedException`, even before starting, while the worker kept running). The worker no longer
  inherits the caller's `InheritableThreadLocal` values (#56).
- **Breaking verdict change:** a subschema that could not be evaluated (the depth limit, or a `pattern` the
  regex engine cannot run on the input) is no longer turned into success by `not`, by an `if` condition
  choosing `else`, by `oneOf` counting another branch as the only match, or by `maxContains`. Such an
  instance is now invalid, with an error that names the undecided applicator (or the `depth` error) (#51).
- **Breaking verdict change:** a reference's target and the resource it is evaluated in are found together.
  `target#/$defs/use` inside a resource with base `b/` now evaluates `use` in `b/target`, not in another
  resource with `$id: "target"`; and a loaded document whose `$id` differs from its retrieval URI resolves
  refs in its fragments against that `$id` (it used to ask `schemaLoader` for the retrieval-relative URI
  and evaluate that) (#52).
- **Breaking verdict change:** a `schemaLoader` that returns one parsed schema object for several URIs no longer
  makes refs inside it resolve against whichever URI was loaded last: each reference evaluates the document
  under the URI it was retrieved from. The validator-wide map from loaded elements to URIs is gone (#54).
- **Breaking loader change:** relative references keep empty path segments of their base:
  `c` against `https://ex.com/a//b/` resolves to `https://ex.com/a//b/c`, not `https://ex.com/a/b/c`.
  `resolveUri` now implements RFC 3986 §5.2 itself instead of delegating to `java.net.URI.resolve` (#68).
- **Breaking API change:** `UriResolver.parseUri` returns RFC 3986 components as written instead of decoded ones:
  `path` of `https://ex.com/a%2Fb` is `/a%2Fb` (was `/a/b`), and a URN's body is its `path`
  (`example:schema`; it was lost). `UriComponents.withoutFragment` therefore rebuilds the URI faithfully;
  it used to turn `%23` into a fragment delimiter and reduce `urn:example:schema` to `urn:` (#67).
- **Breaking verdict change:** `pattern` and `patternProperties` follow ECMA 262 where Java's engine differs:
  `\s`/`\S` cover ECMA whitespace (NBSP, BOM, U+2028, EM SPACE ...), `\cc` is U+0003 like `\cC`, `$` no
  longer matches before a trailing newline, `.` matches U+0085, and `\p{digit}`, `\p{gc=Nd}` and other
  General_Category aliases work (they made `validate()` throw `PatternSyntaxException`). The official
  `optional/ecmascript-regex.json` now runs and passes for both drafts (#69).
- **Breaking verdict change:** the dynamic scope for `$dynamicRef` (and `$recursiveRef`) includes the root schema
  and every resource a reference enters even when it has no `$id` (its URI coming from `JsonSchema.baseUri` or
  from where it was loaded), so their `$dynamicAnchor`s override as the spec requires (#64).
- Validations waiting for a remote schema that another validation is loading now rethrow the `schemaLoader`'s
  exception, as the loading validation does; they used to report the reference as unresolvable, turning an
  I/O or authentication failure into a validation verdict (#65).
- Two validations whose `schemaLoader`s need each other's URI on different threads no longer deadlock: a wait
  that would close a cycle of loads makes that URI unresolvable for the nested validation, as a loader needing
  its own URI already did (#63).
- `UriResolver.resolveUri(base, "")` drops the base's fragment (`https://ex.com/root?q#old` resolves to
  `https://ex.com/root?q`), as RFC 3986 §5.2.2 specifies; it returned the base unchanged (#74).
- `validateSchema` works for every `maxValidationDepth`: the meta-schema check's budget (16 levels per schema
  level) no longer overflows for limits of 2^27 and above, which made every schema invalid, and leaves room
  for the root at a limit of 0. **Breaking:** a negative `maxValidationDepth` now throws
  `IllegalArgumentException` when the validator is created; it used to fail every validation (#73).
- **Breaking verdict change:** quoted local parts follow RFC 5321 in `email` and `idn-email`: a raw or escaped tab,
  and an escaped DEL or non-ASCII character, are rejected, and `email` rejects non-ASCII characters inside the
  quotes (only `idn-email` allows them, per RFC 6531) (#72).
- A schema whose `$id` has an IPvFuture host (`https://[v1.example]/root`), which `validateSchema` accepts, no
  longer makes `validate()` throw `URISyntaxException`: `UriResolver` now parses URIs with the RFC 3986 grammar
  of the `uri` and `iri` formats instead of `java.net.URI`, for resolution, `isAbsoluteUri`, normalization and
  `parseUri` alike (#71).
- `multipleOf` is decided exactly without expanding powers of ten: `1e2147483647` no longer makes `validate()` throw
  `ArithmeticException`, and `1e100000` against `multipleOf: 3` no longer allocates about 26 MB (#70).
- `type` and `multipleOf` no longer make `validate()` throw `ArithmeticException` for numbers such as
  `100e2147483647`, whose trailing zeros cannot be stripped within BigDecimal's 32-bit scale; they are integers (#86).
- `multipleOf` counts a divisor's factors of five in O(log n) divisions instead of one division per factor: a
  divisor of `5^16000` (11,184 digits) cost about 82 MB and 100 ms per validation, now about 0.6 MB and 2 ms (#87).
- `ipv4` and `ipv6` (and IP literals in `uri`, `iri` and `email`) reject strings longer than any address (15 and
  45 characters) before splitting them: a 1 MB candidate allocated about 53–63 MB, now nothing proportional (#88).
- `contains` without `maxContains` stops evaluating items once `minContains` of them match, and evaluates none for
  `minContains: 0`: a matching first item no longer validates (or loads references for) the rest of the array.
  `unevaluatedItems` still sees every match. Verdicts are unchanged (#89).
- A reference applied many times in one validation finds its target once: anchor and `$id` searches are remembered
  per validation. For a schema with 2,000 definitions and 100 array items, `#anchor` refs went from about 70 MB to
  0.8 MB, already-loaded remote refs from 128 MB to 1.6 MB, and `$id` targets from 64 MB to 1.3 MB (#92).
- `const` and `enum` messages cut a long object member name before escaping it, as they already did for string values:
  a 1,000,000-character key allocated about 31 MB for a message under 200 characters (#93).
- URI parsing no longer cuts an IRI's fragment short at U+2028 or U+2029: `parseUri`, `extractFragment`,
  `normalizeUri` and `resolveUri` keep the whole fragment (#77).
- **Breaking verdict change:** `iri` and `iri-reference` admit only the RFC 3987 repertoire: C1 controls,
  unpaired surrogates, noncharacters (U+FDD0, U+FFFE, U+1FFFE ...) and the plane-14 tags below U+E1000 are
  rejected, and private-use characters are accepted only in the query. The same rule applies when
  `UriResolver` parses a non-ASCII `$id` or `$ref` (#76).
- Basic output is flattened in one iterative pass: converting a deep error tree no longer allocates
  quadratically (a 1,024-level chain took about 8.6 MB) or recurses once per level (#75).
- `anyOf` stops at its first valid branch: later branches are no longer evaluated (or loaded through
  `schemaLoader`) for the verdict. Annotations for `unevaluatedProperties` / `unevaluatedItems` still come from
  every valid branch (#78).
- **Breaking verdict change:** `SchemaVersion.fromUri` (and so `$schema` detection) recognises only the exact
  meta-schema identifiers, optionally with an empty fragment. `https://json-schema.org/draft/2019-09/schema-custom`
  and other identifiers that merely start with one no longer switch a schema to that draft. `fromUri` is now
  `@JvmStatic` (#81).
- The `regex` format's syntax check no longer copies the rest of the pattern at every `(?` group: 4,096 flat
  non-capturing groups allocated about 43 MB, now linear (#80).
- **Breaking verdict change:** `uri-template` literals beyond ASCII must be RFC 6570 `ucschar` or `iprivate`, read by
  code point: C1 controls, unpaired surrogates and noncharacters are rejected. The apostrophe stays valid, per the
  verified RFC 6570 Errata ID 6937 and the official suite (#83).
- `idn-hostname` and `idn-email` reject a label longer than 63 code points (after IDNA mapping) before any Punycode
  work, and the encoder no longer allocates a filtered copy per round: a 2,048-character label allocated about
  65 MB, now under 2 MB. The 63-character A-label limit is unchanged (#79).
- **Breaking verdict change:** in a domain with a right-to-left A-label, `hostname` (and the domain of `email`)
  applies the RFC 5893 Bidi rule to plain ASCII labels too, as `idn-hostname` does: `xn--4db.1abc` and
  `xn--4db.123` are rejected (#82).
- A number is converted to `Long`/`BigDecimal` only when the schema has a numeric keyword (`minimum`, `maximum`,
  `exclusiveMinimum`, `exclusiveMaximum`, `multipleOf`), and `type: integer` recognises a plain digit token without
  converting it: a 100,000-digit integer against `{}` took about 225 ms, now a few microseconds (#84).
- `DetailedOutput.toJson()` writes the error tree iteratively, so serialising a deep result on a thread with a
  small stack no longer throws `StackOverflowError` (the generated serializer recursed once per level). The JSON
  is unchanged (#85).
- `unevaluatedProperties` / `unevaluatedItems` reuse the verdicts of `anyOf`/`oneOf` branches and `if` conditions
  instead of validating them again to collect what they evaluated. Each level of such applicators nested at one
  instance location used to cost about 2.6 times the level below: 20 levels (an 842-byte schema) took about 18 s,
  now under a millisecond. Verdicts are unchanged (#30).
- A long-lived validator's compiled-pattern and numeric-limit caches are bounded (1,024 entries each)
  instead of growing with every distinct `pattern` and limit it sees (#40).
- A `$dynamicRef` target is evaluated in its own resource: an external target, or one found through the
  dynamic scope, now resolves its local `#/...` refs in its own document instead of the caller's (#35).
- URI normalization no longer changes what a URI identifies: opaque URIs such as URNs stay whole
  (`urn:example:schema` was reduced to `urn:`), percent-encoded characters stay encoded (`a%2Fb`, `%23`),
  empty path segments are kept, and only the scheme and host are lowercased. A fragment-only reference
  now resolves against an opaque base (`#/x` against `urn:uuid:…`) (#33).
- `$id`, `$anchor` and `$dynamicAnchor` inside `const`, `enum`, `default` or `examples` values are data,
  so they no longer capture references meant for real schemas; a property named `default` or `const`
  is still a schema (#36).
- Draft-specific keywords apply only in their own draft: `prefixItems` and `$dynamicRef` are ignored in
  2019-09, `$recursiveRef` in 2020-12, as unknown keywords are (#43). Per-resource `$schema` switching
  is tracked in #49.
- `idn-email` validates the local part (RFC 6531: the `email` dot-atom/quoted-string rules with non-ASCII
  allowed), so `a b@…`, `a..b@…` and `a@b@…` are rejected; only the domain was checked before (#44).
- The evaluation tracking behind `unevaluatedProperties` / `unevaluatedItems` respects
  `maxValidationDepth`: a circular `$ref` with either keyword reports a `depth` error instead of
  overflowing the stack (#29).
- Comparing values for `const`, `enum` and `uniqueItems`, checking schema structure in `validateSchema`,
  and searching for `$anchor`/`$id` are iterative: deeply nested input (tested to 100,000 levels on a
  256 KB stack) no longer throws `StackOverflowError` (#31).
- A `pattern` or `patternProperties` regex that overflows the regex engine's stack on a long input (Java's
  engine recurses per repetition of a group such as `(a|b)*`) is reported as "could not be checked"
  and fails validation instead of throwing `StackOverflowError` (#32). Catastrophic backtracking (CPU
  time) is not limited.
- **Breaking:** `validateSchema` now checks schemas against the official meta-schema of their draft
  (embedded, format assertion on) instead of a few structural rules, so it rejects schemas it used to
  accept: a string root, `{"required":1}`, `{"minLength":-1}`, an invalid `pattern` regex, bad keywords
  under `$defs` or `unevaluated*`. Its errors point at the offending keyword inside the schema
  (`instanceLocation`), and their `schemaPath` is a location in the meta-schema. Schemas nested deeper
  than `maxValidationDepth` get a `depth` error (#38).
- `validate()` no longer throws `StackOverflowError` when the thread's stack runs out before
  `maxValidationDepth` (a recursive tree schema on a 1 MB stack overflows around 700 levels, below the
  default of 1000): it reports a `depth` error instead (#50).
- JSON Pointers no longer resolve non-canonical array indices such as `/01` or `/+1` (RFC 6901 §4), in
  `JsonPointer.resolve` and in `$ref` fragments (#47).
- `absoluteKeywordLocation` is filled under subresources whose `$id` is relative to `baseUri` (#10).
- `absoluteKeywordLocation` is kept for keywords under a property (or `$defs` entry) named `$ref` (#11).
- `absoluteKeywordLocation` names the innermost resource holding the keyword also when it is reached
  without a reference: under `properties/x` with `$id: "child"`, `type` is `…/child#/type`, not
  `…/root#/properties/x/type`. `$id` inside `const` data or a property named `$id` is not a resource (#45).
- `absoluteKeywordLocation` percent-encodes its fragment (RFC 6901 §6), so keys with spaces, `%` or
  non-ASCII characters give a valid URI (#12).

### Changed
- `kotlinx-serialization-json` is now an `api` dependency (compile scope in the POM): `JsonElement` is
  part of KtSON's public API, and consumers could not compile code touching it (#39).
- `kotlinx-coroutines-core` is no longer a runtime dependency. Nothing in KtSON's API used it since
  the move to a synchronous API; the published POM now lists only `kotlinx-serialization-json`
  (and the Kotlin standard library). Projects that used coroutines without declaring them must now
  add the dependency themselves.
- `ReferenceResolver` is now internal. It was public by accident: nothing in the API accepts or
  returns one, and it now serves a single validation (#37).

## [3.1.0] - 2026-10-21

Additive release: no breaking changes and no changed verdicts.

### Added
- Standard JSON Schema output formats (2020-12 §12): `validate(instance, schema, format)` and
  `ValidationResult.toOutput(format)` return `FlagOutput`, `BasicOutput` or `DetailedOutput`,
  typed by the `OutputFormat` token; `toJson()` gives the standard JSON. `validate(instance, schema)`
  still returns `ValidationResult`. `Verbose` and `absoluteKeywordLocation` are not supported yet.
  Java calls the conversion as `ValidationOutputs.toOutput(result, OutputFormat.Basic.INSTANCE)`.
- The suite's `output-tests` run against Basic output for both drafts (`readOnly` skipped).
- Java-friendly API: `JsonSchema.fromString`/`fromElement`/`extractId` and `JsonPointer.resolve`/
  `encodeToken` are static, and defaulted parameters can be omitted from Java on the `JsonSchema`
  and `JsonValidator` constructors, the `JsonSchema` factories and `validate(instanceJson, schemaJson)`.
  The `Companion`/`INSTANCE` and all-argument forms keep working.

## [3.0.0] - 2026-10-15

Two breaking changes; see "Upgrading from 2.0.0" in the README for migration steps.

### Changed
- **Breaking error API change:** `ValidationError.instanceLocation` replaces the primary `path`
  field with an RFC 6901 JSON Pointer. Named constructor and `copy(path = ...)` arguments must
  migrate to `instanceLocation = ...`; positional construction and destructuring now use pointers.
  The deprecated `path` getter provides a lossy legacy display string; `toString()` uses pointers.
- **Breaking verdict changes:** numeric bounds, integer classification, `multipleOf`, and equality
  for `const`, `enum` and `uniqueItems` now use exact `Long`/`BigDecimal` arithmetic. Large
  integers and high-precision fractions no longer collapse through `Double`, and numeric strings
  remain distinct from numbers. Previously accepted rounded values and near-multiples may now fail
  validation; valid large integers such as `1e400` are accepted as integers.
- `propertyNames` errors point to the owning object and identify the rejected key in the message,
  including failures from boolean schemas and combiners.

### Fixed
- JSON Pointer `/` and `#/` now resolve to a member with an empty key instead of the root.
- Schema-structure errors report the right keyword location: nested `patternProperties` and
  `dependentSchemas` were reported under `properties`, and `allOf`, `anyOf`, `oneOf` and
  `prefixItems` sub-schemas were missing their keyword.

### Added
- 117 instance-location and JSON Pointer tests, including both drafts, nested causes, references,
  unusual keys, schema-structure errors and the deprecated accessor.
- Official `optional/bignum.json` coverage for both drafts and 88 numeric regression/concurrency tests.
- Three numeric performance benchmarks; integer fast paths and a cache of parsed schema limits
  reduce the cost of exact arithmetic. Decimal validation remains slower than approximate arithmetic;
  see `docs/SPEC_ARBITRARY_PRECISION_NUMBERS.md` for measurements.
- GitHub release notes list breaking changes in their own section, from a `!` after the commit
  type or a `BREAKING CHANGE:` footer.

## [2.0.0] - 2026-09-30

The public API is unchanged, so 2.0.0 is a drop-in replacement at compile time. The major version
reflects **changed validation verdicts**; see "Upgrading from 1.0.0" in the README.

### Changed
- **Breaking verdict changes:** format validation is much stricter. Of 879 official format cases,
  112 now answer differently (100 valid → invalid, 10 invalid → valid, 2 that previously threw).
  Most affected: `hostname` and `idn-hostname` (A-labels are decoded and validated),
  `uri-template` (full RFC 6570 grammar), the `uri`/`iri` family (percent-encoding, control
  characters, authority rules) and `regex` (ECMA 262 instead of Java syntax). This applies on
  default settings, since `formatAssertion` defaults to `true`.
- `ValidationError.schemaPath` is now always populated with the keyword location
  (e.g. `/properties/n/$ref/minimum`), so `toString()` output differs. Messages render numbers as
  written (`maximum 10`, not `10.0`) and quote the offending value.
- Dependency floor: Kotlin 2.4.0, kotlinx-serialization-json 1.8.1, coroutines 1.10.2.

### Fixed
- `pattern` no longer throws `PatternSyntaxException` on the ECMA 262 empty character classes
  `[]` and `[^]`; both now validate normally.

### Added
- Complete validation for all 19 supported formats.
- The official `optional/format` suite now runs: 1,748 assertions that previously did not run at
  all. Official coverage rose from 2,548 to 4,296 assertions, all passing.
- CI runs the official test suite, pinned to a known commit (`TEST_SUITE_REF`).

### Known Limitations
- Numeric comparisons go through `Double`, so `minimum`, `maximum`, `const` and `enum` can report
  valid for instances beyond 2^53 that violate the schema. Fixed in 3.0.0.

## [1.0.0] - 2026-06-05

First release.

### Added
- JSON Schema validator for Kotlin supporting Draft 2019-09 and Draft 2020-12, with a thread-safe
  synchronous API.
- 100% pass rate on the official JSON Schema Test Suite (2,548 assertions).
- Reference resolution: `$ref` with sibling keywords, `$anchor` and `$id`-based lookup,
  `$recursiveRef`/`$recursiveAnchor`, `$dynamicRef` dynamic scope, and remote schemas through the
  pluggable `schemaLoader`.
- `unevaluatedProperties` and `unevaluatedItems`.
- Format validators: email, uri, uri-reference, uri-template, iri, iri-reference, date, time,
  date-time, duration, ipv4, ipv6, uuid, hostname, idn-hostname, idn-email, json-pointer,
  relative-json-pointer and regex.
- Error messages with actual values and nested causes.
- **Stack overflow protection:** configurable recursion depth limit,
  `JsonValidator(maxValidationDepth = 1000)`. Covers nested schemas, circular `$ref`, combiners
  and conditionals; exceeding it yields an error with keyword `depth`. `ReferenceResolver` is
  stateless, since depth is tracked by the validator.
- Performance tests with schemas up to 50MB and data up to 20MB.
