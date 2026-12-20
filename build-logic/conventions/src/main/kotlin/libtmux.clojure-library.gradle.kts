import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.jvm.toolchain.JavaToolchainService

plugins { id("libtmux.published-library") }

mavenPublishing {
    configure(JavaLibrary(javadocJar = JavadocJar.None(), sourcesJar = SourcesJar.Sources()))
}

val clojureLibraries = extensions.getByType<VersionCatalogsExtension>().named("libs")
val clojureSourceSets = extensions.getByType<SourceSetContainer>()
val clojureJavaToolchains = extensions.getByType<JavaToolchainService>()
val clojureJavaVersion = providers.gradleProperty("libtmuxJavaVersion").getOrElse("25").toInt()
val clojureVersion =
    providers.gradleProperty("libtmuxClojureVersion")
        .getOrElse(clojureLibraries.findVersion("clojure").orElseThrow().requiredVersion)

clojureSourceSets.named("main") { resources.srcDir("src/main/clojure") }
clojureSourceSets.named("test") {
    resources.srcDir("src/test/clojure")
    resources.srcDir(rootProject.file("gradle/clojure-runner"))
    resources.exclude("agent/**")
}

dependencies { "api"("org.clojure:clojure:$clojureVersion") }

val namespaceGuardAsm = configurations.create("clojureNamespaceGuardAsm") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
dependencies { add(namespaceGuardAsm.name, clojureLibraries.findLibrary("asm").orElseThrow()) }
val compileNamespaceGuard = tasks.register<JavaCompile>("compileClojureNamespaceGuard") {
    source(rootProject.fileTree("gradle/clojure-runner/agent") { include("**/*.java") })
    classpath = namespaceGuardAsm
    destinationDirectory.set(layout.buildDirectory.dir("namespace-guard/classes"))
    javaCompiler.set(clojureJavaToolchains.compilerFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
    options.release.set(21)
}
val namespaceGuardBootstrap = tasks.register<Jar>("clojureNamespaceGuardBootstrap") {
    from(compileNamespaceGuard.flatMap { it.destinationDirectory }) {
        include("libtmux/internal/loadguard/LoadGuard.class")
    }
    archiveFileName.set("namespace-guard-bootstrap.jar")
    destinationDirectory.set(layout.buildDirectory.dir("namespace-guard"))
}
val namespaceGuardAsmJar = tasks.register<Jar>("clojureNamespaceGuardAsm") {
    from(provider { namespaceGuardAsm.map { zipTree(it) } }) {
        exclude("META-INF/MANIFEST.MF", "module-info.class")
    }
    archiveFileName.set("namespace-guard-asm.jar")
    destinationDirectory.set(layout.buildDirectory.dir("namespace-guard"))
}
val namespaceGuardAgent = tasks.register<Jar>("clojureNamespaceGuardAgent") {
    from(compileNamespaceGuard.flatMap { it.destinationDirectory }) {
        exclude("libtmux/internal/loadguard/LoadGuard.class")
    }
    manifest.attributes(
        "Premain-Class" to "libtmux.internal.loadguard.NamespaceAgent",
        "Can-Retransform-Classes" to "true",
    )
    archiveFileName.set("namespace-guard-agent.jar")
    destinationDirectory.set(layout.buildDirectory.dir("namespace-guard"))
}

val declaredClojureTests = providers.provider { extra["clojureTestNamespaces"] as String }
val clojureTestDir = layout.projectDirectory.dir("src/test/clojure")
val clojureTestTree = fileTree(clojureTestDir) { include("**/*_test.clj") }
val discoveredClojureTests = providers.provider {
    val rootPath = clojureTestDir.asFile
    clojureTestTree
        .files
        .map { source ->
            source.relativeTo(rootPath)
                .invariantSeparatorsPath
                .removeSuffix(".clj")
                .replace('_', '-')
                .replace('/', '.')
        }
        .sorted()
}

val agentJarFile = namespaceGuardAgent.flatMap { it.archiveFile }
val bootstrapJarFile = namespaceGuardBootstrap.flatMap { it.archiveFile }
val asmJarFile = namespaceGuardAsmJar.flatMap { it.archiveFile }

val clojureNamespaceLoad = tasks.register<JavaExec>("clojureNamespaceLoad") {
    group = "verification"
    description = "Loads public Clojure namespaces without reflection warnings or resource creation."
    dependsOn(tasks.named("testClasses"), namespaceGuardAgent, namespaceGuardBootstrap, namespaceGuardAsmJar)
    classpath = clojureSourceSets.named("test").get().runtimeClasspath
    mainClass.set("clojure.main")
    args("-m", "libtmux.internal.test-runner", "load")
    jvmArgs("-Dclojure.main.report=stderr", "-Xshare:off")
    javaLauncher.set(clojureJavaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(clojureJavaVersion))
    })
    val agent = agentJarFile
    val bootstrap = bootstrapJarFile
    val asm = asmJarFile
    val separator = File.pathSeparator
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "-javaagent:${agent.get().asFile}=" +
                    bootstrap.get().asFile + separator +
                    asm.get().asFile,
            )
        },
    )
}

