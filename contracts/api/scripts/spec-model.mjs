// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

/**
 * Reads the bundled OpenAPI spec into the plain-data model the Node.js and PHP clients generate
 * from: the contract version, the problem-type, validation-code and client-identity registries, the
 * vendor media types, the operations and the constrained schemas.
 *
 * It reads the same parts of the spec that contracts/api/build-logic/contract-spec-model.gradle.kts
 * does, so a new constraint keyword or a change to a registry's shape is the same edit here as there.
 *
 * It takes the parsed document rather than a path, so each client brings its own YAML parser and
 * this module needs no package.
 */

const HTTP_METHODS = ['get', 'put', 'post', 'delete', 'options', 'head', 'patch']

export function specModel(root) {
  const version = root?.info?.version
  if (typeof version !== 'string') {
    fail('the bundled spec has no info.version')
  }

  const registry = root['x-problem-types']
  if (!isObject(registry)) {
    fail('bundled spec has no x-problem-types extension — the problem-slug constants cannot be generated')
  }
  const problemTypeBase = registry.base
  if (typeof problemTypeBase !== 'string' || problemTypeBase === '') {
    fail('x-problem-types.base is missing from the bundled spec')
  }
  const rawTypes = Array.isArray(registry.types) ? registry.types : []
  if (rawTypes.length < 8) {
    fail(`x-problem-types lists only ${rawTypes.length} problem types (expected at least 8) — was the registry truncated?`)
  }
  const problemTypes = rawTypes.map((entry) => {
    if (typeof entry?.slug !== 'string') {
      fail(`an x-problem-types entry has no slug: ${JSON.stringify(entry)}`)
    }
    return {
      slug: entry.slug,
      status: entry.status,
      schema: entry.schema,
      description: String(entry.description ?? '').replace(/\s+/g, ' ').trim(),
      constantName: entry.slug.toUpperCase().replace(/-/g, '_'),
    }
  })

  const validationRegistry = root['x-validation-codes']
  if (!isObject(validationRegistry)) {
    fail('bundled spec has no x-validation-codes extension — the validation-code constants cannot be generated')
  }
  const rawCodes = Array.isArray(validationRegistry.codes) ? validationRegistry.codes : []
  if (rawCodes.length < 20) {
    fail(`x-validation-codes lists only ${rawCodes.length} codes (expected at least 20) — was the registry truncated?`)
  }
  const validationCodes = rawCodes.map((entry) => {
    if (typeof entry?.code !== 'string') {
      fail(`an x-validation-codes entry has no code: ${JSON.stringify(entry)}`)
    }
    if (!['constraint', 'template', 'domain'].includes(entry.kind)) {
      fail(`x-validation-codes entry '${entry.code}' has kind '${entry.kind}' (expected constraint, template or domain)`)
    }
    return {
      code: entry.code,
      kind: entry.kind,
      description: String(entry.description ?? '').replace(/\s+/g, ' ').trim(),
      constantName: entry.code.toUpperCase().replace(/-/g, '_'),
    }
  })
  if (new Set(validationCodes.map((c) => c.code)).size !== validationCodes.length) {
    fail('x-validation-codes registers a code twice')
  }

  const identity = root['x-client-identity']
  if (!isObject(identity)) {
    fail('the bundled spec has no x-client-identity extension — the client-identity constants cannot be generated')
  }
  const clientIdentity = {}
  for (const key of ['nodeIdHeader', 'contractProduct', 'userAgentProductSeparator', 'userAgentVersionSeparator']) {
    if (typeof identity[key] !== 'string') {
      fail(`x-client-identity.${key} is missing from the bundled spec`)
    }
    clientIdentity[key] = identity[key]
  }

  // The versioned vendor media types, taken from what the spec's operations actually declare
  // rather than from a literal repeated in each module.
  const vendorMediaTypePattern = /^application\/vnd\.epistola\.v\d+\+(json|ndjson)$/
  const vendorMediaTypes = {}
  for (const key of mediaTypeKeys(root)) {
    const match = vendorMediaTypePattern.exec(key)
    if (match && !(match[1] in vendorMediaTypes)) {
      vendorMediaTypes[match[1]] = key
    }
  }
  for (const suffix of ['json', 'ndjson']) {
    if (!vendorMediaTypes[suffix]) {
      fail(`the bundled spec declares no application/vnd.epistola.v{n}+${suffix} media type — the hand-written request paths generate their content types from it`)
    }
  }

  const schemas = root?.components?.schemas
  if (!isObject(schemas)) {
    fail('the bundled spec has no components.schemas')
  }

  // The members each problem schema adds to the RFC 9457 base.
  const propertiesOf = (schemaName) => {
    const schema = schemas[schemaName]
    if (!isObject(schema)) {
      fail(`x-problem-types names schema '${schemaName}', which components.schemas has not`)
    }
    const direct = Object.keys(schema.properties ?? {})
    const composed = (Array.isArray(schema.allOf) ? schema.allOf : [])
      .filter((branch) => !('$ref' in branch))
      .flatMap((branch) => Object.keys(branch.properties ?? {}))
    return new Set([...direct, ...composed])
  }
  const baseProblemProperties = propertiesOf('ProblemDetail')
  const problemExtensionMembers = {}
  for (const schemaName of new Set(problemTypes.map((t) => t.schema).filter((s) => typeof s === 'string'))) {
    if (schemaName === 'ProblemDetail') continue
    const members = [...propertiesOf(schemaName)].filter((p) => !baseProblemProperties.has(p))
    if (members.length === 0) {
      fail(`problem schema '${schemaName}' adds nothing to ProblemDetail — either it is redundant or the base problem schema gained a member that belongs only to the extension`)
    }
    problemExtensionMembers[schemaName] = members
  }

  const constrainedSchemas = []
  for (const [schemaName, schema] of Object.entries(schemas)) {
    if (!isObject(schema) || schema.type !== 'object' || !isObject(schema.properties)) continue
    const required = Array.isArray(schema.required) ? schema.required : []
    const fields = []
    for (const [propertyName, declared] of Object.entries(schema.properties)) {
      if (!isObject(declared)) continue
      // A $ref to an object or enum is a type of its own: skip it. A $ref to a plain string schema
      // (`ReleaseVersion`) is generated as a string, so its constraints are checked here, as if
      // written inline.
      // `oneOf: [{$ref}, {type: 'null'}]`, a nullable use of a named rule, is the same, and nullable.
      const nullableAlias = nullableStringAlias(schemas, declared)
      const property = '$ref' in declared ? stringAlias(schemas, declared.$ref) : nullableAlias ?? declared
      if (!property) continue
      const declaredType = property.type
      const explicitlyNullable = nullableAlias !== undefined || (Array.isArray(declaredType) && declaredType.includes('null'))
      const baseType = typeof declaredType === 'string'
        ? declaredType
        : Array.isArray(declaredType) ? declaredType.find((t) => t !== 'null') : undefined
      if (!baseType) continue

      const constraints = []
      if (baseType === 'string') {
        if (isNumber(property.minLength) || isNumber(property.maxLength)) {
          constraints.push({ kind: 'length', min: numberOrUndefined(property.minLength), max: numberOrUndefined(property.maxLength) })
        }
        if (typeof property.pattern === 'string') {
          constraints.push({ kind: 'pattern', pattern: property.pattern })
        }
      } else if (baseType === 'integer') {
        if (isNumber(property.minimum) || isNumber(property.maximum)) {
          constraints.push({ kind: 'range', min: numberOrUndefined(property.minimum), max: numberOrUndefined(property.maximum) })
        }
      } else if (baseType === 'array') {
        if (isNumber(property.minItems)) {
          constraints.push({ kind: 'minItems', min: property.minItems })
        }
      }
      if (constraints.length > 0) {
        fields.push({ property: propertyName, nullable: !required.includes(propertyName) || explicitlyNullable, constraints })
      }
    }
    if (fields.length > 0) {
      constrainedSchemas.push({ name: schemaName, fields })
    }
  }
  if (constrainedSchemas.length === 0) {
    fail('the bundled spec produced no constrained schemas — either it lost all its constraints or the schema-walking code in spec-model.mjs no longer matches its structure')
  }

  const operations = []
  for (const [path, item] of Object.entries(root.paths ?? {})) {
    if (!isObject(item)) continue
    for (const method of HTTP_METHODS) {
      const operation = item[method]
      if (!isObject(operation)) continue
      if (typeof operation.operationId !== 'string') {
        fail(`${method.toUpperCase()} ${path} has no operationId`)
      }
      // The error responses are `$ref`s into components.responses (the bundle keeps them shared),
      // so resolve those or the Accept header would lose application/problem+json.
      const accept = []
      for (const response of Object.values(operation.responses ?? {})) {
        for (const mediaType of Object.keys(resolveRef(root, response)?.content ?? {})) {
          if (!accept.includes(mediaType)) accept.push(mediaType)
        }
      }
      const contentType = Object.keys(resolveRef(root, operation.requestBody)?.content ?? {})[0]
      operations.push({ operationId: operation.operationId, method: method.toUpperCase(), path, accept, contentType })
    }
  }
  if (operations.length === 0) {
    fail('the bundled spec has no operations')
  }

  return { version, problemTypeBase, problemTypes, validationCodes, clientIdentity, vendorMediaTypes, problemExtensionMembers, constrainedSchemas, operations }
}

