# ADR 0012: A stencil's parameters follow the data contract rules

- **Status:** Proposed
- **Date:** 2026-12-07
- **Scope:** portable catalog contract (`contracts/catalog`, the parameter schema validator and the
  catalog validator), contract 2.2; no wire change
- **Related:** [ADR 0006](0006-stencil-instances-by-reference.md) (stencils by reference),
  [ADR 0009](0009-data-types-by-reference.md) part 7 (stencil parameters from a data type), which
  left an object as one parameter open

## Context

A stencil's `parameterSchema` is an object whose properties are its parameters. Until now it had a
subset of its own: each parameter a primitive (`string`, `number`, `integer`, `boolean`) or an array
of primitives, with a single type. ADR 0009 part 7 widened what a parameter may say within that
shape (null, any format, value rules), but kept an object as one parameter outside it.

The subset costs most where data types help most. A template usually holds an address in one
field; a stencil that shows one needs a parameter per line, each bound separately. A stencil that
shows a sender and a recipient, or a list of order lines, cannot take them as parameters at all.
And a second set of schema rules beside the data contract's has to be learnt, documented, edited
and kept in step.

Nothing below the validator needs the subset. A binding is an expression, which can already
evaluate to an object or a list; the renderer puts a parameter's value in the stencil's scope as it
is, so `params.address.city` and a loop over `params.lines` read it like template data.

## Decision

A stencil's parameter schema follows **the rules of a data contract**: it is checked the way a
template's `dataModel` is, its references first, then that it is a valid JSON Schema
(`CATALOG_STENCIL_PARAMETER_SCHEMA_INVALID`, as `CATALOG_TEMPLATE_DATA_SCHEMA_INVALID` for a
contract), its formats checked where a data type is involved (ADR 0009 part 2). A parameter may be
anything a contract's field may be: an object, an array of objects, more than one type, a data type.

What a parameter schema adds is only what parameters need, checked on its field view:

- **The root is an object** (`PARAMETER_SCHEMA_INVALID_TYPE`), as a contract's is: its properties
  are the parameters.
- **A parameter is a schema**, an object or a boolean (`PARAMETER_TYPE_UNSUPPORTED`, which reported
  an unsupported type before this decision).
- **Parameter names** follow the name rule and use no reserved name (`PARAMETER_NAME_INVALID`,
  `PARAMETER_NAME_RESERVED`): they become names in the stencil's scope. The properties of an object
  parameter are data, and not held to it.
- **`required` names declared parameters** (`PARAMETER_REQUIRED_UNKNOWN`): a required parameter
  must be bound, so it has to exist.
- **A default validates against its parameter's schema** (`PARAMETER_DEFAULT_TYPE_MISMATCH`), as a
  contract's example validates against the contract: rendering uses it for an unbound parameter.

Value rules are still not enforced on a bound value at render time (ADR 0009 part 7): the template's
data is validated by its contract, and a parameter must not fail a document its template accepted.

No wire version changes. The subset judged only a parameter's `type`, `items` and `default`, so a
schema it accepted stays valid unless it breaks a rule the subset never looked at: a keyword the
schema cannot be read with (a `pattern` that is not a regular expression), now
`CATALOG_STENCIL_PARAMETER_SCHEMA_INVALID`, or a default that breaks a value rule of its own
parameter (a `pattern`, an `enum`), which ADR 0009 part 7 allowed only since contract 2.2. Neither
is a schema an editor writes, so we accept the tightening in a minor release. A consumer on an older
contract refuses a stencil whose parameters go beyond the subset when it validates it; data types
arrive with wire v9 in the same contract release, so in practice the two travel together.

## Consequences

- One set of schema rules: an editor can offer the data contract editor for a stencil's parameters,
  with the parameter rules on top, and documentation describes contracts once.
- A stencil can take an address, a person or a list of order lines as one parameter, bound with one
  expression; a stencil parameter and a template field that include the same data type fit without
  comparing their structure (ADR 0009 part 7).
- Consumers' binding dialogs need to offer object and list fields for such a parameter.
- Rendering is unchanged.
