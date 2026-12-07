# ADR 0009: Data types, included in data contracts by reference

- **Status:** Accepted, 2026-12-06; revised 2026-12-05 and 2026-12-06 (see "Revisions")
- **Date:** 2026-10-29
- **Scope:** portable catalog contract (`contracts/catalog`, wire v9: a new resource type,
  references inside JSON Schema, validation) and API contract (`contracts/api`), contract 2.2
- **Related:** [ADR 0002](0002-intermediate-releases.md) (drafts, releases, what counts as
  breaking), [ADR 0003](0003-catalog-identity-and-distribution.md) (catalog dependencies and
  aliases), [ADR 0006](0006-stencil-instances-by-reference.md) (stencils by reference, lexical
  scope)

## Context

Every template has its own data contract (`TemplateResource.dataModel`, a JSON Schema), and every
stencil its own parameter schema (`StencilResource.parameterSchema`). Templates of one catalog
mostly describe the same things: a customer, an address, an amount with a currency. Each template
writes them out again, so they drift apart, and a correction has to be made in every template.
Authors asked for two things: to define a structure once and include it in a template's
contract, and to use such a structure for a stencil's parameters instead of defining them by hand.

What already exists:

- A template's data contract is its `dataModel`. Contract 2.0 removed the API's unused `schema`
  member from the template DTOs, so there is one contract per template.
- `dataModel` is free-form JSON. The catalog validator checks that it is a valid schema, using
  JSON Schema 2020-12 as its default dialect (`PortableJsonSchema`), and checks the template's data
  examples against it. The contract itself does not name the dialect.
- The validator preloads two built-in schemas by `$id`
  (`https://epistola.app/schemas/richtext-inline-v1.json`, `…/richtext-block-v1.json`), and a
  `dataModel` can `$ref` them. An editor already offers them as field types beside text, number
  and date. A `$ref` to anything else is not described by the contract.
- A stencil's `parameterSchema` is a restricted subset (`ParameterSchemaValidator`): an object
  whose properties are primitives (`string`, `number`, `integer`, `boolean`) or arrays of
  primitives, with string formats `date` and `date-time`.
- ADR 0006 settled how a reusable resource is used: by reference, resolved in the same release or
  the dependency's pinned release, with breaks found when releasing.
