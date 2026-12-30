plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlinx.kover") // coverage report only; nothing ships in the app
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation("org.jsoup:jsoup:1.18.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }
