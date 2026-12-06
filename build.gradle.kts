// Declared here so every module that publishes loads the plugin in one classloader scope. Applying
// it in two sibling projects that differ in which other plugins they carry puts its shared build
// service in two scopes, and Gradle refuses to wire them together.
plugins {
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.kotlin.jvm) apply false
}

// Aggregate entry points, so the gate is one command whatever the module layout becomes.

// Every publication, the Scala artifacts included, is one the BOM manages.
val platformCoversEveryPublishedModule =
    tasks.register("platformCoversEveryPublishedModule") {
        group = "verification"
        description = "Fails when a Gradle publication is missing from libtmux-bom, or vice versa."

        val platform = project(":libtmux-bom")
        val published = provider {
            subprojects
                .filter { it != platform }
                .flatMap { candidate ->
                    candidate.extensions
                        .findByType(PublishingExtension::class.java)
                        ?.publications
                        ?.withType(MavenPublication::class.java)
                        ?.map { "${it.groupId}:${it.artifactId}:${it.version}" }
                        ?: emptyList()
                }
                .toSortedSet()
        }
        // A constraint names a project; what the platform's POM manages is that project's published
        // artifact, whose id can differ from the project name (a Scala artifact's _3 suffix).
        val managed = provider {
            platform.configurations
                .getByName("api")
                .dependencyConstraints
                .map { constraint ->
                    val artifactId = rootProject.findProject(":${constraint.name}")
                        ?.extensions
                        ?.findByType(PublishingExtension::class.java)
                        ?.publications
                        ?.withType(MavenPublication::class.java)
                        ?.firstOrNull()
                        ?.artifactId
                        ?: constraint.name
                    "${constraint.group}:$artifactId:${constraint.version}"
                }
                .toSortedSet()
        }

        doLast {
            val shipped = published.get()
            val listed = managed.get()
            require(shipped == listed) {
                buildString {
                    appendLine("libtmux-bom does not manage what this repository publishes.")
                    (shipped - listed).forEach { appendLine("  published but not in the platform: $it") }
                    (listed - shipped).forEach { appendLine("  in the platform but not published: $it") }
                }
            }
            logger.lifecycle("libtmux-bom manages all ${shipped.size} Gradle-published artifacts")
        }
    }

/**
 * Nothing written in Java may depend on the Kotlin module.
 *
 * Per the JSpecify specification a class carrying `@kotlin.Metadata` is not null-marked, because the
 * Kotlin compiler does not yet emit full nullness information into binaries (KT-47417). A
 * Kotlin-authored API is therefore strictly worse for a Java consumer and invisible to NullAway, so
 * the sugar is allowed to depend on the library and never the other way round.
 *
 * Stated as a build failure rather than as a paragraph somebody has to have read.
 */
val kotlinStaysDownstream =
    tasks.register("kotlinStaysDownstream") {
        group = "verification"
        description = "Fails when a module that is not itself Kotlin depends on libtmux-kotlin."

        val offenders = provider {
            subprojects
                .filter { it.name != "libtmux-kotlin" && !it.plugins.hasPlugin("org.jetbrains.kotlin.jvm") }
                .filter { candidate ->
                    candidate.configurations.any { configuration ->
                        configuration.dependencies.any { it.name == "libtmux-kotlin" }
                    }
                }
                .map { it.path }
        }

        doLast {
            val found = offenders.get()
            require(found.isEmpty()) {
                "these are not Kotlin and must not depend on libtmux-kotlin: ${found.joinToString(", ")}"
            }
            logger.lifecycle("libtmux-kotlin is depended on by nothing that would lose its nullness")
        }
    }

apply(from = "build-logic/conventions/src/main/kotlin/libtmux.tmux-quarantine-gate.gradle.kts")

val clojureDependencyMetadata =
    tasks.register("clojureDependencyMetadata") {
        group = "verification"
        description = "Checks deps.edn against the checked-in development dependency baseline."
        val depsEdn = layout.projectDirectory.file("deps.edn")
        val exampleDepsEdn = layout.projectDirectory.file("examples/api/clojure/deps.edn")
        val gradleProperties = layout.projectDirectory.file("gradle.properties")
        val clojureVersion = libs.versions.clojure
        val coreAsyncVersion = libs.versions.core.async
        val rootDirFile = layout.projectDirectory.asFile
        inputs.files(depsEdn, exampleDepsEdn, gradleProperties)
        doLast {
            val clojureVer = clojureVersion.get()
            val coreAsyncVer = coreAsyncVersion.get()
            val developmentVersion =
                gradleProperties.asFile.useLines { lines ->
                    lines.first { it.startsWith("libtmuxVersion=") }.substringAfter('=')
                }
            val expected =
                mapOf(
                    "org.clojure/clojure" to clojureVer,
                    "org.clojure/core.async" to coreAsyncVer,
                    "io.github.libtmux/libtmux" to developmentVersion,
                    "io.github.libtmux/libtmux-junit5" to developmentVersion,
                )
            val examplesExpected =
                mapOf(
                    "org.clojure/clojure" to clojureVer,
                    "io.github.libtmux/libtmux-clojure" to developmentVersion,
                    "io.github.libtmux/libtmux-clojure-core-async" to developmentVersion,
                )
            listOf(depsEdn to expected, exampleDepsEdn to examplesExpected).forEach { (source, baseline) ->
                val declared = source.asFile.readText()
                val location = source.asFile.relativeTo(rootDirFile)
                baseline.forEach { (coordinate, version) ->
                    val declaredVersions =
                        Regex("${Regex.escape(coordinate)}\\s+\\{:mvn/version\\s+\"([^\"]+)\"")
                            .findAll(declared)
                            .map { it.groupValues[1] }
                            .toList()
                    require(declaredVersions.isNotEmpty()) {
                        "$location must declare $coordinate at the development baseline $version"
                    }
                    require(declaredVersions.all { it == version }) {
                        "every declaration of $coordinate in $location must use " +
                            "the development baseline $version; found $declaredVersions"
                    }
                }
            }
        }
    }

tasks.register("check") {
    group = "verification"
    description = "Every gate that must hold before publication."
    dependsOn(subprojects.filter { it.buildFile.exists() }.map { "${it.path}:check" })
    dependsOn(
        platformCoversEveryPublishedModule,
        kotlinStaysDownstream,
        clojureDependencyMetadata,
        "everyTestModuleIsQuarantined",
    )
    // An included build's tasks are not this build's subprojects, so its tests would otherwise
    // never run in the gate: the generators every facade compiles against, the conventions' own
    // helpers, the Doclet's lint, and the refusal every module's tests start under.
    dependsOn(
        listOf("codegen", "conventions", "catalog-doclet", "test-sandbox")
            .map { gradle.includedBuild("build-logic").task(":$it:check") },
    )
}
