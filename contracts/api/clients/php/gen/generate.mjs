#!/usr/bin/env node
// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

/**
 * Generates the PHP client's models, operations and contract constants from the bundled spec.
 *
 *     node gen/generate.mjs <openapi.json> <output-dir>
 *
 * Our own generator, because openapi-generator's PHP output needs Guzzle and refuses an enum value
 * it does not know (contract ADR 0016). The output is plain PHP that depends on nothing.
 *
 * Emits, into <output-dir>, under the namespace Epistola\Client:
 *     Model/      a final readonly class per object schema, a backed enum per enum schema
 *     Api/        a class per tag, a method per operation, and the ApiGroups trait
 *     Contract/   the constants both sides of the wire agree on
 *
 * A schema shape this does not know stops the build. It never becomes `mixed` quietly.
 */

import { mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

import { fail, isObject, resolveRef, specModel } from '../../../scripts/spec-model.mjs'

const NAMESPACE = 'Epistola\\Client'
const HEADER = `<?php

// Generated from the bundled OpenAPI spec by gen/generate.mjs — do not edit.

declare(strict_types=1);
`

/** Operations the generator leaves out for now: this one answers with a stream of lines, not one JSON document. */
const NOT_YET = new Set(['collectGenerationResults'])

/** Words PHP does not allow as a class name, as far as a schema could plausibly be called one. */
const RESERVED = new Set(['abstract', 'array', 'bool', 'callable', 'class', 'default', 'enum', 'false', 'float', 'function', 'int', 'interface', 'iterable', 'list', 'mixed', 'namespace', 'never', 'null', 'object', 'parent', 'readonly', 'self', 'static', 'string', 'switch', 'trait', 'true', 'void'])

const [specPath, outDir] = process.argv.slice(2)
if (!specPath || !outDir) fail('usage: generate.mjs <openapi.json> <output-dir>')

const root = JSON.parse(readFileSync(specPath, 'utf8'))
const contract = specModel(root)
const schemas = root.components.schemas

generateModels()
generateOperations()
generateConstants()

// --- Models ---

function generateModels() {
  const written = new Map()
  let models = 0
  let enums = 0
  for (const [name, schema] of Object.entries(schemas)) {
    const kind = kindOf(name)
    if (kind === 'alias') continue
    if (!/^[A-Z]\w*$/.test(name) || RESERVED.has(name.toLowerCase())) fail(`schema '${name}' is not usable as a PHP class name`)
    // macOS and Windows would let one file overwrite the other.
    if (written.has(name.toLowerCase())) fail(`schemas '${name}' and '${written.get(name.toLowerCase())}' differ only in case`)
    written.set(name.toLowerCase(), name)
    if (kind === 'enum') {
      write('Model', name, enumSource(name, schema))
      enums++
    } else {
      write('Model', name, modelSource(name, schema))
      models++
    }
  }
  if (models < 100 || enums < 10) fail(`only ${models} models and ${enums} enums: the spec changed shape`)
  console.log(`    ${models} models, ${enums} enums`)
}

/** 'enum', 'model' (an object with members of its own) or 'alias' (a type rendered where it is used). */
function kindOf(name) {
  const schema = schemas[name]
  if (!schema) fail(`unknown schema '${name}'`)
  if (schema.enum) return 'enum'
  return Object.keys(members(schema).properties).length > 0 ? 'model' : 'alias'
}

/** An object schema's members, with those of every `allOf` branch: the base's first. */
function members(schema) {
  const properties = {}
  const required = new Set()
  for (const branch of schema.allOf ?? []) {
    const inherited = members(resolveRef(root, branch))
    Object.assign(properties, inherited.properties)
    inherited.required.forEach((name) => required.add(name))
  }
  Object.assign(properties, schema.properties)
  for (const name of schema.required ?? []) required.add(name)
  return { properties, required }
}

function enumSource(name, schema) {
  const cases = schema.enum.map((value) => ({ value, name: caseName(value) }))
  if (new Set(cases.map((c) => c.name.toLowerCase())).size !== cases.length) fail(`enum '${name}' has values that give the same case name`)
  return `namespace ${NAMESPACE}\\Model;

${doc([schema.description, 'A newer server may send a value that is not listed here. Properties of this type then hold it as a string.'])}
enum ${name}: string
{
${cases.map((c) => `    case ${c.name} = ${str(c.value)};`).join('\n')}
}
`
}

/** `in-progress` → `InProgress`, `TEMPLATE_VIEW` → `TemplateView`, `A4` → `A4`. */
function caseName(value) {
  if (typeof value !== 'string') fail(`enum value ${JSON.stringify(value)} is not a string`)
  const name = value.split(/[^A-Za-z0-9]+/).filter(Boolean)
    .map((word) => (word === word.toUpperCase() ? word.toLowerCase() : word))
    .map((word) => word[0].toUpperCase() + word.slice(1)).join('')
  if (!/^[A-Z]/.test(name) || name === 'Class') fail(`enum value '${value}' gives no usable case name`)
  return name
}

function modelSource(name, schema) {
  const { properties, required } = members(schema)
  const fields = Object.entries(properties).map(([json, property]) => {
    if (!/^[A-Za-z_]\w*$/.test(json) || json === 'this') fail(`${name}.${json} is not usable as a PHP property name`)
    const type = typeOf(property, `${name}.${json}`)
    const isRequired = required.has(json)
    return { json, type, isRequired, nullable: !isRequired || type.nullable, description: describe(property) }
  })
  // Required first, as PHP wants; within each group in the order of the contract, which only appends.
  const ordered = [...fields.filter((f) => f.isRequired), ...fields.filter((f) => !f.isRequired)]

  const params = ordered.map((f) => `@param ${f.type.doc}${f.nullable && f.type.php !== 'mixed' ? '|null' : ''} $${f.json}${f.description ? ` ${f.description}` : ''}`)
  const constructor = ordered.map((f) => {
    const sensitive = f.type.freeForm ? '#[\\SensitiveParameter] ' : ''
    return `        ${sensitive}public ${nullablePhp(f)} $${f.json}${f.isRequired ? '' : ' = null'},`
  }).join('\n')
  const reads = ordered.map((f) => {
    const value = `$json->${f.json}`
    if (f.nullable) return `            ${f.json}: ${f.type.read ? `isset(${value}) ? ${f.type.read(value)} : null` : `${value} ?? null`},`
    // A required member the server left out reaches the constructor, or the reader, as null: a TypeError.
    return `            ${f.json}: ${f.type.read ? f.type.read(`(${value} ?? null)`) : `${value} ?? null`},`
  }).join('\n')
  const writes = fields.map((f) => {
    const value = `$this->${f.json}`
    const written = f.type.write ? f.type.write(value) : value
    if (!f.nullable) return `        $json[${str(f.json)}] = ${written};`
    if (f.isRequired) return `        $json[${str(f.json)}] = ${f.type.write ? `${value} === null ? null : ${written}` : value};`
    return `        if (${value} !== null) {\n            $json[${str(f.json)}] = ${written};\n        }`
  }).join('\n')

  return `namespace ${NAMESPACE}\\Model;

use ${NAMESPACE}\\Internal\\Json;

${doc([schema.description])}
final readonly class ${name} implements \\JsonSerializable
{
${doc(params, '    ')}
    public function __construct(
${constructor}
    ) {
    }

    /**
     * Reads the model from decoded JSON. A member it does not know is ignored.
     *
     * @throws \\TypeError|\\UnexpectedValueException when a member is missing or of another type
     */
    public static function fromJson(#[\\SensitiveParameter] \\stdClass $json): self
    {
        return new self(
${reads}
        );
    }

    /** The JSON object to send. A member that is null is left out: the contract reads both alike. */
    public function jsonSerialize(): \\stdClass
    {
        $json = [];
${writes}

        return (object) $json;
    }
}
`.replace(/use [^;]+Internal\\Json;\n\n/, (use) => (/\bJson::/.test(reads + writes) ? use : ''))
}

function nullablePhp(field) {
  if (!field.nullable || field.type.php === 'mixed') return field.type.php
  return field.type.php.includes('|') ? `${field.type.php}|null` : `?${field.type.php}`
}

/**
 * How a schema is written in PHP: `php` the declared type, `doc` the PHPDoc type, `nullable`, and
 * `read` / `write`, which turn a decoded JSON value into it and back (absent when it is the same).
 */
function typeOf(schema, where) {
  if (!isObject(schema)) fail(`${where} has no schema`)

  if (schema.$ref) {
    const name = schema.$ref.split('/').pop()
    if (schema.$ref !== `#/components/schemas/${name}`) fail(`${where} references ${schema.$ref}`)
    switch (kindOf(name)) {
      case 'enum':
        return { php: `${name}|string`, doc: `${name}|string`, read: (v) => `(${name}::tryFrom(${v}) ?? ${v})` }
      case 'model':
        return { php: name, doc: name, read: (v) => `${name}::fromJson(${v})` }
      default:
        return typeOf(schemas[name], `${where} (${name})`)
    }
  }

  const union = schema.oneOf ?? schema.anyOf
  if (union) {
    const branches = union.filter((branch) => branch.type !== 'null')
    if (branches.length !== 1) fail(`${where} is a union of ${branches.length} types, which this generator does not know`)
    const type = typeOf(branches[0], where)
    return { ...type, nullable: type.nullable || branches.length < union.length }
  }
  if (schema.allOf) {
    if (schema.allOf.length !== 1 || schema.properties) fail(`${where} composes schemas inline, which this generator does not know`)
    return typeOf(schema.allOf[0], where)
  }

  const types = [schema.type ?? []].flat()
  const nullable = types.includes('null')
  const [type, ...others] = types.filter((t) => t !== 'null')
  if (others.length > 0) fail(`${where} allows several types (${types.join(', ')}), which this generator does not know`)

  switch (type) {
    case 'string':
      if (schema.format === 'date-time') {
        return { php: '\\DateTimeImmutable', doc: '\\DateTimeImmutable', nullable, read: (v) => `Json::toDateTime(${v})`, write: (v) => `Json::dateTime(${v})` }
      }
      return { php: 'string', doc: 'string', nullable }
    case 'integer':
      return { php: 'int', doc: 'int', nullable }
    case 'number':
      // An int is accepted where PHP declares a float, also in strict mode.
      return { php: 'float', doc: 'float', nullable }
    case 'boolean':
      return { php: 'bool', doc: 'bool', nullable }
    case 'array': {
      const item = typeOf(schema.items, `${where}[]`)
      if (item.nullable) fail(`${where} has nullable items, which this generator does not know`)
      return {
        php: 'array', doc: `list<${item.doc}>`, nullable,
        read: item.read ? (v) => `Json::toList(${v}, static fn (mixed $item) => ${item.read('$item')})` : undefined,
        write: (v) => `Json::list(${item.write ? `array_map(static fn (${item.php} $item) => ${item.write('$item')}, ${v})` : v})`,
      }
    }
    case 'object': {
      if (schema.properties) fail(`${where} declares an object inline: give it a name in components/schemas`)
      const values = schema.additionalProperties
      if (isObject(values) && Object.keys(values).length > 0) {
        const item = typeOf(values, `${where}{}`)
        if (item.nullable) fail(`${where} has nullable values, which this generator does not know`)
        return {
          php: 'array', doc: `array<string, ${item.doc}>`, nullable,
          read: (v) => (item.read ? `array_map(static fn (mixed $item) => ${item.read('$item')}, Json::toMap(${v}))` : `Json::toMap(${v})`),
          write: (v) => `(object) ${item.write ? `array_map(static fn (${item.php} $item) => ${item.write('$item')}, ${v})` : v}`,
        }
      }
      return { php: 'array|\\stdClass', doc: 'array<string, mixed>|\\stdClass', nullable, freeForm: true, write: (v) => `(object) ${v}` }
    }
    case undefined:
      if (schema.enum || schema.const || schema.if || schema.not) fail(`${where} has constraints but no type`)
      return { php: 'mixed', doc: 'mixed', nullable: true, freeForm: true }
    default:
      return fail(`${where} has type '${type}', which this generator does not know`)
  }
}

/** A member's description, with the values of an enum that is declared inline and so has no PHP enum. */
function describe(schema) {
  const values = schema.enum ?? schema.items?.enum
  const listed = values ? `One of: ${values.filter((v) => v !== null).map((v) => `\`${v}\``).join(', ')}; a newer server may send others.` : ''
  return [schema.description?.trim(), listed].filter(Boolean).join('\n')
}

// --- Operations ---

function generateOperations() {
  const groups = new Map((root.tags ?? []).map((tag) => [tag.name, { description: tag.description, methods: [] }]))
  const later = []
  for (const operation of contract.operations) {
    if (NOT_YET.has(operation.operationId)) {
      later.push(operation.operationId)
      continue
    }
    const item = root.paths[operation.path]
    const declared = item[operation.method.toLowerCase()]
    const group = groups.get(declared.tags?.[0])
    if (!group) fail(`${operation.operationId} has no tag the spec declares`)
    group.methods.push(...operationMethods(operation, item, declared))
  }
  if (later.length !== NOT_YET.size) fail('NOT_YET names an operation the contract does not have')

  const used = [...groups].filter(([, group]) => group.methods.length > 0)
  for (const [tag, group] of used) {
    if (!/^[A-Z]\w*$/.test(tag)) fail(`tag '${tag}' is not usable as a PHP class name`)
    write('Api', `${tag}Api`, `namespace ${NAMESPACE}\\Api;

