import java.net.URI
import java.net.URLClassLoader
import java.nio.file.FileSystems
import java.nio.file.Path

// This project's API carries no compatibility guarantee (see CONTRIBUTING.md): a release may break
// callers without notice. What it promises instead is that every break is written down. This gate
// compares the module's built jar against its own last released coordinate,
// io.github.libtmux:<artifactId>:<libtmuxApiBaseline>, and fails when a source- or
// binary-incompatible change touches a public type that MIGRATION.md's "## Next release" section
// does not name on its own `api-break:` line. A mention of the type in prose is not an entry.
//
// Scala modules resolve `<project.name>_3` and also run tasty-mima (on tasty-query 1.10.0, which
// reads Scala 3.9 TASTy) to catch opaque-type and TASTy-only breaks bytecode diffing misses.
abstract class ApiDiffExtension {
    // Packages japicmp should not compare. Empty by default — most modules have no equivalent of
    // core's io.github.libtmux.internal, a package public only because several packages here share
    // it, and hidden from an actual caller by the module descriptor rather than by Java visibility.
    abstract val excludePackages: ListProperty<String>
}

val apiDiff = extensions.create<ApiDiffExtension>("apiDiff")

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
val apiBaselineVersion = providers.gradleProperty("libtmuxApiBaseline")
val isScalaModule = plugins.hasPlugin("scala")
val publishedArtifactId = if (isScalaModule) "${project.name}_3" else project.name

val japicmpTool = configurations.create("japicmpTool") { isCanBeConsumed = false }

// Detached, because a configuration of this project resolves io.github.libtmux:<artifactId> to
// the project itself whenever the project's version sorts above the baseline, as every 0.1.N does
// above the alphas and above the 0.1.N before it.
val apiBaselineJar =
    configurations.detachedConfiguration(
        *listOfNotNull(
            apiBaselineVersion.orNull?.let { project.dependencies.create("io.github.libtmux:$publishedArtifactId:$it") }
        ).toTypedArray()
    ).apply { isTransitive = false }

dependencies {
    "japicmpTool"(
        "com.github.siom79.japicmp:japicmp:${libs.findVersion("japicmp").orElseThrow().requiredVersion}:jar-with-dependencies"
    )
}

// Lenient: an unresolvable baseline (no network, or a version not yet published) is reported by the
// gate below rather than by a hard failure here, which would also break every offline build.
val apiBaselineFiles = apiBaselineJar.incoming.artifactView { isLenient = true }.files

// The released jar, and only that: a version that does not resolve can come back as this build's
// own jar, and comparing a jar with itself passes every time.
val apiBaselineResolved =
    provider {
        val version = apiBaselineVersion.orNull
        version != null && apiBaselineFiles.files.singleOrNull()?.name == "$publishedArtifactId-$version.jar"
    }

val apiDiffReport = layout.buildDirectory.file("reports/japicmp/report.xml")

val generateApiDiffReport =
    tasks.register<JavaExec>("generateApiDiffReport") {
        group = "verification"
        description = "Runs japicmp comparing this build's jar against the last released one."
        classpath = japicmpTool
        mainClass.set("japicmp.JApiCmp")

        val newJar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
        val report = apiDiffReport
        val exclude = apiDiff.excludePackages

        inputs.file(newJar)
        inputs.files(apiBaselineFiles).optional(true)
        inputs.property("excludePackages", exclude)
        outputs.file(report)

        val resolved = apiBaselineResolved
        val baselineFiles = apiBaselineFiles
        onlyIf { resolved.get() }

        doFirst {
            report.get().asFile.parentFile.mkdirs()
        }
        argumentProviders.add(
            CommandLineArgumentProvider {
                buildList {
                    add("--old")
                    add(baselineFiles.singleFile.absolutePath)
                    add("--new")
                    add(newJar.get().asFile.absolutePath)
                    add("-a")
                    add("public")
                    val excluded = exclude.get()
                    if (excluded.isNotEmpty()) {
                        // The module descriptor, not Java accessibility, is what actually hides a package
                        // listed here; a caller can never reach it either way.
                        add("--exclude")
                        add(excluded.joinToString(","))
                    }
                    add("--ignore-missing-classes")
                    add("--xml-file")
                    add(report.get().asFile.absolutePath)
                }
            },
        )
    }

// Using a nested object avoids capturing the Gradle script instance in task actions,
// which keeps the configuration cache serializable.
object ApiDiffNotes {
    fun readNextReleaseSection(migrationNotes: File): String {
        val notes = migrationNotes.readText()
        val start = notes.indexOf("## Next release")
        require(start >= 0) { "MIGRATION.md has no \"## Next release\" section" }
        val end = notes.indexOf("\n## ", start + 1).let { if (it < 0) notes.length else it }
        return notes.substring(start, end)
    }

    fun declaredApiBreaks(migrationNotes: File): Set<String> =
        Regex("(?m)^api-break: ([A-Za-z_][A-Za-z0-9_]*)\\s*$")
            .findAll(readNextReleaseSection(migrationNotes))
            .map { it.groupValues[1] }
            .toSet()