- Contract 2.0 shipped wire v8 as a stable wire version. A new resource type is something a v8
  consumer cannot read whole (`CatalogDependencyRef.type` is a closed enum, and a v8 consumer
  refuses an unknown resource), so it needs a new wire version (`catalog-compatibility.md`, "What
  needs a new wire version").

Every template must keep a data contract of its own: it is what the template promises its callers,
and it is reviewed, marked ready and released with the template. Reuse must therefore not replace
the template's contract. It has to work as an inclusion inside it.

## Options

### How a contract includes a shared part

- **A. Copy on insert.** The editor offers shared snippets and copies them into the contract.
  Nothing is linked, so this removes the typing but not the drift.
- **B. An Epistola keyword** (`x-epistola-include: "address"`), expanded before validating. Every
  JSON Schema tool would see an unknown keyword and ignore it, so the schema would only mean what
  it says after Epistola has expanded it.
- **C. Standard `$ref` to a catalog resource.** The shared part is a resource of its own. A
  contract refers to it with `$ref` and a URI that names the resource. Any 2020-12 validator
  resolves it once the referenced schemas are preloaded by `$id`, the same way the richtext
  schemas already are.

### What the resource is called

- **`schema`.** Exact for a developer: the resource is a JSON Schema. But the word already means
  `$schema`, the wire version (`schemaVersion`), every `schema:` in the OpenAPI document, the
  JSON Schemas an authoring client reads, and, in editors, a template's own contract. It needs a
  sentence of its own to say that a shared schema is not a data contract.
- **`dataContract`.** The authors' own word. It blurs the line this ADR draws: a template's
  contract is a promise to its callers, and a shared part promises nothing.
- **`dataType`.** What an author meets: a field's type, chosen beside text, number, date and rich
  text. What a developer gets: a type, which a code generator makes of each `$defs` entry of the
  bundled contract. It clashes with JSON Schema's `type` keyword, which only a developer reads, in
  a context that tells them apart.

### What may stand beside a reference

JSON Schema 2020-12 lets a `$ref` carry sibling keywords, which apply together with the schema it
refers to.

- **A. Any keyword**, as JSON Schema allows: a contract can describe a use
  (`description`), give it a default, and narrow it (`required` inside the referenced type).
- **B. Annotations only** (`title`, `description`, `default`, `deprecated`, `examples`). Simpler
  to read, but it refuses standard JSON Schema with a rule and a finding code of its own, which
  allowing narrowing later would have to take back.
- **C. Nothing.** A contract could not even say what a field of a data type means in it.

### What the API returns

- **Stored.** The contract as written, references included.
- **Dereferenced.** Every reference replaced by the schema it points to. Self-contained, but
  impossible for recursive types, larger with every use, and it loses the shared names: a code
  generator makes `CustomerAddress` and `BillingAddress` where there was one `Address`.
- **Bundled.** The referenced schemas copied once into `$defs`, and every reference rewritten to
  point there. Self-contained, each schema included once, names kept.
- **A switch** (`?resolved=true`) on the existing responses, choosing between stored and resolved.

## Decision

### 1. A data type is a catalog resource (option C)

A new resource type, **`dataType`**, holds one reusable JSON Schema: `address`, `party`, `money`,
`currency`. In wire v9, `DataTypeResource` is
`{ type: "dataType", key, name, description, tags, metadata, schema, dataExamples }`. `key`
follows the one resource key rule. `schema` is a JSON Schema object without `$id`; the identity
comes from where the data type sits (part 3). Its root may be any type: an object (`address`), a
primitive with rules (`currency` as an enum of codes, `iban` as a pattern) or an array.

`dataExamples` is optional. Its entries (`DataTypeExampleEntry`) have a template example's key and
name rules, but `data` is any JSON value, because a data type's root need not be an object. Each
example is validated against the resolved data type when the data type is checked, and an invalid
one blocks the release. An example catches a mistake before any template includes the data type,
and gives an editor sample data. A template does not inherit the examples of the data types it
includes, but its examples can refer to them (part 1a).

A data type is content like any other resource. It is fingerprinted, edited in drafts, marked
ready, and released with its catalog. It has no version of its own (ADR 0002).

A data type is not a data contract. It promises nothing to a template's callers until a contract
includes it. The API, the editor and this contract call it a *data type*, and keep *data contract*
for a template's.

### 1a. An example can refer to a data type's example, where the value goes

A contract that includes `address` should not make every template type out an address again for
its examples. An example, a template's or a data type's, can therefore take a value from an example
of a data type, by reference, at the place in its data where the value goes:

```json
{
  "key": "invoice-utrecht",
  "name": "Invoice, Utrecht",
  "data": {
    "amount": 120,
    "billingAddress": { "$epistolaExample": "epistola:dataType/address#utrecht" }
  }
}
```

- **The reference** is an object whose only member is `$epistolaExample`. Its value is the data type's
  reference as part 3 writes it (`epistola:dataType/{key}` or `epistola:dataType/{alias}/{key}`,
  resolved as part 4 resolves it), with the example's key as the fragment. A data type's examples
  carry keys since wire v8, so the fragment always names one.
- **A whole example** is one reference: an example of a template whose contract is one data type
  can be `"data": { "$epistolaExample": "epistola:dataType/case-data#standard" }`.
- **The example is taken as it is.** An object holding `$epistolaExample` beside other members is not a
  reference but an error, so a used example cannot be changed in place. Whoever wants another value
  copies the example's data in its place instead, which an editor can offer as detaching it.
- **Only a data example reads the keyword, and no schema uses it.** `$epistolaExample` is read as a
  reference in a template's or data type's data examples and nowhere else: data sent to generate a
  document is data, whatever its members, and resolving never fetches anything outside the catalog
  and the catalogs it declares. A data contract, a parameter schema or a data type may not declare a
  property named `$epistolaExample`, nor hold the keyword anywhere in a `const`, `enum`, `default` or
  `examples` value: a default is filled into an example once it is resolved, so a reference-shaped
  default would arrive as data that reads like a reference. The name is Epistola's own rather than
  `$example`, so that real data is unlikely to use it at all.
- **Open property names stay open.** A schema that allows other members (`additionalProperties`, or a
  `patternProperties` pattern the keyword matches) is not refused: refusing every such pattern would
  rule out maps, and running authors' patterns against the keyword would be one more regex to bound.
  In a data example the keyword is a reference whatever the schema allows, so such an example
  cannot carry a member of that name as data, and no other data is affected.

An example therefore has two forms, as a contract does. The **stored** example holds references:
it is what is edited, what the catalog archive carries, and what the authoring operations return.
The **resolved** example is plain data, each reference replaced by the resolved data of the example
it names; a data type's example may itself refer to another data type's example, so resolving
repeats, and a cycle is refused. Everything that uses an example's data (validating it, previewing
with it, marking a template ready) uses the resolved form.