${['ApiResponse', 'Download', 'FileUpload'].filter((used) => group.methods.some((m) => new RegExp(`\\b${used}\\b`).test(m))).map((used) => `use ${NAMESPACE}\\Http\\${used};\n`).join('')}use ${NAMESPACE}\\Internal\\ApiClient;
use ${NAMESPACE}\\Model;

${doc([group.description])}
final readonly class ${tag}Api
{
    /** @internal Get this from an EpistolaClient. */
    public function __construct(private ApiClient $client)
    {
    }

${group.methods.join('\n')}}
`)
  }

  write('Api', 'ApiGroups', `namespace ${NAMESPACE}\\Api;

use ${NAMESPACE}\\Internal\\ApiClient;

/** One method per group of operations, so a new group in the contract reaches the client by itself. */
trait ApiGroups
{
    abstract private function apiClient(): ApiClient;

${used.map(([tag]) => `    public function ${tag[0].toLowerCase()}${tag.slice(1)}(): ${tag}Api
    {
        return new ${tag}Api($this->apiClient());
    }
`).join('\n')}}
`)
  console.log(`    ${contract.operations.length - later.length} operations in ${used.length} groups; not yet: ${later.join(', ')}`)
}

function operationMethods(operation, item, declared) {
  const id = operation.operationId
  const parameters = [...(item.parameters ?? []), ...(declared.parameters ?? [])]
    .map((parameter) => resolveRef(root, parameter))
    .map((parameter) => {
      const type = modelType(typeOf(parameter.schema, `${id}(${parameter.name})`))
      if (!/^(Model\\\w+\|string|string|int|bool|float)$/.test(type.php)) fail(`${id} takes '${parameter.name}' as ${type.php}, which this generator cannot put in a URL or header`)
      return { ...parameter, type, variable: variableName(parameter.name) }
    })

  const requestBody = declared.requestBody && resolveRef(root, declared.requestBody)
  let body
  let form = []
  if (requestBody?.content['multipart/form-data']) {
    if (Object.keys(requestBody.content).length !== 1) fail(`${id} takes a form and something else, which this generator does not know`)
    form = formFields(id, requestBody.content['multipart/form-data'].schema)
  } else if (requestBody) {
    const mediaTypes = Object.keys(requestBody.content)
    if (mediaTypes.length !== 1 || !/\+json$/.test(mediaTypes[0])) fail(`${id} takes ${mediaTypes.join(', ')}, which this generator does not know`)
    const type = modelType(typeOf(requestBody.content[mediaTypes[0]].schema, `${id} request`))
    if (!/^Model\\\w+$/.test(type.php)) fail(`${id} takes a body that is not a named object`)
    const name = type.php.slice('Model\\'.length)
    body = { type, variable: name[0].toLowerCase() + name.slice(1), required: requestBody.required === true, mediaType: mediaTypes[0], description: requestBody.description }
  }

  // Path parameters, the body, then what is optional in the order of the contract, which only appends.
  const path = parameters.filter((p) => p.in === 'path')
  const others = parameters.filter((p) => p.in !== 'path')
  const signature = [
    ...path.map((p) => argument(p, true)),
    ...others.filter((p) => p.required).map((p) => argument(p, true)),
    ...(body ? [{ ...argument(body, body.required), sensitive: true }] : []),
    ...form.filter((f) => f.required).map((f) => ({ ...argument(f, true), sensitive: true })),
    ...form.filter((f) => !f.required).map((f) => argument(f, false)),
    ...others.filter((p) => !p.required).map((p) => argument(p, false)),
  ]
  if (new Set(signature.map((a) => a.variable)).size !== signature.length) fail(`${id} has two parameters of the same name`)

  const success = Object.entries(declared.responses).filter(([status]) => status.startsWith('2'))
  if (success.length !== 1) fail(`${id} declares ${success.length} success responses`)
  const response = resolveRef(root, success[0][1])
  const result = responseType(id, response)

  const entries = (list) => (list.length === 0 ? '[]' : `[${list.map((p) => `${str(p.name)} => $${p.variable}`).join(', ')}]`)
  const send = `$this->client->send(
            ${str(id)},
            ${str(operation.method)},
            ${str(operation.path)},
            ${str(operation.accept.join(', '))},
            path: ${entries(path)},
            query: ${entries(others.filter((p) => p.in === 'query'))},
            headers: ${entries(others.filter((p) => p.in === 'header'))},
            body: ${body ? `$${body.variable}` : 'null'},
            contentType: ${body ? str(body.mediaType) : 'null'},${form.length > 0 ? `\n            form: ${entries(form)},` : ''}
        )`
  if (others.some((p) => !['query', 'header'].includes(p.in))) fail(`${id} has a parameter in a place this generator does not know`)

  const description = [declared.summary, declared.description, declared.deprecated ? '@deprecated' : undefined]
  const params = signature.map((a) => `@param ${a.doc} $${a.variable}${a.description ? ` ${a.description.trim()}` : ''}`)
  const throws = '@throws \\Epistola\\Client\\Exception\\EpistolaException when the request fails: see its implementations'
  const args = signature.length === 0 ? '()' : `(\n${signature.map((a) => `        ${a.sensitive ? '#[\\SensitiveParameter] ' : ''}${a.php} $${a.variable}${a.optional ? ' = null' : ''},`).join('\n')}\n    )`
  const decode = (value) => {
    if (!result) return undefined
    return result.reader ? `$this->client->decode(${str(id)}, ${value}, ${result.reader})` : `new Download(${value})`
  }

  const methods = [`${doc([...description, [...params, ...(result ? [`@return ${result.doc}`] : []), throws].join('\n')], '    ')}
    public function ${id}${args}: ${result ? result.php : 'void'}${signature.length === 0 ? '\n    {' : ' {'}
        ${result ? `return ${decode(send)};` : `${send};`}
    }
