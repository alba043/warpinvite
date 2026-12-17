plugins {
    java
}

group = "dev.warpinvite"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/") {
        content { includeGroup("io.papermc.paper"); includeGroup("net.md-5"); includeGroup("com.mojang") }
    }
}

dependencies {
    val paper = "io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT"
    compileOnly(paper)
    testImplementation(paper)
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.test {
    useJUnitPlatform()
}
