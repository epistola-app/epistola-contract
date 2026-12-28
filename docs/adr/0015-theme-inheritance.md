# ADR 0015: A theme can inherit from other themes

- **Status:** Accepted
- **Date:** 2026-12-28
- **Scope:** portable catalog contract (`contracts/catalog`: theme resource, validation, wire v9) and
  API contract (`contracts/api`), contract 2.2 (additive)
- **Related:** [ADR 0002](0002-intermediate-releases.md) (what a change does to the release number),
  [ADR 0003](0003-catalog-identity-and-distribution.md) (dependencies, aliases, pins),
  [ADR 0007](0007-themes-per-catalog.md) (themes and presets per catalog),
  [ADR 0009](0009-data-types-by-reference.md) (references, stored and resolved forms),
  [ADR 0014](0014-server-features.md) (server features); epistola-suite#1550

## Context

An organisation typically has one house style, a variation of it per department, and catalogs per
domain. A theme cannot build on another: ADR 0007 has exactly one theme style a render, and
themes are never merged. A department's theme therefore repeats the whole house style to change one
colour, and a correction to the house style has to be made in every copy.

ADR 0007 left room for this: "every theme field stays optional, so a 'based on' theme that overrides
only what differs can be added without breaking existing themes".

What exists already and is reused here:

- A theme can be named across catalogs, by key and the alias of a declared dependency.
- A release renders with the dependency releases it pins, direct and transitive.
- A theme's parts are `documentStyles`, `pageSettings`, `blockStylePresets`, `defaultBlockStyles` and
  `spacingUnit`.

One detail limits the choices. `PageSettings.format` and `orientation` have defaults (A4, portrait) in
the schema and in the Kotlin model, so a theme that leaves them out reads as one that chose A4
portrait. Every other member of a theme can be told apart from one that was left out.

## Options

### How a theme reuses another

- **A. Copy.** Start a theme as a copy. This is possible today and is what drifts.
- **B. A list of themes per template or catalog**, merged in order. Every template or catalog would
  have to repeat the right list, and the department's style would have no name of its own.
- **C. One base per theme.** A theme names the theme it inherits from and holds only what differs. All
  that is shared must then sit in one line of themes. A department that wants the house style of the brand
  catalog and the table and form styles of a domain catalog, which do not know each other, has to copy one
  of them.
- **D. Several bases per theme**, in order. Covers that case. Needs a rule for which base wins, and an
  author cannot see from the theme alone where a value comes from.

### The name

`basedOn` reads as information about where a theme came from, not as something that changes how it looks.
`imports` already means bringing a catalog into an installation, and suggests that styles become
available rather than apply. `extends` is a reserved word in Java, so clients would get an altered name.
`inheritsFrom` says what happens.

### Page settings

- **A. Member by member**, `format` and `orientation` included. Needs "left out" to differ from "A4",
  so a new type without the defaults. That changes the type of `pageSettings` in every client and in
  the Kotlin model.
- **B. As a template overrides them today**, with what can be left out inherited: a theme that sets
  page settings decides the paper; margins, per side, and the background are inherited.

## Decision

### 1. A theme lists the themes it inherits from (option D)

`ThemeResource` gains an optional `inheritsFrom`: a list of theme references, `{key, catalogKey?}`, each with
the shape and rules of `catalog.defaultTheme`. `catalogKey` is the alias of a declared dependency, and is
left out for a theme of the same catalog. A theme named here is called a **base**. No list and an empty
one mean the same: the theme inherits nothing.

```json
{
  "type": "theme",
  "key": "parks",
  "name": "Parks department",
  "inheritsFrom": [
    { "key": "house-style", "catalogKey": "brand" },
    { "key": "form-styles", "catalogKey": "permits" }
  ],
  "documentStyles": { "color": "#1f5130" },
  "blockStylePresets": {
    "heading": { "label": "Heading", "styles": { "color": "#2e7d32" } }
  }
}
```

A base may have bases of its own. A theme and everything it inherits from are at most **ten** themes. A
theme never inherits from itself, directly or through others.

ADR 0007's order for choosing a theme does not change. It still picks exactly one theme; that theme is
then resolved with its bases. A template, variant or catalog never needs to know that a theme has any.

### 2. What the theme sets wins; the rest comes from the base

The bases are applied in the order of the list, so a later one wins over an earlier one, and the theme
itself comes last and wins over all of them. Two rules make the order complete:

- **A theme comes after its own bases**, whatever the order of a list that names both.
- **A theme reached more than once counts once**, where it is reached first: before every theme that
  inherits from it. When the house style and the form styles both inherit from a basic theme and the house
  style makes its text green, the form styles do not bring the basic colour back.

At each step, "the base" being the result so far:

| Part | Rule |
| --- | --- |
| `documentStyles`, `defaultBlockStyles` | per style key |
| `blockStylePresets` | the presets of both; a preset with the same key is merged, below |
| a preset's `styles` | per style key |
| a preset's `label` | the theme's own (it is required) |
| a preset's `applicableTo` | the theme's own when present, an empty list (all types) included; else the base's |
| `pageSettings` | absent: the base's. Present: its `format` and `orientation`; each margin side and `backgroundColor` it leaves out come from the base (option B) |
| `spacingUnit` | the theme's own when present, else the base's |
| `key`, `name`, `description`, `tags`, `metadata` | never inherited |