    fun foldApiBreakName(fqn: String): String {
        val clean = fqn.trim()
            .substringAfter(' ')
            .substringBefore('#')
            .substringBefore('(')
        // Top-level Scala definitions generated into `$package` classes report their enclosing package
        // synthetic class; strip `$package` and use the member name when present.
        val parts = clean.split('.')
        val packageIndex = parts.indexOfFirst { it.endsWith("\$package") || it.endsWith("\$package\$") }
        if (packageIndex >= 0 && packageIndex + 1 < parts.size) {
            return parts[packageIndex + 1].substringBefore('$')
        }
        return clean.substringAfterLast('.').substringBefore('$')
    }
}

tasks.register("checkApiDiffAgainstMigrationNotes") {
    group = "verification"
    description = "Fails when a source- or binary-incompatible public API change has no api-break line."
    dependsOn(generateApiDiffReport)

    val report = apiDiffReport
    val migrationNotes = rootProject.file("MIGRATION.md")
    val baselineVersion = apiBaselineVersion
    val baselineResolvable = apiBaselineResolved
    val artifactId = publishedArtifactId
    // Offline work may skip the gate; CI may not, or an unreachable baseline reads as a pass.
    val strict = providers.environmentVariable("CI").isPresent
    inputs.file(migrationNotes)

    doLast {
        fun apiBreak(element: org.w3c.dom.Element): Boolean {
            if (element.getAttribute("sourceCompatible") == "false" ||
                element.getAttribute("binaryCompatible") == "false"
            ) {
                return true
            }
            for (tag in listOf("method", "constructor", "field")) {
                val members = element.getElementsByTagName(tag)
                for (index in 0 until members.length) {
                    val member = members.item(index) as org.w3c.dom.Element
                    if (member.getAttribute("sourceCompatible") == "false" ||
                        member.getAttribute("binaryCompatible") == "false"
                    ) {
                        return true
                    }
                }
            }
            return false
        }

        fun skip(reason: String) {
            if (strict) throw GradleException("API gate cannot run in CI: $reason")
            logger.warn("API gate skipped: $reason")
        }
        if (!baselineVersion.isPresent) {
            skip("no libtmuxApiBaseline property is set")
            return@doLast
        }
        if (!baselineResolvable.get()) {
            skip(
                "io.github.libtmux:$artifactId:${baselineVersion.get()} is not resolvable from " +
                    "the configured repositories"
            )
            return@doLast
        }

        val document = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(report.get().asFile)
        val classes = document.getElementsByTagName("class")
        val declared = ApiDiffNotes.declaredApiBreaks(migrationNotes)

        val undocumented = sortedSetOf<String>()
        for (i in 0 until classes.length) {
            val element = classes.item(i) as org.w3c.dom.Element
            if (!apiBreak(element)) continue
            val fqn = element.getAttribute("fullyQualifiedName")
            val simpleName = ApiDiffNotes.foldApiBreakName(fqn)
            if (simpleName !in declared) undocumented += "$fqn (as $simpleName)"
        }

        require(undocumented.isEmpty()) {
            "source- or binary-incompatible change(s) missing an `api-break:` line in " +
                "MIGRATION.md's \"## Next release\" section:\n" +
                undocumented.joinToString("\n") { "  $it" }
        }
        logger.lifecycle("every source- or binary-incompatible public API change has an api-break line")
    }
}

tasks.named("check") { dependsOn("checkApiDiffAgainstMigrationNotes") }