`]

  // A sibling that also returns the headers, for the operations that declare one worth reading.
  if (['ETag', 'Location'].some((header) => header in (response.headers ?? {}))) {
    methods.push(`${doc([`As {@see ${id}()}, and returns the response's status and headers with it (${['ETag', 'Location'].filter((h) => h in response.headers).map((h) => `\`${h}\``).join(', ')}).`,
      [...params, `@return ApiResponse<${result ? result.doc : 'null'}>`, throws].join('\n')], '    ')}
    public function ${id}WithHttpInfo${args}: ApiResponse${signature.length === 0 ? '\n    {' : ' {'}
        $response = ${send};

        return new ApiResponse($response->status, $response->headers, ${result ? decode('$response') : 'null'});
    }
`)
  }
  return methods
}

/** The fields of a form: files, and text. */
function formFields(id, schema) {
  const { properties, required } = members(resolveRef(root, schema))
  return Object.entries(properties).map(([name, property]) => {
    const file = property.type === 'string' && property.format === 'binary'
    const type = file ? { php: 'FileUpload', doc: 'FileUpload' } : typeOf(property, `${id} form (${name})`)
    if (!['FileUpload', 'string'].includes(type.php)) fail(`${id} takes the form field '${name}' as ${type.php}, which this generator does not know`)
    return { name, type, variable: variableName(name), required: required.has(name), description: property.description }
  })
}