- **A value is replaced whole.** A `fontFamily` reference is one value: its members are not mixed.
- **A shorthand replaces its sides.** `margin`, `padding` and `border` set by a theme drop the sides
  (`marginTop`, …) its base set. Otherwise the base's `marginTop` would beat the theme's `margin`,
  because within one map a side beats the shorthand. A side set by a theme needs no rule: it already
  beats the base's shorthand.
- **`sp` follows the resolved unit.** An inherited `2sp` uses the `spacingUnit` of the resolved theme,
  so a department that sets its own unit scales the inherited spacing too.
- **Nothing can be unset.** A theme can give an inherited style another value, but cannot remove an
  inherited style or preset. A null style is ignored, as today. A way to unset can be added later.
- **Defaults come last.** Rendering defaults fill only what none of the themes sets.

Because `format` and `orientation` read as A4 portrait when left out, a theme that only wants another
margin must also state the paper it wants, and no longer follows the inherited paper. An editor fills in
the base's values when an author starts overriding page settings.
This is accepted: the alternative changes the type of `pageSettings` in every client.

### 3. References mean what they mean where they are written

Bases resolve like stencils and data types: in the version that holds the theme, and for another
catalog in the release its declaration pins. The same goes for a font named by one of the themes:
its alias is read in the catalog of the theme **that wrote the value**, not of the theme that inherits
it. A department inherits the house font without declaring the catalog that holds it.

A resolver must therefore keep, with each inherited font reference, the release it was written in. The
merged styles alone are not enough.

### 4. Changes arrive as for any reference

- **In the same catalog**, a changed base changes the themes that inherit from it at once, in that draft.
- **In another catalog**, it arrives when the catalog moves its pin and is released. A new house style
  never changes a department's released documents by itself.

For the release number, changing `inheritsFrom`, its order included, is a minor change, as another
`defaultTheme` is. A change inside a base is judged in the base's own catalog, as a theme's content is
today. `deleteTheme` answers 409 while another theme in the draft inherits from the theme, as it does while
a template names it.

In a merge (ADR 0005), `inheritsFrom` is one value: its order matters, so two changed lists are a conflict.

### 5. Validation

A draft cannot be released, and an archive is invalid, when a theme:

- names a base that does not exist (`CATALOG_RESOURCE_REFERENCE_MISSING`) or an undeclared alias
  (`CATALOG_DEPENDENCY_CATALOG_UNDECLARED`), as for every reference;
- inherits from itself, directly or through its bases (`CATALOG_THEME_BASE_CYCLE`);
- has more than ten themes in all, itself included (`CATALOG_THEME_BASES_TOO_MANY`).

A base in a catalog that is not at hand is not followed further, as data types are.

Checks that ask what a theme styles use the resolved theme. The finding of ADR 0007 for a preset a
theme does not style is not reported when a base styles it.

### 6. The API returns what is stored, and the resolved theme separately

- `ThemeDto`, `CreateThemeRequest` and `UpdateThemeRequest` gain `inheritsFrom` (a list of `CatalogThemeReference`).
  The other members keep holding only what the theme itself sets; a client that wrote back a resolved
  theme would turn it into a copy.
- In `UpdateThemeRequest` a null member keeps its value. An empty `inheritsFrom` removes the bases, as an
  empty `presets` does for a catalog. The other two members a base makes worth removing need flags, as
  `clearDefaultTheme` does: `clearPageSettings` and `clearSpacingUnit`. Today a client sends `spacingUnit: 4`
  to go back, which in a theme with a base would override the base.
- A new operation, `getResolvedTheme` (`…/themes/{themeKey}/resolved`), returns the merged theme, the
  themes it was resolved from, the strongest first, and for each value the theme it came from. An editor needs that to show what is
  inherited, and a caller to read an inherited font reference. It is read-only.
- An older server ignores `inheritsFrom` and stores a theme without its bases, so `theme-inheritance` is added
  to `ServerFeature` (ADR 0014).

### 7. Part of wire v9

`inheritsFrom` joins wire v9 before contract 2.2.0 is final, rather than waiting for a version of its own in
2.3. Installations then upgrade once for data types and theme bases together, and the feature is
optional: a theme without `inheritsFrom` is written, and fingerprinted, as before.

The cost is that the release candidates of 2.2 write and read v9 without it. Their archives stay valid.
A consumer built on one refuses an archive whose theme has a base, because the v9 schema closes
`ThemeResource` to members it does not know; it does not render the theme without its house style. The
answer is to move from the release candidate to 2.2.0. After 2.2.0, v9 is fixed.

## Consequences

- **Catalog module:** `inheritsFrom` in the model and schemas, the reference in the catalog's dependency
  index and `CatalogReferences`, the checks of part 5, and the resolver of parts 2 and 3 in Kotlin and
  TypeScript with shared cases, so that rendering, the editor and Exchange agree.
- **API:** the members, flags, operation and feature of part 6, in all five clients, the server stubs
  and the conformance scenarios.
- **Suite:** rendering, previews and the editor use the shared resolver. Fonts are now resolved in one
  catalog per theme, and must be resolved per value (part 3). The theme editor shows what is inherited
  and from where, and lists the themes that inherit from a theme.
- **Existing themes** have no base and render exactly as before.
- **ADR 0007** stays in force, except its statement that themes are never merged.

## Not decided here

- **Unsetting** an inherited value. It can be added later.
- **Default values for presets and font roles** (epistola-suite#1059). They would sit below all
  the themes, where the rendering defaults are now.
- **Choosing a theme per generation request or per installation.** With this ADR a brand can be a small
  theme on a shared base, but how a render picks it is a separate decision.
- **Telling a catalog that a newer release of its base exists**, which ADR 0007 calls a suite feature.