if (isScalaModule) {
    val tastyMimaIntf = configurations.create("tastyMimaIntf") { isCanBeConsumed = false }
    val tastyMimaImpl = configurations.create("tastyMimaImpl") {
        isCanBeConsumed = false
        // tasty-mima 1.4.1 names tasty-query 1.6.1, which cannot read Scala 3.9 TASTy.
        resolutionStrategy.force("ch.epfl.scala:tasty-query_3:1.10.0")
    }
    dependencies {
        "tastyMimaIntf"("ch.epfl.scala:tasty-mima-interface:1.4.1")
        "tastyMimaImpl"("ch.epfl.scala:tasty-mima_3:1.4.1")
        "tastyMimaImpl"("ch.epfl.scala:tasty-query_3:1.10.0")
    }

    val tastyMimaReport = layout.buildDirectory.file("reports/tasty-mima/report.txt")

    val checkTastyMima = tasks.register("checkTastyMimaAgainstMigrationNotes") {
        group = "verification"
        description = "Runs tasty-mima comparing TASTy against the baseline and verifies api-break lines."
        val jarTask = tasks.named<Jar>("jar")
        dependsOn(jarTask)

        val newJar = jarTask.flatMap { it.archiveFile }
        val report = tastyMimaReport
        val migrationNotes = rootProject.file("MIGRATION.md")
        val baselineVersion = apiBaselineVersion
        val baselineResolvable = apiBaselineResolved
        val baselineFiles = apiBaselineFiles
        val artifactId = publishedArtifactId
        val strict = providers.environmentVariable("CI").isPresent
        val compileCp = project.extensions.getByType<SourceSetContainer>().named("main").map { it.compileClasspath }
        val intfFiles = tastyMimaIntf.incoming.files
        val implFiles = tastyMimaImpl.incoming.files

        inputs.file(newJar)
        inputs.file(migrationNotes)
        inputs.files(baselineFiles).optional(true)
        inputs.files(compileCp)
        inputs.files(intfFiles)
        inputs.files(implFiles)
        outputs.file(report)

        doLast {
            fun skip(reason: String) {
                if (strict) throw GradleException("TASTy MiMa gate cannot run in CI: $reason")
                logger.warn("TASTy MiMa gate skipped: $reason")
            }
            if (!baselineVersion.isPresent) {
                skip("no libtmuxApiBaseline property is set")
                return@doLast
            }
            if (!baselineResolvable.get()) {
                skip("io.github.libtmux:$artifactId:${baselineVersion.get()} is not resolvable")
                return@doLast
            }

            val oldJarPath = baselineFiles.singleFile.toPath()
            val newJarPath = newJar.get().asFile.toPath()
            val jrtModules = FileSystems.getFileSystem(URI.create("jrt:/")).getPath("/modules")
            val jrtPaths = java.nio.file.Files.list(jrtModules).use { stream -> stream.toList() }
            val deps = compileCp.get().files.map { it.toPath() }
            val prevCp = jrtPaths + listOf(oldJarPath) + deps
            val currCp = jrtPaths + listOf(newJarPath) + deps

            val intfUrls = intfFiles.files.map { it.toURI().toURL() }.toTypedArray()
            val intfSet = intfFiles.files.map { it.name }.toSet()
            val implUrls = implFiles.files.filterNot { it.name in intfSet }.map { it.toURI().toURL() }.toTypedArray()

            val problems: List<Pair<String, String>> = URLClassLoader(intfUrls, ClassLoader.getPlatformClassLoader()).use { intfLoader ->
                val tmClass = intfLoader.loadClass("tastymima.intf.TastyMiMa")
                val cfgClass = intfLoader.loadClass("tastymima.intf.Config")
                val problemClass = intfLoader.loadClass("tastymima.intf.Problem")
                val config = cfgClass.getDeclaredConstructor().newInstance()
                val newInstance = tmClass.getMethod(
                    "newInstance",
                    Array<java.net.URL>::class.java,
                    ClassLoader::class.java,
                    cfgClass,
                )
                val instance = newInstance.invoke(null, implUrls, intfLoader, config)
                val analyze = tmClass.getMethod(
                    "analyze",
                    List::class.java,
                    Path::class.java,
                    List::class.java,
                    Path::class.java,
                )
                @Suppress("UNCHECKED_CAST")
                val found = analyze.invoke(instance, prevCp, oldJarPath, currCp, newJarPath) as List<Any>
                val getPath = problemClass.getMethod("getPathString")
                val getDesc = problemClass.getMethod("getDescription")
                found.map { p -> (getPath.invoke(p) as String) to (getDesc.invoke(p) as String) }
            }

            val reportFile = report.get().asFile
            reportFile.parentFile.mkdirs()
            reportFile.writeText(
                if (problems.isEmpty()) "No TASTy compatibility problems found.\n"
                else problems.joinToString("\n", postfix = "\n") { (path, desc) -> "$path :: $desc" }
            )

            val declared = ApiDiffNotes.declaredApiBreaks(migrationNotes)
            val undocumented = sortedSetOf<String>()
            for ((path, desc) in problems) {
                val rawType = path.substringBefore('#').substringBefore(' ')
                // tasty-mima reports member paths like `io.github.libtmux.scaladsl.Pane.foo`;
                // only strip a trailing lowercase/angle-bracket member segment when its parent
                // segment is a type (starts uppercase), so top-level defs like `oxdirect.openInScope`
                // fold to `openInScope` instead of the package name.
                val segments = rawType.split('.')
                val last = segments.lastOrNull().orEmpty()
                val parent = if (segments.size >= 2) segments[segments.size - 2] else ""
                val typeSegments = if (
                    segments.size > 1 &&
                    parent.firstOrNull()?.isUpperCase() == true &&
                    (last.firstOrNull()?.isLowerCase() == true || last.startsWith("<"))
                ) {
                    segments.dropLast(1)
                } else {
                    segments
                }
                val simpleName = ApiDiffNotes.foldApiBreakName(typeSegments.joinToString("."))
                if (simpleName !in declared) undocumented += "$path (as $simpleName) :: $desc"
            }

            require(undocumented.isEmpty()) {
                "TASTy-incompatible change(s) missing an `api-break:` line in " +
                    "MIGRATION.md's \"## Next release\" section:\n" +
                    undocumented.joinToString("\n") { "  $it" }
            }
            logger.lifecycle("every TASTy-incompatible change (${problems.size} total) has an api-break line")
        }
    }

    tasks.named("check") { dependsOn(checkTastyMima) }
}
