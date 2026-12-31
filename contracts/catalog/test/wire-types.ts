// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

import type {
  DataExampleEntry,
  DataTypeResource,
  ImageResource,
  AttributeAssignment,
  CatalogDependency,
  CatalogInfo,
  CatalogKeyword,
  CatalogLicense,
  CatalogManifest,
  CatalogPresentation,
  CatalogPresetDeclaration,
  CatalogThemeRef,
  ResourceDetail,
  StencilResource,
  ThemeResource,
  TemplateResource,
  ThemeRefOverride,
  VariantEntry,
} from '../ts/index.js'
import type { CatalogNamespace, CatalogRegistry } from '../ts/index.js'
import { CATALOG_NAMESPACE_PATTERN, CATALOG_REGISTRY_PATTERN, CATALOG_RELEASE_FINGERPRINT_PATTERN, CATALOG_RELEASE_ID_PATTERN, MAX_CATALOG_RELEASE_ID_LENGTH, MIN_CATALOG_RELEASE_ID_LENGTH } from '../ts/index.js'
import { CATALOG_ALIAS_PATTERN, MAX_CATALOG_ALIAS_LENGTH, MIN_CATALOG_ALIAS_LENGTH } from '../ts/index.js'
import type { AttributeResource } from '../ts/index.js'
import type { ReleaseBase } from '../ts/index.js'
import {
  CATALOG_ARCHIVE_PATH_PATTERN,
  CATALOG_RESOURCE_KEY_PATTERN,
  CATALOG_METADATA_NAMESPACE_PATTERN,
  MAX_CATALOG_RESOURCE_KEY_LENGTH,
  MAX_CATALOG_METADATA_BYTES,
  MAX_CATALOG_METADATA_NAMESPACE_LENGTH,
  MAX_CATALOG_METADATA_NAMESPACES,
  MAX_TEMPLATE_DESCRIPTION_LENGTH,
  MIN_CATALOG_RESOURCE_KEY_LENGTH,
  CATALOG_PRESET_KEY_PATTERN,
  MAX_CATALOG_PRESET_KEY_LENGTH,
  MAX_CATALOG_PRESET_NAME_LENGTH,
  MAX_CATALOG_PRESET_DESCRIPTION_LENGTH,
} from '../ts/index.js'

const manifest: CatalogManifest = {
  schemaVersion: 9,
  catalog: {
    registry: 'exchange.epistola.app',
    namespace: 'epistola',
    key: 'fixture',
    name: 'Fixture',
    attributes: [{ catalogKey: 'system', key: 'locale', value: 'nl-NL' }],
    keywords: ['documents'],
    license: { name: 'Creative Commons Attribution 4.0 International', spdxExpression: 'CC-BY-4.0' },
  },
  publisher: { name: 'Epistola' },
  release: { version: '1.0.0' },
  resources: [],
  dependencies: [{ type: 'theme', catalogKey: 'shared', key: 'corporate' }],
  catalogDependencies: [{ alias: 'shared', registry: 'acme.com', namespace: 'acme', catalogKey: 'shared', releaseVersion: '1.4.0', releaseFingerprint: 'v5:69e540ae7bea571f81ff51919c8fd7d4dfca8d792da9fcc5a559034218feaa42' }],
}

// Registry and namespace are separate, required members wherever the manifest names a catalog.
// @ts-expect-error a catalog dependency names its registry
const unregisteredDependency: CatalogDependency = { alias: 'shared', namespace: 'acme', catalogKey: 'shared', releaseVersion: null, releaseFingerprint: null }
// @ts-expect-error a catalog dependency is declared under an alias
const unaliasedDependency: CatalogDependency = { registry: 'acme.com', namespace: 'acme', catalogKey: 'shared', releaseVersion: null, releaseFingerprint: null }
// Content names the catalog by its alias: a resource dependency names no registry or namespace.
// @ts-expect-error a resource dependency names its catalog by alias alone
const qualifiedResourceDependency: CatalogManifest['dependencies'] = [{ type: 'theme', registry: 'acme.com', namespace: 'acme', catalogKey: 'shared', key: 'corporate' }]
const aliasRules: Array<string | number> = [CATALOG_ALIAS_PATTERN, MIN_CATALOG_ALIAS_LENGTH, MAX_CATALOG_ALIAS_LENGTH]
const registry: CatalogRegistry = 'exchange.epistola.app'
const namespace: CatalogNamespace = 'acme-corp'