A changed example of a data type therefore changes every example that refers to it, as a changed
data type changes every contract that includes it, and within the same limits: at once in the same
catalog, and in another catalog when it moves its pin.

### 2. Every schema is JSON Schema 2020-12

A data type, and every `dataModel` or `parameterSchema` that includes one, is JSON Schema 2020-12.
That is the dialect the validator already uses by default; the contract now says so. A `$schema`
there may name 2020-12 (`https://json-schema.org/draft/2020-12/schema`, over `http` too, with or
without its empty fragment) or be left out; one naming another dialect is refused
(`CATALOG_SCHEMA_DIALECT_UNSUPPORTED`). A contract without `epistola:` references keeps the dialect
it declares, so existing contracts are not tightened by this rule. 2020-12 matters here for two
reasons:

- `$ref` may have sibling keywords (part 3b). In draft-07 they would be ignored.
- `unevaluatedProperties: false` closes an object composed with `allOf`. `additionalProperties:
  false` cannot do that, because it only sees the properties declared next to it.

**Formats are checked where data types are, and where a template asks.** In 2020-12 `format` is
only an annotation unless a validator is told to assert it, and validators differ in their default,
per dialect too: measured, networknt checks formats on its own in drafts 4, 6 and 7, not in 2019-09
or 2020-12, and ajv checks them whenever its client adds `ajv-formats`, whatever the dialect. So
whether formats are checked is not left to the dialect.

- **Where a data type is involved**, a value must match its `format` (`email`, `date`, `uuid` and
  the others the validator knows): a data type's examples, and the examples and data a contract
  including one judges. A data type means the same wherever it is checked.
- **A template's `checkFormats`** decides for its contract otherwise, in whatever dialect it is
  written: true, formats are checked; false, they are annotations, in draft-07 too. An editor
  writes it, true for a new contract. A contract that includes a data type is checked either way
  (`DataContracts.checksFormats`, `checksFormats` in npm).
- **Missing, the dialect decides, as before wire v9**: drafts 4, 6 and 7 check formats, 2019-09
  and 2020-12 do not (`SchemaDialects.formatsCheckedByDefault`, with shared cases and a test
  measuring the validator). So content from before wire v9 keeps what it checked with nothing
  migrated. Filling the setting in on migration instead was rejected: a v8 release's fingerprint
  is verified over its migrated content, so it would no longer match (measured), and a suite would
  rewrite stored, content-addressed releases.

The setting lives beside the schema, not in it, because a client's validator would not follow it
there: measured, ajv refuses a schema whose `$schema` is a meta-schema it was not given (a 2020-12
meta-schema with the format-assertion vocabulary would be the standard way to ask for format
checks) and, in its default strict mode, a schema with a keyword it does not know. The schema stays
plain JSON Schema, and a client that wants the suite's judgement reads `checkFormats` and configures
its validator to match.

**Why not mixed dialects.** The validator could judge a 2020-12 data type inside a draft-07
contract: measured, it honours an embedded resource's own `$schema`. A client cannot rely on that.
The bundle of part 8 is what a client validates with its own validator, and ajv, the most used one
in JavaScript, either refuses a draft-07 bundle holding a 2020-12 resource (its 2020-12 instance) or
silently ignores the data type's 2020-12 keywords (its draft-07 instance), so a client would accept
data the suite refuses. One dialect per schema where data types are involved avoids that.

**Relabelling.** A contract written in another dialect may come to include a data type. Declaring it
2020-12 is safe only when every keyword it uses means the same in both; the catalog module lists the
keywords that do not, per dialect (`SchemaDialects.relabelFindings`, `relabelFindings` in npm,
`CATALOG_SCHEMA_KEYWORD_CHANGES_MEANING` at each). The list follows the specifications, not one
validator: it names `dependencies`, a list in `items`, `additionalItems`, keywords beside a `$ref`
in draft 7 and earlier, the keywords later drafts brought (`unevaluatedProperties`, `minContains`,
`prefixItems`, …), draft 4's flag `exclusiveMinimum` and `id`, and 2019-09's recursive references,
each measured against the validator in a test; a dialect it cannot compare is named at `$schema`.
An editor relabels a schema the list finds nothing in, and otherwise names what is in the way, so a
schema is never relabelled into accepting something else. Checking formats is not on the list: it
follows from the data type and from `checkFormats`, as above, not from the dialect.

### 3. A reference is `$ref` with an `epistola:` URI

