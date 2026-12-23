<!--
SPDX-FileCopyrightText: Epistola Nederland B.V.

SPDX-License-Identifier: EUPL-1.2
-->

# Epistola Kotlin Client for Spring Boot 4 (`client-spring4-restclient`)

The Kotlin client for **Spring Framework 7 and Jackson 3**. It is
[`client-spring3-restclient`](../kotlin-spring-restclient/README.md) built for Spring Boot 4: the same
spec, the same generator, the same packages, classes and builders. Everything in that README applies
here; this page lists only what differs.

```kotlin
dependencies {
    implementation("app.epistola.contract:client-spring4-restclient:2.1.2")
}
```

## What differs

- **Jackson 3** (`tools.jackson`). `EpistolaJson.objectMapper` is a `JsonMapper`, and
  `ResultCollector.Builder.objectMapper` takes a Jackson 3 `ObjectMapper`. Annotations stay in
  `com.fasterxml.jackson.annotation`, as in Jackson 3 itself.
- **`epistolaMessageConverters()`** installs Spring's default converters with the client's as the
  JSON converter (`configureMessageConverters { registerDefaults().withJsonConverter(…) }`), and
  removes every other converter that writes JSON, including the part converters of a multipart
  request. Spring 7 puts converters given as a list (`messageConverters(…)`,
  `RestClient.builder(restTemplate)`, a Boot application's converter beans) ahead of the JSON
  converter, so on a builder that has them, setting the JSON converter alone is not enough. Other
  converters stay. Needs Spring Framework 7.0.3 or later.
- **Only the Kotlin module** is registered, in `EpistolaJson` and in the generated `Serializer`:
  modules a host has on its classpath (Scala's, for one) do not change what the client reads.
- **Dates are ISO-8601 text.** `EpistolaJson` writes a `date-time` as the contract declares it; the
  Spring 6 build's mapper writes a number.

## Compatibility

Built against Spring Framework 7.0 and Jackson 3.1, the lines Spring Boot 4.1 ships, so it runs on
any Spring Boot 4.1 or later application.

## How it is built

`build.gradle.kts` generates the client with `useSpringBoot4` and `useJackson3`, applies the code
generation in `../../build-logic/kotlin-spring-client.gradle.kts` (shared with the Spring 6 build),
and compiles the Spring 6 build's hand-written sources and tests except the few bound to Jackson 2
(`jackson2Sources`), which have a Jackson 3 version under this module's `src/`. A change to a shared
source is therefore tested in both builds.