// A catalog migrated from wire v7 records no release, and so no release fingerprint, for its
// declared dependencies.
const migratedDependency: CatalogDependency = { alias: 'shared', registry: 'acme.com', namespace: 'acme', catalogKey: 'shared', releaseVersion: null, releaseFingerprint: null }
// @ts-expect-error a catalog dependency always writes its release fingerprint member
const unfingerprintedDependency: CatalogDependency = { alias: 'shared', registry: 'acme.com', namespace: 'acme', catalogKey: 'shared', releaseVersion: null }
// A declaration pins an exact release; it carries no version selector.
// @ts-expect-error a catalog dependency has no version selector
const selectorDependency: CatalogDependency = { alias: 'shared', registry: 'acme.com', namespace: 'acme', catalogKey: 'shared', version: '^1.2.0', releaseVersion: '1.4.0', releaseFingerprint: 'v5:69e540ae7bea571f81ff51919c8fd7d4dfca8d792da9fcc5a559034218feaa42' }
const fingerprintPattern: string = CATALOG_RELEASE_FINGERPRINT_PATTERN

// A release carries its id and producer metadata (wire v8), neither covered by the fingerprint.
const identifiedRelease: CatalogManifest['release'] = {
  version: '1.0.0',
  releaseId: 'k7m2x9qa',
  metadata: { 'app.epistola.suite': { renderingDefaultsVersion: 6 } },
}
// @ts-expect-error release metadata is an object per namespace, never a scalar
const scalarReleaseMetadata: CatalogManifest['release'] = { version: '1.0.0', metadata: { 'app.epistola.suite': 6 } }
const releaseIdRules: Array<string | number> = [CATALOG_RELEASE_ID_PATTERN, MIN_CATALOG_RELEASE_ID_LENGTH, MAX_CATALOG_RELEASE_ID_LENGTH]

// A release names the release it was made from (wire v8), by number and fingerprint only.
const releaseBase: ReleaseBase = {
  version: '1.0.0',
  fingerprint: 'v5:69e540ae7bea571f81ff51919c8fd7d4dfca8d792da9fcc5a559034218feaa42',
}
const releaseWithBase: CatalogManifest['release'] = { version: '1.0.1', base: releaseBase }
// @ts-expect-error a base is identity only: it carries no per-resource fingerprints
const baseWithResources: ReleaseBase = { ...releaseBase, resourceFingerprints: { algorithm: 'v3', resources: {} } }
// @ts-expect-error a base names its release's fingerprint
const baseWithoutFingerprint: ReleaseBase = { version: '1.0.0' }

// A stencil carries no version from wire v8.
const stencil: Omit<StencilResource, 'content'> = { type: 'stencil', key: 'letter', name: 'Letter' }
// @ts-expect-error a stencil version is not part of wire v8
const versionedStencil: Omit<StencilResource, 'content'> = { type: 'stencil', key: 'letter', name: 'Letter', version: 3 }

// Content names another catalog by alias alone (contract ADR 0003); the registry and namespace are its declaration's.
const themeRef: ThemeRefOverride = { type: 'override', themeKey: 'corporate', catalogKey: 'shared' }
// @ts-expect-error a theme reference names no namespace
const qualifiedThemeRef: ThemeRefOverride = { type: 'override', themeKey: 'corporate', catalogKey: 'shared', namespace: 'acme' }
// @ts-expect-error a code-list binding names no registry
const qualifiedBinding: NonNullable<AttributeResource['codeListBinding']> = { catalogKey: 'shared', key: 'countries', registry: 'acme.com' }
// @ts-expect-error a template names its theme's catalog by alias alone
const qualifiedTemplateTheme: Partial<TemplateResource> = { themeKey: 'corporate', themeCatalogKey: 'shared', themeNamespace: 'acme' }
const identityPatterns: string[] = [CATALOG_NAMESPACE_PATTERN, CATALOG_REGISTRY_PATTERN]