function argument(parameter, required) {
  const { type } = parameter
  const nullable = type.php.includes('|') ? `${type.php}|null` : `?${type.php}`
  const description = [parameter.description?.trim(), parameter.schema ? describe({ enum: parameter.schema.enum }) : ''].filter(Boolean).join('\n')
  return {
    variable: parameter.variable, description, optional: !required,
    php: required ? type.php : nullable,
    doc: required ? type.doc : `${type.doc}|null`,
  }
}

function responseType(id, response) {
  const mediaTypes = Object.keys(response.content ?? {})
  if (mediaTypes.length === 0) return undefined
  if (Object.values(response.content).every(({ schema }) => schema.type === 'string' && schema.format === 'binary')) {
    return { php: 'Download', doc: 'Download' }
  }
  if (mediaTypes.length !== 1 || !/\+json$/.test(mediaTypes[0])) fail(`${id} answers ${mediaTypes.join(', ')}, which this generator does not know`)
  const type = typeOf(response.content[mediaTypes[0]].schema, `${id} response`)
  if (type.freeForm) return { php: '\\stdClass', doc: '\\stdClass', reader: 'static fn (\\stdClass $json): \\stdClass => $json' }
  const model = modelType(type).php
  if (!/^Model\\\w+$/.test(model)) fail(`${id} answers something that is not an object`)
  return { php: model, doc: model, reader: `${model}::fromJson(...)` }
}