val clojureNamespaceGuardTest = tasks.register<JavaExec>("clojureNamespaceGuardTest") {
    group = "verification"
    description = "Proves namespace loading rejects executor, process and socket creation."
    dependsOn(tasks.named("testClasses"), namespaceGuardAgent, namespaceGuardBootstrap, namespaceGuardAsmJar)
    classpath = clojureSourceSets.named("test").get().runtimeClasspath
    mainClass.set("clojure.main")
    args("-m", "libtmux.internal.test-runner", "guard-probes")
    jvmArgs("-Xshare:off")
    javaLauncher.set(clojureJavaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(clojureJavaVersion))
    })
    val agent = agentJarFile
    val bootstrap = bootstrapJarFile
    val asm = asmJarFile
    val separator = File.pathSeparator
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "-javaagent:${agent.get().asFile}=" +
                    bootstrap.get().asFile + separator +
                    asm.get().asFile,
            )
        },
    )
}

val clojureTest = tasks.register<JavaExec>("clojureTest") {
    group = "verification"
    description = "Runs the module's native Clojure unit tests."
    dependsOn(tasks.named("testClasses"))
    classpath = clojureSourceSets.named("test").get().runtimeClasspath
    mainClass.set("clojure.main")
    args("-m", "libtmux.internal.test-runner", "test")
    jvmArgs("-Dclojure.main.report=stderr")
    javaLauncher.set(clojureJavaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(clojureJavaVersion))
    })
    val namespaces = declaredClojureTests
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf("-Dlibtmux.clojure.test-namespaces=${namespaces.get()}")
        },
    )
}

val clojureTestInventory = tasks.register("clojureTestInventory") {
    group = "verification"
    description = "Fails when a native Clojure test namespace is omitted from the runner."
    inputs.files(clojureTestTree)
    val configured = declaredClojureTests
    val discovered = discoveredClojureTests
    doLast {
        val declared = configured.get().split(',').sorted()
        val found = discovered.get()
        require(declared == found) {
            "configured Clojure tests $declared do not match source tests $found"
        }
    }
}

val prepareClojureTestClasspath = tasks.register("prepareClojureTestClasspath") {
    group = "build setup"
    description = "Writes the reusable native Clojure test classpath."
    dependsOn(tasks.named("testClasses"))
    val destination = layout.buildDirectory.file("clojure/test-classpath.txt")
    val testRuntime = clojureSourceSets.named("test").map { it.runtimeClasspath }
    inputs.files(testRuntime)
    outputs.file(destination)
    doLast {
        destination.get().asFile.apply {
            parentFile.mkdirs()
            writeText(testRuntime.get().asPath + "\n")
        }
    }
}