// --- Helpers ---

/**
 * The schema a `$ref` names when it is a plain string schema with no `enum` (`ReleaseVersion`),
 * which the generator renders as a string rather than a type of its own; undefined otherwise.
 */
function stringAlias(schemas, ref) {
  const prefix = '#/components/schemas/'
  if (typeof ref !== 'string' || !ref.startsWith(prefix)) return undefined
  const target = schemas[ref.slice(prefix.length)]
  return isObject(target) && target.type === 'string' && !('enum' in target) ? target : undefined
}

/**
 * The string schema a nullable use of a named rule references, `oneOf: [{$ref: Rule}, {type: 'null'}]`
 * (the generators render it as a nullable string); undefined for anything else.
 */
function nullableStringAlias(schemas, declared) {
  const branches = declared.oneOf ?? declared.anyOf
  if (!Array.isArray(branches) || branches.length !== 2 || !branches.every(isObject)) return undefined
  if (!branches.some((b) => b.type === 'null' && Object.keys(b).length === 1)) return undefined
  const ref = branches.find((b) => '$ref' in b)?.$ref
  return ref === undefined ? undefined : stringAlias(schemas, ref)
}

/** Follows a local `$ref` (`#/components/...`) to its target; returns other nodes unchanged. */
export function resolveRef(root, node) {
  if (!isObject(node) || typeof node.$ref !== 'string') return node
  if (!node.$ref.startsWith('#/')) fail(`only local $refs are supported in the bundled spec, got ${node.$ref}`)
  let target = root
  for (const segment of node.$ref.slice(2).split('/')) {
    target = target?.[segment.replace(/~1/g, '/').replace(/~0/g, '~')]
  }
  if (target === undefined) fail(`unresolved $ref ${node.$ref}`)
  return resolveRef(root, target)
}

function* mediaTypeKeys(node) {
  if (Array.isArray(node)) {
    for (const item of node) yield* mediaTypeKeys(item)
  } else if (isObject(node)) {
    for (const [key, value] of Object.entries(node)) {
      yield key
      yield* mediaTypeKeys(value)
    }
  }
}

export function isObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

function isNumber(value) {
  return typeof value === 'number' && Number.isFinite(value)
}

function numberOrUndefined(value) {
  return isNumber(value) ? value : undefined
}

/** Stops the build: a spec this cannot read must not produce a client that is quietly incomplete. */
export function fail(message) {
  console.error(`${process.argv[1]?.split('/').pop() ?? 'spec-model'}: ${message}`)
  process.exit(1)
}