/** The type as written from the Api namespace, where models are `Model\Name`. */
function modelType(type) {
  const qualify = (text) => text.replace(/(?<![\\\w])([A-Z]\w*)/g, (name) => (name in schemas ? `Model\\${name}` : name))
  return { ...type, php: qualify(type.php), doc: qualify(type.doc) }
}

/** `If-Match` → `ifMatch`. */
function variableName(name) {
  const words = name.split(/[^A-Za-z0-9]+/).filter(Boolean)
  return words.map((word, i) => (i === 0 ? word[0].toLowerCase() : word[0].toUpperCase()) + word.slice(1)).join('')
}

// --- Contract constants ---

function generateConstants() {
  const id = contract.clientIdentity
  constants('ContractVersion', 'The contract version this client was generated from (the spec\'s `info.version`).', [
    { name: 'VERSION', value: contract.version },
  ])
  constants('ContractIdentity', 'The client-identity wire contract, from the spec\'s `x-client-identity`, which the server parses too.', [
    { name: 'NODE_ID_HEADER', value: id.nodeIdHeader, description: 'Header carrying the caller\'s node identifier.' },
    { name: 'CONTRACT_PRODUCT', value: id.contractProduct, description: 'The product every client\'s `User-Agent` starts with.' },
    { name: 'PRODUCT_SEPARATOR', value: id.userAgentProductSeparator, description: 'Between two products.' },
    { name: 'VERSION_SEPARATOR', value: id.userAgentVersionSeparator, description: 'Between a product and its version.' },
  ])
  constants('ContractMediaTypes', 'The versioned media types of the API. They carry its major version.', [
    { name: 'VENDOR_JSON', value: contract.vendorMediaTypes.json, description: 'Request and response bodies.' },
    { name: 'VENDOR_NDJSON', value: contract.vendorMediaTypes.ndjson, description: 'Streamed results, as used by result collection.' },
  ])
  constants('KnownProblemSlugs', `The problem types the API sends, by slug, from the spec's \`x-problem-types\`.

Compare a problem's \`typeSlug\` with these in a \`match\`, and always keep a \`default\`: a minor version may add a type.`,
  contract.problemTypes.map((t) => ({ name: t.constantName, value: t.slug, description: `${t.status}. ${t.description}` })),
  [{ name: 'TYPE_BASE', value: contract.problemTypeBase, description: 'The start of every problem `type` URI; the slug follows it.' }])
  constants('ProblemExtensionMembers', 'The members problems carry on top of RFC 9457, from the schemas the problem registry names.',
    [...new Map(Object.entries(contract.problemExtensionMembers).sort(([a], [b]) => a.localeCompare(b))
      .flatMap(([schema, names]) => names.map((name) => [name, { name: constantName(name), value: name, description: `In \`${schema}\`.` }]))).values()])
  constants('KnownValidationCodes', `Why a field of a \`validation-error\` failed, from the spec's \`x-validation-codes\`.

A minor version may add a code, so keep a \`default\` when you \`match\` on one.`,
  contract.validationCodes.map((c) => ({ name: c.constantName, value: c.code, description: `${c.kind}. ${c.description}` })))
}

