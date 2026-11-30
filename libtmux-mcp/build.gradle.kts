plugins {
    id("libtmux.published-library")
    id("libtmux.tmux-matrix")
    application
}

// The classes the rejection lanes of the tmux matrix run in this module.
extra["libtmuxRejectionTests"] = listOf("io.github.libtmux.mcp.OldDaemonToolCallTest")

// An MCP client launches this as a subprocess and speaks JSON-RPC over its standard streams, so it
// needs a real launcher rather than a library jar. installDist writes one with its own lib
// directory; no stdout but the protocol may reach the client.
application {
    mainClass = "io.github.libtmux.mcp.Main"
    applicationName = "libtmux-mcp"
}

// What the launcher runs with and the library does not publish. The SDK logs through SLF4J, and a
// launcher speaking a protocol on stdout should not greet its client with provider warnings on
// stderr; an application embedding this module picks its own provider and must not inherit one.
val launcherRuntime = configurations.register("launcherRuntime")

configurations.runtimeClasspath { extendsFrom(launcherRuntime.get()) }

dependencies {
    api(project(":libtmux"))

    // On this module's own signature: serving() takes a transport provider and every entry point
    // returns the SDK's server, so compiling against this module means compiling against the SDK.
    api(libs.mcp.core)
    // Callers implement the SDK transport with Reactor's Mono, which the server wrappers also use.
    api(libs.reactor.core)

    implementation(libs.mcp.json.jackson2)
    implementation(libs.jackson.databind)
    implementation(libs.re2j)

    add(launcherRuntime.name, libs.slf4j.nop)

    // Let javac resolve the JSR-305 annotations on Reactor's Nullable class.
    compileOnly(libs.jsr305)
    testCompileOnly(libs.jsr305)

    testImplementation(project(":libtmux-junit5"))
}

tasks.jar {
    manifest { attributes("Automatic-Module-Name" to "io.github.libtmux.mcp", "Main-Class" to application.mainClass) }
}

// The documented-commands test reads the repository's reader-facing Markdown. Without the files as
// inputs, editing a README leaves the test task up to date and the check silently stops happening.
tasks.withType<Test>().configureEach {
    val documents =
        rootProject.fileTree(rootProject.projectDir) {
            include("README.md", "*/README.md", "docs/guide/**/*.md")
            exclude("**/build/**")
        }
    inputs.files(documents).withPropertyName("documentation").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("libtmux.docs.root", rootProject.projectDir.path)
}
