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

    implementation("com.zaxxer:HikariCP:7.1.0") {
        // The server already provides SLF4J; a second copy in the jar would log nowhere.
        exclude(group = "org.slf4j")
    }
    implementation("com.mysql:mysql-connector-j:26.7.0") {
        // Only the X DevAPI needs protobuf, which this plugin does not use.
        exclude(group = "com.google.protobuf")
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