| `$ref` | Refers to |
| --- | --- |
| `epistola:dataType/{key}` | the data type `key` in the catalog of the document the reference is written in |
| `epistola:dataType/{alias}/{key}` | the data type `key` in the catalog that the declaration `alias` names (ADR 0003) |
| `https://epistola.app/schemas/…` | a built-in schema in the contract's set (part 3a) |
| `#…` | a location in the same schema, such as its own `$defs` |

Nothing else is allowed. An `epistola:` URI is never fetched, and neither is anything else, so
rendering never touches the network and a release always means the same thing. A built-in schema
is matched by its exact id, not by its domain: `https://epistola.app/schemas/other.json` is as
external as `https://schemas.example.org/address.json`, a relative `address.json` or a
`file:` URI, and all of them are refused. They are refused wherever a schema is checked: when a
contract, a parameter schema or a data type is saved, and when a draft is released, so an author
learns of it while they can still change it. A reference names a whole data type. A fragment into
one (`epistola:dataType/party#/properties/address`) is refused. Allowing fragments later is
additive.

`$ref` can appear anywhere in a schema: as a property (`"customer": { "$ref": … }`), as array
`items`, or at the root, directly or through `allOf`. A data type may refer to other data types,
and to built-in schemas (part 3a). A `#…` reference inside a data type points into that data type,
whatever document includes it.

### 3a. Built-in schemas belong to the engine, not to a catalog

Some schemas describe what the renderer accepts, not anyone's content. One example is the
rich-text documents that a `richTextVariable` node renders. A catalog author cannot define these
differently. They are therefore not catalog resources, not even in the system catalog. The contract
defines them, as it defines the component and style registries in `contracts/catalog/registry/`:

- **The set belongs to the contract.** Today it is `https://epistola.app/schemas/richtext-inline-v1.json`
  and `…/richtext-block-v1.json`, from `contracts/catalog/schemas/`. They are preloaded and never
  fetched. No catalog can provide or override a schema with one of their `$id`s.
- **They are versioned in their id**, because no catalog release versions them. A changed format
  gets a new id (`-v2`), shipped with an Epistola version. Content that uses it says so in
  `compatibility.epistolaVersions`, which V6 covers. The old id keeps validating.
- **Their identity is global.** An editor or a bundler recognizes rich text by its `$id`, without
  resolving an alias.
- **The ids keep their `https:` form.** They are identifiers, not locations. Changing them would
  rewrite every contract that uses rich text, for no gain.

Shipping them as data types in the system catalog was considered and rejected. A content release
would then pin what is really the renderer's input format. Whether a field is rich text would
depend on which alias names the system catalog. And an archive migration could not rewrite
existing references, because pointing them at the system catalog needs a pinned declaration of it,
which the migration cannot create without knowing a system release's fingerprint.

### 3b. Any keyword may stand beside a reference (option A)

A `$ref` may carry any sibling keyword, as JSON Schema 2020-12 allows, and both apply. A contract
can describe a use, give it a default, and narrow it:

```json
"billingAddress": {
  "$ref": "epistola:dataType/address",
  "description": "Where the invoice goes",
  "required": ["postalCode"]
}
```

Whether the field itself is required stays where it is for every field: in its parent's
`required`. Validation needs nothing more: the validator applies the siblings with the referenced
schema.

Tools that list a contract's fields (an editor's field tree, expression completion, a form built
from a contract, filling defaults, comparing two contracts) need one reading of a reference with
siblings, so that they agree. The catalog module provides it as the **field view** of a schema:

- a `#…` or `epistola:` reference is followed, and the schema it refers to is merged with the
  reference's siblings: keywords set on one side only are joined, `properties` that name different
  fields are joined, and `required` lists are united. On an annotation (`title`, `description`,
  `default`, `examples`, `deprecated`) set on both, the siblings win: a use describes itself;
- when both set another keyword differently, the two do not merge: the field view shows the
  referenced schema, and the siblings as rules it does not read;
- an `allOf` whose members merge the same way is merged in; any other composition stays as it is;
- a built-in reference (part 3a) is not followed: it is a type of its own, as rich text is in an
  editor;
- a reference already being followed on the way down is not followed again.

This is the reading Epistola Suite's contract comparison already uses for local references and
`allOf`; the field view extends it to `epistola:` references and fixes which annotation wins.

A narrowing at a use does not show where the data type is edited. Usage listings say which uses of
a data type carry siblings, so whoever changes the data type can see them.

### 4. References resolve like stencils, by alias, lexically