function constants(name, description, entries, privateNote = []) {
  const all = [...privateNote, ...entries]
  if (new Set(all.map((e) => e.name)).size !== all.length) fail(`${name} has two constants of the same name`)
  write('Contract', name, `namespace ${NAMESPACE}\\Contract;

${doc([description])}
final class ${name}
{
${all.map((e) => `${e.description ? `${doc([e.description], '    ')}\n` : ''}    public const string ${e.name} = ${str(e.value)};`).join('\n\n')}
}
`)
}

function constantName(member) {
  return member.replace(/([a-z])([A-Z])/g, '$1_$2').toUpperCase()
}

// --- Helpers ---

/** A PHPDoc block of paragraphs; lines after the first of a tag are indented, so the tag keeps them. */
function doc(paragraphs, indent = '') {
  const text = paragraphs.filter(Boolean).map((p) => p.trim())
  if (text.length === 0) return `${indent}/** */`
  const tags = text.every((p) => p.startsWith('@param'))
  const lines = text
    .map((p) => (p.startsWith('@') ? p.split(/\n(?=@)/).map((tag) => tag.replace(/\n/g, '\n    ')).join('\n') : p))
    .join(tags ? '\n' : '\n\n')
    .replaceAll('*/', '*\u200b/')
    .split('\n')
  return `${indent}/**\n${lines.map((line) => `${indent} * ${line}`.trimEnd()).join('\n')}\n${indent} */`
}

function str(value) {
  return `'${String(value).replace(/\\/g, '\\\\').replace(/'/g, "\\'")}'`
}

function write(directory, name, source) {
  mkdirSync(join(outDir, directory), { recursive: true })
  writeFileSync(join(outDir, directory, `${name}.php`), `${HEADER}\n${source}`)
}
