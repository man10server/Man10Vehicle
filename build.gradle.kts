plugins {
    kotlin("jvm") version "2.3.21"
    id("com.gradleup.shadow") version "9.6.1"
}

group = "red.man10"
version = property("pluginVersion") as String

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")

    // The MySQL driver itself is not bundled: the server ships one, and that is the one that gets loaded.
    implementation("com.zaxxer:HikariCP:7.1.0") {
        // The server already provides SLF4J; a second copy in the jar would log nowhere.
        exclude(group = "org.slf4j")
    }
}

kotlin {
    jvmToolchain(21)
}

tasks {
    processResources {
        val props = mapOf("version" to project.version.toString())
        inputs.properties(props)
        filesMatching("paper-plugin.yml") {
            expand(props)
        }
    }

    jar {
        archiveClassifier.set("unshaded")
    }

    shadowJar {
        archiveClassifier.set("")
        // Transformers below must see every duplicate entry, not just the first one.
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        mergeServiceFiles()
    }

    build {
        dependsOn(shadowJar)
    }
}