val clojureApiReference = rootProject.layout.projectDirectory.file(
    "docs/guide/${project.name.removePrefix("libtmux-")}-api.md",
)
val checkClojureApiReference = tasks.register<JavaExec>("checkClojureApiReference") {
    group = "verification"
    description = "Checks the native Clojure reference against public var metadata."
    inputs.file(clojureApiReference)
}
val updateClojureApiReference = tasks.register<JavaExec>("updateClojureApiReference") {
    group = "documentation"
    description = "Regenerates the native Clojure API reference from public var metadata."
    outputs.file(clojureApiReference)
}
checkClojureApiReference.configure { mustRunAfter(updateClojureApiReference) }
val nativeApiDirectory = layout.buildDirectory.dir("docs/clojure")
val clojureApiSite = tasks.register<JavaExec>("clojureApiSite") {
    group = "documentation"
    description = "Generates native Clojure HTML and its offline source browser."
    outputs.dir(nativeApiDirectory)
    val outDir = nativeApiDirectory
    doFirst { outDir.get().asFile.deleteRecursively() }
}
val runnerScript = rootProject.layout.projectDirectory.file("gradle/clojure-runner/libtmux/internal/api_reference.clj")
val clojureModuleName = project.name
listOf(checkClojureApiReference to "check", updateClojureApiReference to "write",
    clojureApiSite to "html").forEach { (task, mode) ->
    task.configure {
        dependsOn(tasks.named("testClasses"))
        classpath = clojureSourceSets.named("test").get().runtimeClasspath
        mainClass.set("clojure.main")
        args("-m", "libtmux.internal.api-reference", mode,
            if (mode == "html") nativeApiDirectory.get().asFile.path else clojureApiReference.asFile.path)
        systemProperty("libtmux.clojure.reference.module", clojureModuleName)
        jvmArgs("-XX:+UseSerialGC", "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1")
        javaLauncher.set(clojureJavaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(clojureJavaVersion))
        })
        inputs.dir("src/main/clojure")
        inputs.property("documentedNamespaces", providers.provider {
            systemProperties["libtmux.clojure.main-namespaces"]
        })
        inputs.file(runnerScript)
    }
}

repositories {
    exclusiveContent {
        forRepository { maven("https://repo.clojars.org") }
        filter {
            includeGroup("clj-kondo")
            includeGroup("org.replikativ")
            includeGroup("org.babashka")
            includeGroup("babashka")
            includeGroup("borkdude")
            includeGroup("nrepl")
            includeGroup("cheshire")
            includeGroup("tigris")
        }
    }
}

val clojureLintConfig = configurations.create("clojureLint") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
dependencies { add(clojureLintConfig.name, clojureLibraries.findLibrary("clj-kondo").orElseThrow()) }
val clojureLint = tasks.register<JavaExec>("clojureLint") {
    group = "verification"
    description = "Runs clj-kondo over the module's Clojure main and test sources."
    classpath = clojureLintConfig
    mainClass.set("clojure.main")
    workingDir = rootProject.projectDir
    val moduleDirs = listOf("src/main/clojure", "src/test/clojure")
        .map { layout.projectDirectory.dir(it).asFile }
        .filter { it.exists() }
    args(buildList {
        add("-m")
        add("clj-kondo.main")
        add("--lint")
        addAll(moduleDirs.map { it.relativeTo(rootProject.projectDir).invariantSeparatorsPath })
        add("--fail-level")
        add("warning")
    })
    inputs.files(fileTree("src/main/clojure"), fileTree("src/test/clojure"))
    val kondoConfig = rootProject.file(".clj-kondo/config.edn")
    if (kondoConfig.exists()) {
        inputs.file(kondoConfig)
    }
    javaLauncher.set(clojureJavaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(clojureJavaVersion))
    })
}

val clojureApiJar = tasks.register<Jar>("clojureApiJar") {
    group = "documentation"
    description = "Packages the native reference as the Maven javadoc classifier."
    archiveClassifier.set("javadoc")
    from(clojureApiSite)
}
the<PublishingExtension>().publications.withType<MavenPublication>().configureEach { artifact(clojureApiJar) }

tasks.named("check") {
    dependsOn(clojureNamespaceLoad, clojureNamespaceGuardTest, clojureTest, clojureTestInventory,
        checkClojureApiReference, clojureApiJar, clojureLint)
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    dirPermissions { unix("755") }
    filePermissions { unix("644") }
}
