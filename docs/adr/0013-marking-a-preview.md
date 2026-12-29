# ADR 0013: Marking missing, invalid and used data in a preview

- **Status:** Proposed
- **Date:** 2026-12-24
- **Scope:** API contract (`contracts/api`), contract 2.x (additive, alpha)
- **Related:** ADR 0011 (completing generation data in a form), whose rules on ignored request
  members and on empty data this follows; ADR 0014 (server features)

## Context

`previewDocument` renders one document at once, and refuses data that breaks the template's data
contract with `template-data-invalid`. Three things people want from a preview it cannot do:

- **See the document before all the data is there.** An author trying a template, or a case worker
  with half a case, gets an error listing fields rather than a document showing where they matter.
- **See the document although some data is wrong.** Test data with a text for an amount, or a date in
  another format, is refused as a whole, while the rest of the document would have been useful.
- **See where the data ends up.** Reviewing a letter, one wants to know which text is fixed and which
  came from the data, and also what the data decided without appearing: a paragraph shown because of
  an income is as much a use of that income as the amount in a table.

The rendering is Epistola Suite's, which may not implement this yet. This decides what a caller asks
for, what it can rely on, and how the awkward cases come out, so that they are not decided by
accident.

## Options for the request

1. **Separate operations**, `previewDocumentWithMissingData` and so on. Every selection rule of a
   preview is copied, and the features cannot be combined.
2. **One mode**, `mode: normal | missing | invalid | used`. Combining them needs a value per
   combination.
3. **An optional object with a boolean per marking**, `markings: { missingData: true }`. It does not
   say that the request also stops being refused, which is the larger effect: a reader has to know
   that asking for a marking relaxes the check.
4. **An optional object that says what to do with each kind of data**, `dataHandling:
   { missing: refuse | mark }`.

## Decision

Option 4, marked alpha (`x-experimental`). `PreviewDocumentRequest` gains `dataHandling`
(`PreviewDataHandling`), appended last:

| Member    | Values           | When omitted or null |
| --------- | ---------------- | -------------------- |
| `missing` | `refuse`, `mark` | `refuse`             |
| `invalid` | `refuse`, `mark` | `refuse`             |
| `used`    | `plain`, `mark`  | `plain`              |

The values name the outcome, so a request shows that checking is relaxed, and a later outcome is a
new value rather than another switch. A request without it behaves exactly as before, refusal
included.

`missing` and `invalid` are separate because they are different questions. A half-filled case has
gaps by design, and its caller still wants to hear that an amount is a text; someone trying out test
data wants neither to stop them. With both at `mark`, no data is refused for breaking the contract.

The response stays a PDF. Returning JSON with the PDF and a list of places was considered, but it
changes the response type of an operation every client has, and the point is what a person sees on
the page. A caller that wants the missing fields as data has them from `validateTemplateData`, except for a
draft it can only name by `releaseId`: that operation takes none.

### Knowing whether the server supports it

A server may ignore a request member it does not know, and a PDF cannot say so. A caller that asked
for `used: mark` and got an ordinary document would take data for fixed text. So the feature has a
name, `preview-data-handling`, in the `features` a server reports in `ping` (ADR 0014), and a caller
checks that before offering it.

A response header naming the markings applied was considered. It says so only after the request, most
clients have to call a variant of the operation to read it, and once a server supports the feature it
says nothing new.

### What is missing

Missing is what the caller has *not supplied yet*; invalid is what it supplied incorrectly. Every
violation of the data contract is one or the other, so that each has exactly one setting.

| The data has                                                     | It is                                  |
| ---------------------------------------------------------------- | -------------------------------------- |
| no value for a required member                                   | missing                                |
| no value, and the contract has a default                         | not missing: the default applies first |
| null, or an empty text, that the contract refuses                | missing                                |
| fewer items than `minItems`, or members than `minProperties`     | missing                                |
| no required object, such as `customer`                           | every use of a member of it is marked  |
| no optional value                                                | not missing                            |
| an optional object without one of its required members           | that member is missing                 |
| an empty list the contract allows                                | not missing: it renders empty          |
| a value of the wrong type, format, range or enumeration          | invalid                                |
| more items than `maxItems`                                       | invalid                                |
| a member the contract does not allow                             | invalid, and used nowhere              |

This is not how `validateTemplateData` and `template-data-invalid` sort the same faults: their
`missingFields` are absent fields only, and an empty value the contract refuses is in `invalidFields`.
Those lists say what to ask for and what to correct, and existing callers rely on them; here the
question is whether the document is unfinished or wrong. A caller that wants a PDF whatever the data
sets both to `mark`.

