// The version the root build staged. Required, so a consumer that resolved some other release cannot
// pass for this one. The BOM picks every libtmux version, as the README's install block says to.
val libtmuxVersion = providers.gradleProperty("libtmuxVersion").get()

subprojects {
    apply(plugin = "scala")
    apply(plugin = "application")
    // A build of its own, so the quarantine is applied by path rather than as a plugin.
    apply(from = rootProject.file("../../build-logic/conventions/src/main/kotlin/libtmux.tmux-quarantine.gradle.kts"))
    @Suppress("UNCHECKED_CAST")
    val quarantineTmux = extra["quarantineTmux"] as (TaskProvider<JavaExec>) -> Unit
    quarantineTmux(tasks.named<JavaExec>("run"))

    extensions.configure<JavaPluginExtension> { toolchain { languageVersion = JavaLanguageVersion.of(25) } }

    dependencies { "implementation"(platform("io.github.libtmux:libtmux-bom:$libtmuxVersion")) }

    tasks.withType<ScalaCompile>().configureEach {
        scalaCompileOptions.additionalParameters = listOf(
            "-release:25",
            "-deprecation",
            "-feature",
            "-Werror",
            "-language:strictEquality",
            "-Wunused:all",
            "-Wsafe-init",
            "-Yexplicit-nulls",
        )
    }
}

project(":core") {
    dependencies { "implementation"("io.github.libtmux:libtmux-scala_3") }
    extensions.configure<JavaApplication> { mainClass = "io.github.libtmux.consumer.CoreConsumer" }
}

project(":cats") {
    dependencies {
        "implementation"("io.github.libtmux:libtmux-scala-cats_3")
        "implementation"("io.github.libtmux:libtmux-scala-ox_3")
    }
    extensions.configure<JavaApplication> { mainClass = "io.github.libtmux.consumer.CatsConsumer" }
}
