plugins {
    id("org.jetbrains.intellij") version "1.17.2"
    kotlin("jvm") version "1.9.23"
}

repositories {
    mavenCentral()
}

intellij {
    version.set("2024.2")
    type.set("IU")                      // IU = IntelliJ Ultimate
    plugins.set(listOf("JavaScript"))   // enables JS/TS PSI
}

dependencies {
    implementation(kotlin("stdlib"))
}

tasks {
    patchPluginXml {
        sinceBuild.set("242")   // for 2024.2
        untilBuild.set("")      // empty = no upper bound
    }
}