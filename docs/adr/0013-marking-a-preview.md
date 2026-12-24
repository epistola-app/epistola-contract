# ADR 0013: Marking missing and used data in a preview

- **Status:** Proposed
- **Date:** 2026-12-24
- **Scope:** API contract (`contracts/api`), contract 2.x (additive, alpha)
- **Related:** ADR 0011 (completing generation data in a form), whose rules on ignored request
  members and on empty data this follows

## Context

`previewDocument` renders one document at once, and refuses data that breaks the template's data
contract with `template-data-invalid`. Two things people want from a preview it cannot do:

- **See the document before all the data is there.** An author trying a template, or a case worker
  with half a case, gets an error listing fields rather than a document showing where they matter.
- **See where the data ends up.** Reviewing a letter, one wants to know which text is fixed and which
  came from the data, and also what the data decided without appearing: a paragraph shown because of
  an income is as much a use of that income as the amount in a table.

The rendering is Epistola Suite's, which may not implement this yet. This decides what a caller asks
for, what it can rely on, and how the awkward cases come out, so that they are not decided by
accident.

## Options for the request

1. **Separate operations**, `previewDocumentWithMissingData` and so on. Every selection rule of a
   preview is copied, and the two features cannot be combined.
2. **One mode**, `mode: normal | missing-data | data-usage`. Combining them needs a fourth value, and
   each later marking doubles the list.
3. **An optional object with one switch per marking**, on the existing request.

## Decision

Option 3, marked alpha (`x-experimental`). `PreviewDocumentRequest` gains `markings`
(`PreviewMarkings`), appended last, with two booleans that default to false: `missingData` and
`dataUsage`. A request without it behaves exactly as before, refusal included. Later settings go
inside the object.

The response stays a PDF. Returning JSON with the PDF and a list of places was considered, but it
changes the response type of an operation every client has, and the point is what a person sees on
the page. A caller that wants the missing fields as data has them from `validateTemplateData`.

### The header says what was applied

A server may ignore a request member it does not know, and a member whose effect the caller relies on
is echoed. A PDF has nowhere to echo it, so the response carries `X-EP-Preview-Markings`, listing
`missing-data` and `data-usage` as applied. Without it, a highlighted preview of a template that uses
no data and a preview from a server that ignored the request look the same.

The Jakarta client's methods return the body alone, so `previewDocument` gets a `…WithHttpInfo`
sibling there, as operations answering with an `ETag` or a `Location` have. The other clients expose
headers on every operation.

### What is missing

Missing is what the caller has *not supplied yet*; wrong is what it supplied incorrectly. Only the
first is tolerated. Rendering a text in a number's place would show a document the real data never
produces, and hides a mistake rather than a gap.

| The data has                                                     | With `missingData`                     |
| ---------------------------------------------------------------- | -------------------------------------- |
| no value for a required member                                   | missing                                |
| no value, and the contract has a default                         | not missing: the default applies first |
| null, or an empty text, that the contract refuses                | missing                                |
| fewer items than `minItems`, or members than `minProperties`     | missing                                |
| no required object, such as `customer`                           | every use of a member of it is marked  |
| no optional value                                                | not missing                            |
| an optional object without one of its required members           | that member is missing                 |
| an empty list the contract allows                                | not missing: it renders empty          |
| a value of the wrong type, format, range or enumeration          | refused, `template-data-invalid`       |
| more items than `maxItems`                                       | refused, `template-data-invalid`       |

An empty text counts because it is what a form sends for a field nobody filled in. A rule that
applies only in some cases (`if`/`then`, `oneOf`, `dependentRequired`) follows the same test: what
supplying more data would solve is missing, the rest is refused.

A template without a data contract requires nothing, so nothing is missing.

**Empty data is not example data.** A server may today fall back to a release's example when a
preview's data is empty. With `missingData` that would answer "what is missing" with a complete
document, so `{}` is taken as given.

### Where it shows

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
  caller already gets it from `validateTemplateData`, and an extra page is not in the document.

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

A place can be both, and shows both. With both markings on, missing wins over used, since that is
what someone has to act on.

### What the contract leaves to the server

Colors, labels, a legend and the exact text of a marking. It asks only that the three kinds differ
clearly and **not by color alone**, so that they survive a black-and-white print and a color-blind
reader. Markings may move lines and pages.

## Consequences

- Nothing changes for a request without `markings`, or for generation: documents that count are never
  rendered with data missing.
- A marked preview names fields of the data contract to a caller with only `DOCUMENT_GENERATE`. The
  refusal it replaces already did.
- Every client sends and reads it, held by two conformance scenarios: one with both markings, one
  against a server that ignores them. No scenario can check the markings in the PDF; the rules above
  are for the server's own tests.
- Alpha: the members, the header and the rules may change once Suite has built it.
