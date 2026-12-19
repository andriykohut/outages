pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "outages"

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":core", ":server")

// The server image has no Android SDK and its build context drops the Android modules, so it builds with
// -Poutages.serverOnly=true.
if (providers.gradleProperty("outages.serverOnly").orNull != "true") {
    include(":app", ":baselineprofile")
}