An empty text counts because it is what a form sends for a field nobody filled in. A rule that
applies only in some cases (`if`/`then`, `oneOf`, `dependentRequired`) follows the same test: what
supplying more data would solve is missing, the rest is invalid.

A template without a data contract requires nothing, so nothing is missing or invalid.

**Empty data is not example data.** A server may today fall back to a release's example when a
preview's data is empty. With `missing: mark` that would answer "what is missing" with a complete
document, so `{}` is taken as given.

### Where missing data shows

The marking belongs where the value would have been, and the hard cases are the places where nothing
would be:

- **A list with too few items.** With zero of at least one, a table renders no row, so nothing in the
  document would show that anything is missing. It renders the items it has and **one** placeholder
  item whose values are all marked. One, not `minItems` of them: a contract asking for 50 should not
  fill three pages. The marking says how many are missing.
- **A computed value.** The sum of prices of which one is missing is not the sum of the others.
  The whole result is replaced by the marking, and an expression that fails for lack of data is
  marked rather than failing the preview.
- **A condition that cannot be decided.** Leaving the content out hides both the content and whatever
  it lacks. It renders, marked as conditional on the missing value. A server whose template has
  content for both outcomes shows both, each marked.
- **An image or a barcode** is a marked box, at the size the template gives it.
- **A value used nowhere.** No spot, no marking. Listing it on an extra page was considered: the
  caller can get it from `validateTemplateData`, and an extra page is not in the document.

### Where invalid data shows

An invalid value is there, and seeing it is how someone recognizes the mistake, so the marking goes
with the value rather than in its place:

- **Shown as supplied**, as plain text. Converting "12,50" to an amount would show a document the
  real data never produces.
- **Formatted or computed from it**: the result, marked, when there is one. A price below its minimum
  still adds up, and the total is marked. A text in a sum does not, and the marking replaces the
  result.
- **Too many items** all render, and the list is marked: cutting it off would hide data. **Something
  that is not a list** where a table needs one gives one placeholder item, as a list with too few
  items does, or the table would vanish.
- **A condition** is decided when it can be, since that is what the value does, and its place is
  marked. Otherwise its content shows, as with missing data.
- **An image, a barcode or a link** made from an invalid value is not made: a marked box or the plain
  text. Data that failed its check must not decide what the server fetches.

### Presented or evaluated

A highlight that treats every use alike marks a whole paragraph as "data" because its condition
reads one flag, which is wrong for someone checking what text came from the case. So there are two:

| Use                                                          | Kind                                 |
| ------------------------------------------------------------ | ------------------------------------ |
| `{{customer.name}}`                                          | presented                            |
| a date or an amount, formatted                               | presented                            |
| a total, a joined name, a count                              | presented                            |
| an image or barcode made from data                           | presented                            |
| the condition around a paragraph                             | evaluated                            |
| the list a table repeats over                                | evaluated; its cells are presented   |
| `vip ? "Dear friend" : "Dear sir or madam"`                  | evaluated: both texts are fixed      |
| `married ? partner.name : "none"`                            | `married` evaluated; `partner.name` presented when shown |

Formatted or not makes no difference: the reader sees the value either way. The test is whether the
value reaches the page, not how complicated the expression is. Telling the last two rows apart needs
analysis of the expression, which cannot always succeed; then the place is presented, because a
reviewer who checks one place too many loses less than one who trusts data as fixed text.

An evaluated use can leave nothing on the page: a false condition, an empty list. A marking stands
there, or the highlight would hide the decisions that removed content.

A place can be both, and shows both. Missing and invalid win over used, since those are what someone
has to act on. A place that needs both a missing and an invalid value is marked as missing, because
nothing can be shown there, and names both.

### What the contract leaves to the server

Colors, labels, a legend and the exact text of a marking. It asks only that the four kinds differ
clearly and **not by color alone**, so that they survive a black-and-white print and a color-blind
reader. Markings may move lines and pages.

## Consequences

- Nothing changes for a request without `dataHandling`, or for generation: documents that count are
  never rendered with data missing or invalid. `generateDocument` still accepts such a request, and the
  item fails when it renders.
- A marked preview names fields of the data contract to a caller with only `DOCUMENT_GENERATE`. The
  refusal it replaces already did.
- Every client sends it as given, held by two conformance scenarios: one with every marking, one that
  leaves `missing` and `invalid` out. No scenario can check the markings in the PDF; the rules above
  are for the server's own tests.
- Alpha: the members and the rules may change once Suite has built it.