A reference resolves in the version that holds the document it is written in: a draft for a
reference written in a draft, a release for one in a release. For another catalog, it resolves in
the release that the declaration of its alias pins. An alias belongs to the catalog whose content
uses it: when catalog A includes `epistola:dataType/common/address`, and `address` refers to
`epistola:dataType/geo/country`, then `geo` is the alias that `common` declares, resolved through
common's pinned release, not A's.

Aliases are release content (ADR 0003): they are declared in `catalogDependencies`, and the V6
fingerprint covers them. They change only in a draft, and changing one rewrites no content. A
reference therefore cannot point anywhere else without a new release.

Diamonds are allowed. A may pin `geo` 1.0 while `common` pins `geo` 2.0. The template's contract
then contains two different `country` data types, and that is correct, because each part renders
with what it was released against.

A contract holds a reference, never a copy, so a changed data type changes every contract that
includes it. When it does follows from where the data type is:

- **In the same catalog**, at once: a data type changed in a draft changes, in that draft, every
  contract that includes it, and the draft's release carries both.
- **In another catalog**, when the including catalog takes the new release: the declaration of the
  alias pins a release (ADR 0003), so a new release of `common` changes A's contracts only once a
  draft of A moves its pin to it. Moving the pin is judged by what A uses of `common` (part 6).
  A release of one catalog therefore never changes what another catalog has already released, as
  for its stencils and themes.

### 5. Every reference is recorded as a resource dependency

A template or stencil that includes a data type depends on it, and so does a data type that
includes another, and so does a resource whose example refers to a data type's example (part 1a).
The manifest's resource index records these dependencies. A reference into
another catalog is a `CatalogDependencyRef` with type `dataType`. This lets the usage listing and
the release check see the references without parsing every schema again. Because they are part of
the index, V6 covers them.

### 6. Releasing checks the resolved contracts

A draft is not releasable while any schema, in a contract, a parameter schema or a data type, has:

- a reference to a data type that does not exist, or through an alias that no declaration gives
  (`CATALOG_DEPENDENCY_CATALOG_UNDECLARED`, as for every other reference);
- a fragment, or a reference outside part 3;
- a cycle of references, whether a data type includes itself directly or through others.
  Recursive types are refused for now; allowing them later is additive;
- a resolved contract that is not a valid schema;
- a property named `$epistolaExample` (part 1a).

Nor while any example has an `$epistolaExample` reference to a data type or an example that does not exist,
one beside other members, or a cycle of such references.

Each finding names the resource and a JSON Pointer to the reference
(`template/invoice dataModel /properties/billingAddress/$ref`). A reference inside a schema is
much harder to spot than a `themeCatalogKey`, especially after an alias was renamed.

The other checks work on the **resolved** contract:

- **Data examples** are validated, resolved (part 1a), against it. A change to a data type, or to
  an example of one, can therefore make another template's examples invalid, which blocks the
  release and names that template.
- **Defaults.** Rendering fills an absent property from its schema `default` before it validates
  the data, and the validator does the same for examples (`withDefaults`). Both read the field
  view (part 3b) to find the defaults, so a `default` beside a reference applies.
- **`readsTemplateData`** (ADR 0006, part 5) checks the paths a stencil reads against the
  resolved contract of each template that uses it.
- **Compatibility** (ADR 0002). Whether a change is `additive` or `breaking` is judged twice:
  - on each **data type** itself, by the rule for a contract: it must accept every value it
    accepted. Another catalog may include the data type, so narrowing it is breaking even when no
    contract of its own catalog includes it, just as a stencil's changed parameter is breaking
    whoever uses it. Removing a data type is breaking, as removing any resource is;
  - on each template's **resolved contract** and each stencil's **resolved parameter schema**, so
    that the release's reasons name the templates and stencils a data type's change reaches,
    together with the data type it came from.

  A catalog that moves its lock on a dependency judges the move by what it uses of the dependency
  (ADR 0002): a narrowed data type it does not include breaks nothing of it.

Marking a data type ready marks only that data type. Changing it does not clear the ready mark of
the templates that include it. This is the same rule as for stencils (ADR 0006): the release's
change list names the templates the change reaches.

### 7. Stencil parameters can come from a data type, within the parameter subset

A stencil's `parameterSchema` may `$ref` a data type in two places, and the validator checks the
parameter subset on the **resolved** schema in both:

- **At the root:** `"parameterSchema": { "$ref": "epistola:dataType/address" }`, when the data type
  is an object whose properties are primitives or arrays of primitives. The data type's
  properties are then the stencil's parameters: defined once, used by every stencil that shows an
  address. Siblings may add to it (part 3b), such as another parameter or a `required` list.
