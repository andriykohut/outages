plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.graalvm.native)
    application
}

kotlin {
    jvmToolchain(25)
}

application {
    mainClass = "party.orlyk.outages.server.MainKt"
}

ktlint {
    version = libs.versions.ktlint.asProvider()
}

dependencies {
    implementation(project(":core"))
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.encoding)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.sqlite.jdbc)
    implementation(libs.slf4j.api)
    runtimeOnly(libs.slf4j.simple)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

graalvmNative {
    binaries.named("main") {
        imageName = "outages-server"
        buildArgs(
            "-R:MaxHeapSize=64m",
            // The default x86-64-v3 target needs AVX2; the server is I/O-bound and must start on any x86-64 host.
            "-march=compatibility",
            // Links zlib into the binary; the distroless base image has glibc but no libz.
            "--static-nolibc",
            // sqlite-jdbc loads its JNI library; without this the JDK warns about a restricted method on every start.
            "--enable-native-access=ALL-UNNAMED",
            // sqlite-jdbc writes libsqlitejdbc.so next to the binary instead of embedding it and unpacking it to
            // /tmp on every start.
            "-Dorg.sqlite.lib.exportPath=${layout.buildDirectory.dir("native/nativeCompile").get().asFile}",
        )
    }
    metadataRepository {
        enabled = true
    }
}
