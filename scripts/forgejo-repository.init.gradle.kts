// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

// Adds Forgejo's Maven registry as a publishing repository named `Forgejo` to every build it is
// passed to (`--init-script`), so the modules' own build files need not know about it. Used by
// scripts/publish-forgejo.sh, which documents the variables.
val forgejoUrl: String = System.getenv("FORGEJO_URL")?.trimEnd('/') ?: error("FORGEJO_URL is not set")
val forgejoOwner: String = System.getenv("FORGEJO_OWNER") ?: error("FORGEJO_OWNER is not set")
val forgejoToken: String = System.getenv("FORGEJO_TOKEN") ?: error("FORGEJO_TOKEN is not set")

allprojects {
    pluginManager.withPlugin("maven-publish") {
        extensions.configure(PublishingExtension::class.java) {
            repositories.maven {
                name = "Forgejo"
                url = uri("$forgejoUrl/api/packages/$forgejoOwner/maven")
                // Plain HTTP only for a local test instance.
                isAllowInsecureProtocol = forgejoUrl.startsWith("http://localhost:")
                credentials(HttpHeaderCredentials::class.java) {
                    name = "Authorization"
                    value = "token $forgejoToken"
                }
                authentication.create("header", HttpHeaderAuthentication::class.java)
            }
        }
    }
}
