// An Ox Flow and scoped helpers over a subscription or live view for direct-style
// structured concurrency on virtual threads.
plugins { id("libtmux.published-scala-library") }

mavenPublishing { pom { description = "An Ox Flow and live view over libtmux's direct-style facade." } }

dependencies {
    api(project(":libtmux-scala"))
    api(libs.ox.core)
    testImplementation(project(path = ":libtmux-scala", configuration = "testSupport"))
}
