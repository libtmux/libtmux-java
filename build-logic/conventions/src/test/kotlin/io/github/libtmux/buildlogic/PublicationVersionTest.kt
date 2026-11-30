package io.github.libtmux.buildlogic

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertContains
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PublicationVersionTest {

    @Test
    fun `publication requires a version and honors a command line override`(@TempDir project: Path) {
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name = 'version-probe'")
        Files.writeString(project.resolve("build.gradle"), "plugins { id 'java-library'; id 'libtmux.publication' }")
        val runner =
            GradleRunner.create()
                .withProjectDir(project.toFile())
                .withPluginClasspath()
                .withEnvironment(System.getenv() - "ORG_GRADLE_PROJECT_libtmuxVersion")
        val task = "generatePomFileForMavenPublication"
        val args = listOf(task, "--max-workers=1")
        val pom = project.resolve("build/publications/maven/pom-default.xml")

        assertContains(runner.withArguments(args).buildAndFail().output, "libtmuxVersion")

        Files.writeString(project.resolve("gradle.properties"), "libtmuxVersion=0.1.3-SNAPSHOT\n")
        runner.withArguments(args).build()
        assertContains(Files.readString(pom), "<version>0.1.3-SNAPSHOT</version>")

        runner.withArguments(args + "-PlibtmuxVersion=0.1.3").build()
        assertContains(Files.readString(pom), "<version>0.1.3</version>")
    }
}
