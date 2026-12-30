plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}

application { mainClass.set("linksorter.eval.MainKt") }

tasks.named<JavaExec>("run") { workingDir = rootDir }