// Wire v8 calls a resource's address its key (#84); the old names are not part of it.
// @ts-expect-error a theme reference names its theme by themeKey, not themeId
const legacyThemeRef: ThemeRefOverride = { type: 'override', themeId: 'corporate' }
// @ts-expect-error a resource is addressed by key, not slug
const legacyStencil: Omit<StencilResource, 'content'> = { type: 'stencil', slug: 'letter', name: 'Letter' }
// @ts-expect-error the catalog icon is iconImageKey, not iconAssetSlug
const legacyPresentation: CatalogPresentation = { iconAssetSlug: 'logo' }
// @ts-expect-error an attribute assignment names its catalog by catalogKey, not catalog
const legacyAttribute: AttributeAssignment = { catalog: 'system', key: 'locale', value: 'nl-NL' }

// The schema bounds keywords at 20; the type must stay a plain array rather than a tuple union.
const authoredKeywords: string[] = ['documents', 'getting-started']
const keywordCatalog: CatalogInfo = { registry: 'acme.com', namespace: 'acme', key: 'fixture', name: 'Fixture', keywords: authoredKeywords }
const keyword: CatalogKeyword = 'documents'

const locale: AttributeAssignment = { catalogKey: 'system', key: 'locale', value: 'nl-NL' }
const license: CatalogLicense = { name: 'Proprietary', url: 'https://example.test/license' }

const presentation: CatalogPresentation = { iconImageKey: 'logo', imageKeys: ['hero'] }

const asset: ImageResource = {
  type: 'image',
  key: 'logo',
  name: 'Logo',
  mediaType: 'image/svg+xml',
  contentHash: '0000000000000000000000000000000000000000000000000000000000000000',
}

const detail: ResourceDetail = { schemaVersion: 9, resource: asset }
const acceptsTemplate = (resource: TemplateResource): TemplateResource => resource
const pdfaEnabled: TemplateResource['pdfaEnabled'] = false

// A data example has a key from wire v8; its name stays the display name.
const example: DataExampleEntry = { key: 'standard-letter', name: 'Standard letter', data: { name: 'Jan' } }
// @ts-expect-error a wire-v8 data example has a key
const unkeyedExample: DataExampleEntry = { name: 'Standard letter', data: {} }

// A resource may carry producer-specific metadata by reverse-DNS namespace, each an object.
const resourceMetadata: TemplateResource['metadata'] = { 'com.example.authoring': { reviewedBy: 'design' } }
const plainVariant: VariantEntry = { key: 'english' }
// @ts-expect-error a variant carries no metadata of its own
const variantMetadata: VariantEntry = { key: 'english', metadata: { 'app.epistola.suite': {} } }
// @ts-expect-error a namespace holds an object
const scalarMetadata: TemplateResource['metadata'] = { 'app.epistola.suite': 6 }

// A template may describe itself in plain text (#97).
const description: TemplateResource['description'] = 'A one-page letter.'
const noDescription: TemplateResource['description'] = null

// A catalog may name a default theme and declare its presets (ADR 0007); both are optional.
const ownTheme: CatalogThemeRef = { key: 'corporate' }
const sharedTheme: CatalogThemeRef = { key: 'corporate', catalogKey: 'shared' }
// @ts-expect-error a default theme names its catalog by alias alone
const qualifiedDefaultTheme: CatalogThemeRef = { key: 'corporate', catalogKey: 'shared', registry: 'acme.com' }
// @ts-expect-error a default theme names its theme by key
const unkeyedTheme: CatalogThemeRef = { catalogKey: 'shared' }
const presets: CatalogPresetDeclaration[] = [{ key: 'muted', name: 'Muted' }, { key: 'label', name: 'Label', description: null }]
// @ts-expect-error a declared preset has a name
const unnamedPreset: CatalogPresetDeclaration = { key: 'muted' }
const themedCatalog: CatalogInfo = { registry: 'acme.com', namespace: 'acme', key: 'fixture', name: 'Fixture', defaultTheme: sharedTheme, presets }
const unthemedCatalog: CatalogInfo = { registry: 'acme.com', namespace: 'acme', key: 'fixture', name: 'Fixture', defaultTheme: null }
const defaultThemeOf = (catalog: CatalogInfo): CatalogThemeRef | null | undefined => catalog.defaultTheme
const presetKeysOf = (catalog: CatalogInfo): string[] => (catalog.presets ?? []).map((preset) => preset.key)
const presetRules: Array<string | number> = [
  CATALOG_PRESET_KEY_PATTERN,
  MAX_CATALOG_PRESET_KEY_LENGTH,
  MAX_CATALOG_PRESET_NAME_LENGTH,
  MAX_CATALOG_PRESET_DESCRIPTION_LENGTH,
]

const v8Rules: Array<string | number> = [
  CATALOG_ARCHIVE_PATH_PATTERN,
  CATALOG_RESOURCE_KEY_PATTERN,
  MIN_CATALOG_RESOURCE_KEY_LENGTH,
  MAX_CATALOG_RESOURCE_KEY_LENGTH,
  MAX_TEMPLATE_DESCRIPTION_LENGTH,
  CATALOG_METADATA_NAMESPACE_PATTERN,
  MAX_CATALOG_METADATA_NAMESPACE_LENGTH,
  MAX_CATALOG_METADATA_NAMESPACES,
  MAX_CATALOG_METADATA_BYTES,
]

void example
void unkeyedExample
void resourceMetadata
void variantMetadata
void plainVariant
void scalarMetadata
void description
void noDescription
void v8Rules
void manifest
void migratedDependency
void unfingerprintedDependency
void selectorDependency
void fingerprintPattern
void identifiedRelease
void scalarReleaseMetadata
void releaseIdRules
void releaseBase
void releaseWithBase
void baseWithResources
void baseWithoutFingerprint
void stencil
void versionedStencil
void unregisteredDependency
void unaliasedDependency
void qualifiedResourceDependency
void aliasRules
void qualifiedBinding
void qualifiedTemplateTheme
void qualifiedDefaultTheme
void registry
void namespace
void themeRef
void qualifiedThemeRef
void legacyThemeRef
void legacyStencil
void legacyPresentation
void legacyAttribute
void identityPatterns
void keywordCatalog
void keyword
void locale
void license
void presentation
void detail
void acceptsTemplate
void pdfaEnabled
void ownTheme
void sharedTheme
void unkeyedTheme
void presets
void unnamedPreset
void themedCatalog
void unthemedCatalog
void defaultThemeOf
void presetKeysOf
void presetRules

// A data type (wire v9): any root type, examples of any JSON value, one of them taken from another.
const address: DataTypeResource = {
  type: 'dataType',
  key: 'address',
  name: 'Address',
  schema: { type: 'object', properties: { city: { type: 'string' }, country: { $ref: 'epistola:dataType/geo/country' } } },
  dataExamples: [
    { key: 'utrecht', name: 'Utrecht', data: { city: 'Utrecht' } },
    { key: 'again', name: 'Again', data: { $epistolaExample: 'epistola:dataType/address#utrecht' } },
  ],
}
const currency: DataTypeResource = { type: 'dataType', key: 'currency', name: 'Currency', schema: { enum: ['EUR'] }, dataExamples: [{ key: 'euro', name: 'Euro', data: 'EUR' }] }
const dataTypeDetail: ResourceDetail = { schemaVersion: 9, resource: address }
void currency
void dataTypeDetail

const textSourceKeys: string[] = ['chosen-text']
const textSourceTags: string[] = ['decision']
const textOffer: import('../ts/index.js').TextOffer = { sources: [{ catalog: 'legal', texts: textSourceKeys, tags: textSourceTags }] }
void textOffer
// A theme that inherits from others (wire v9, contract ADR 0015): in its own catalog, or by alias in another.
const parksTheme: ThemeResource = { type: 'theme', key: 'parks', name: 'Parks', inheritsFrom: [{ key: 'house-style', catalogKey: 'brand' }, { key: 'form-styles' }] }
// @ts-expect-error a base names its theme by key
const keylessBase: ThemeResource = { type: 'theme', key: 'parks', name: 'Parks', inheritsFrom: [{ catalogKey: 'brand' }] }
void parksTheme
void keylessBase