- **As one parameter:** a data type that is a primitive or an array of primitives (`currency` as a
  string enum, `iban` as a pattern).

The parameter subset keeps its shape, an object of primitives and arrays of primitives, but widens
within it, because a data type is written for contracts, which use more than the subset did:

- a type may allow null (`"type": ["string", "null"]`);
- any string format is accepted, not only `date` and `date-time`;
- value rules (`enum`, `const`, `pattern`, `minLength`, `maxLength`, `minimum`, `maximum` and the
  like) are allowed. Rendering does not enforce them on a parameter's value: the template's data is
  validated by the template's contract, and a parameter must not fail a document its template
  accepted.

A data type used at the root must have property names that follow the parameter name rule and use
no reserved name; a finding names the data type and the property.

An object as one parameter (`"address": { "$ref": "epistola:dataType/address" }` inside a
stencil's parameters) stays outside the subset.
[ADR 0012](0012-parameters-follow-data-contract-rules.md) has since allowed it, with the parameter
schema following the data contract rules. How a template binds an object to a parameter, and how an
editor shows it, is a separate decision. Once it is allowed, object data types work as
parameters without another change here, and a stencil parameter and a template field that include
the same data type can be bound without comparing their structure.

### 8. The API returns what is stored; a separate operation returns the bundled contract

**Authoring returns the stored form.** `TemplateDto.dataModel`, the stencil DTOs'
`parameterSchema`, a data type's `schema`, and the data examples of templates and data types come
back exactly as written, references included (part 1a for examples).
Everything else would break round-tripping: an editor that received an inlined contract would
write the copy back, and the reuse would be gone without anyone noticing. `ETag` and `If-Match`
cover the stored form.

**Callers get the bundled form from an operation of its own**, `getTemplateDataContract`, at
`…/releases/{release}/templates/{templateKey}/data-contract`. It returns one self-contained
JSON Schema 2020-12 document, the contract resolved in that release, as `application/schema+json`.
That is a deliberate exception to the versioned vendor media type that every other JSON response
uses: the response is meant to go straight into validators and code generators, which recognise
the registered type. The document's shape is JSON Schema's, not the API's, so the API version has
nothing to say about it.

The bundled form is computed from the release for each request and stored nowhere. Only the
response copies the data types in; the stored contract keeps its references (part 4):

- each data type the contract reaches, directly or transitively, is copied once into the
  response's `$defs`, and each reference to it is rewritten to `#/$defs/{name}`. A `#…` reference
  inside a data type is rewritten to point into its place in `$defs`
  (`#/$defs/address/$defs/line`). The response carries no `$id`, so tools that handle only local
  references can read it (quicktype, openapi-generator, older validators). A built-in schema
  that the contract reaches (part 3a) is copied in the same way, named by its id's file name
  without `.json` (`richtext-block-v1`), so the document needs nothing it does not contain;
- `{name}` is the data type's key for the template's own catalog, and `{catalogKey}.{key}` for
  another catalog, using that catalog's **real** key, never the alias. Aliases are internal
  wiring. If names came from aliases, renaming one in the next release would rename the types
  every caller generates, without any structural change;
- only a genuine clash qualifies a name further: two different data types that would get the same
  name, from a diamond (part 4) or from two dependencies with the same key. The name then becomes
  `{namespace}.{catalogKey}.{key}`, and then `…@{version}`. Names that still clash differ only in
  what no name shows (the registry, or a namespace one catalog leaves out), and are numbered
  `…~1`, `…~2` in the order the contract reaches them, past any name already taken. The template's
  own `$defs` keep their names; a data type that collides with one is qualified in the same way,
  and never ends up with one. A clash can appear in a later release without the contract changing,
  so a client finds a definition by following a `$ref`, never by building a path from a key;
- it is read-only. Nothing stops a client from writing it back as a contract, but that stores a
  copy, and the editor never does it.

`validateTemplateData` validates against the resolved contract, so its behaviour for callers does
not change. The field schemas its result carries (`invalidFields[].schema`, `missingFields[].schema`)
already have local `$ref`s inlined and keep rich-text references as their id. `epistola:`
references are inlined like local ones, because a caller cannot resolve them; built-in references
keep their id (part 3a).

A caller that validates in-process (the clients' `TemplateDataValidator` extension point) needs a
self-contained schema too. It should take it from `getTemplateDataContract`, not from
`TemplateDto.dataModel`, and the clients' documentation says so.

The **switch** option is rejected. One field would then mean two things depending on the request,
generated clients would type it the same either way, and a resolved form would be one `PUT` away
from replacing the stored one.

The **catalog archive** always stores references. It carries the data types as resources, and the
data types of dependencies come with the dependency's own release. Its examples keep their
`$epistolaExample` references the same way.

### 9. Wire v9

Data types arrive in **wire v9**, in a minor contract release (2.2). Wire v9 is wire v8 plus
`DataTypeResource`, `DataTypeExampleEntry`, `dataType` as a resource type in the manifest's index
and in `CatalogDependencyRef.type`, and the reference rules of part 3. It renames and removes
nothing, and references v8's frozen template document schemas unchanged.

- **The v8 → v9 migration changes no content.** An archive at v8 holds no data type, so there is
  nothing to convert, and a template without `checkFormats` keeps what its dialect checked
  (part 2).
- **A producer built on contract 2.2 writes v9**, whatever the release holds, as every wire
  version so far has been written.
- **An older consumer refuses a v9 archive as a whole** (`CATALOG_SCHEMA_TOO_NEW`), instead of
  reading part of it, as the compatibility rules expect: an old consumer is not expected to read
  a newer wire version, and an installation that receives one upgrades.

A producer always writes v9, data types or not. So while two installations run different
versions, the newer one's releases do not install on the older one at all: promoting a release
from acceptance to production stops until production is upgraded too, and so does publishing to an
Exchange built on an older contract. The installation that receives releases is upgraded first.
Writing v8 where it suffices would avoid that, but every later wire change would then have to say
which version it needs, and the writer would have to find the lowest one a release fits. The
schemas cannot decide that alone: a v8 consumer refuses a component type it does not know, which
v8's schemas accept as a free string.

One rule does tighten existing content: a reference outside part 3, such as a `dataModel` that
refers to a schema on the web. Such a contract does not work today either. The catalog validator
(networknt 3.0.7, as configured in `PortableJsonSchema`) does not fetch it: an `http` reference to
a local server that would have answered received no request. Instead the reference goes unnoticed
when the template has no data examples, and when it has one, `CatalogValidator.validate` throws a
`SchemaException` instead of reporting a finding. Epistola Suite's own validator behaves the same
way: it accepts such a contract when saved, and generating from it fails with that exception.
Part 3 and part 6 turn both into findings: saving such a schema is refused from contract 2.2 on.
Installing a release that already holds such a reference reports it as a notice and does not
refuse the release, so what is installed keeps installing; the reference blocks the next release
of the catalog that holds it.

## Consequences

- **Wire v9:** `DataTypeResource` and `DataTypeExampleEntry` in `resource-detail-v9`, `dataType` as
  a resource type in the manifest's index and in `CatalogDependencyRef.type`, the generated
  TypeScript types, `CatalogWireSchema.CURRENT_VERSION` 9 with the empty v8 → v9 migration, a
  template's `checkFormats` (part 2),
  `wireSchemaVersion` in the API's `x-epistola-catalog-contract`, and the conformance and golden
  fixtures. The dialect rule of part 2 applies to `dataModel` and `parameterSchema`.
- **Catalog validation:** reference parsing and resolution (part 3 and 4), the checks of part 6
  with new codes for an unknown data type, a fragment, an external reference and a cycle, the
  external reference refused when a schema is saved (part 3), the parameter subset, widened, on
  resolved schemas at the root and per parameter (part 7), `withDefaults` reading the field view,
  and data type compatibility. For examples (part 1a): resolving `$epistolaExample` references, with codes
  for an unknown data type or example, a reference beside other members, a cycle, and a property
  named `$epistolaExample`.
- **Shared reading of a contract:** resolution, bundling (part 8), the field view (part 3b) and
  resolving examples (part 1a) live in the catalog module, exported to Kotlin and TypeScript with
  parity tests, so Suite, Exchange and the editor resolve and read a contract the same way. The
  module also exports the built-in set of part 3a, instead of keeping it as a list inside the
  validator.
- **API:** data type operations within a release (`listDataTypes`, `getDataType`,
  `createDataType`, `updateDataType`, `deleteDataType`, `markDataTypeReady`,
  `listDataTypeUsage`), following the stencil operations, `ETag` and `If-Match` included; the
  usage listing says which uses carry siblings. A `dataTypes` consumer permission. A release's
  changes list data types. `getTemplateDataContract`, whose `application/schema+json` response
  the clients' `Accept` handling (`ContractMediaTypes`, the Node client's `CONTRACT_OPERATIONS`)
  must carry as the one exception. A template's `checkFormats` (part 2) on the template operations
  that carry its contract; `getTemplateDataContract` returns the schema alone, so it cannot. Every client, its README, and a conformance driver action and
  scenario for each new operation, including one that checks the media type. All of it is
  additive, so contract 2.2 is a minor release.
- **A reference to a data type that is not there** blocks the release (part 6), as a reference to
  a missing stencil does. Whether a producer lets an author delete a data type that is still used
  is its own choice: Epistola Suite refuses it, as it refuses deleting anything in use.
- **A change to a data type reaches every template that includes it**: at once in its own
  catalog, and in another catalog when that catalog moves its pin (part 4). The release's change
  list, and the planned release preview (ADR 0006), name those templates.
- **Implementations:** Suite and Exchange resolve references when they validate, render and
  compare releases. The contract describes the behaviour; Suite may not implement it yet.

## Open questions

- **Selecting a release by range or environment.** A caller can address a release by version or
  id. A variant that selects the release the way `validateTemplateData` does (`versionRange`,
  `environmentKey`) can be added if callers need it.
- **Objects as stencil parameters** (part 7): how a template binds an object to one parameter, and
  how an editor shows it.
- **Resolved examples for callers.** `getTemplateDataContract` could carry the template's resolved
  examples as the bundled schema's standard `examples` annotation, so a caller has sample data
  without the authoring operations. Additive, if callers ask for it.

## Revisions

**2026-12-05**, before acceptance:

- The resource is called `dataType` (`epistola:dataType/…`, `listDataTypes`, the `dataTypes`
  permission) instead of `schema`, after weighing the name from an author's and a developer's
  side (Options, "What the resource is called").
- Wire v8 has shipped in contract 2.0, so data types arrive in wire v9 with a contract minor
  (part 9). The earlier text changed v8 in place. Releases without data types are written at v9
  too: a producer always writes the current wire version (part 9).
- A built-in schema is matched by its exact id, and every other URL is refused when a schema is
  saved as well as when it is released (part 3).
- A contract holds a reference, never a copy: when a data type's change reaches it, in its own
  catalog and through a pin, is spelled out (part 4); only the response of
  `getTemplateDataContract` copies data types in (part 8).
- A data type's root may be any type, and its examples hold any JSON value
  (`DataTypeExampleEntry`); the earlier text reused the template's object-only example entry,
  which left a primitive data type without examples.
- Siblings beside a reference are allowed explicitly, after the options were weighed, and the
  catalog module provides one field view of a contract (part 3b). A `#…` reference inside a data
  type is rewritten when bundling (part 8).
- A stencil's `parameterSchema` may refer to a data type at its root, making its properties the
  stencil's parameters, and the parameter subset widens within its shape: null in a type, any
  string format, value rules (part 7).
- Compatibility judges a data type itself as well as the resolved contracts that include it,
  because another catalog may include a data type its own catalog does not use (part 6).
- A reference resolves in a draft as it does in a release (part 4).
- Why one dialect rather than mixed ones, measured, and when a schema may be relabelled 2020-12
  (part 2): the keywords that change meaning are listed per dialect, with shared cases.
- The dialect rule of part 2 is enforced (`CATALOG_SCHEMA_DIALECT_UNSUPPORTED`), and formats are
  checked where a data type is involved: 2020-12 alone left them unchecked, which pushed a producer
  towards draft-07 to keep them, where siblings of a reference are ignored.
- Whether a contract's formats are checked is a template's `checkFormats`, beside the schema;
  missing, the dialect decides as before, so nothing is migrated (part 2). Measured: ajv follows
  neither a format-asserting meta-schema nor an unknown keyword in the schema, and a v8 release's
  fingerprint would not survive a migration that set the setting.
- An example can refer to an example of a data type with an inline `$epistolaExample` reference, taken as
  it is; an example has a stored and a resolved form, as a contract has (part 1a).

**2026-12-06**, at acceptance, after a review of the API and the catalog module:

- Every code a data type operation refuses a schema or an example with is registered in the API's
  `x-validation-codes` (kind `domain`), so a 400 says why; a test holds the registry to the catalog
  module's codes.
- Which `$schema` names JSON Schema 2020-12 is decided in one place, as relabelling reads it
  (`http` and `https`, with or without the empty fragment); the check refused the `http` spelling.
- A usage entry names its resource in `resourceName`, beside `resourceType` and `resourceKey`.
- `listDataTypes` searches name and description, as `listStencils` does.
