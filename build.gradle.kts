plugins {
    kotlin("jvm") version "2.3.21"
    id("com.gradleup.shadow") version "9.6.1"
}

group = "red.man10"
version = property("pluginVersion") as String

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://jitpack.io")
    maven("https://maven.enginehub.org/repo/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1") { isTransitive = false }
    // 使うクラスのあるものだけを並べる。まとめて入れると、古いサーバーの API などが混ざる。
    for (module in listOf("worldguard:worldguard-core:7.0.14", "worldedit:worldedit-core:7.3.9", "worldedit:worldedit-bukkit:7.3.9")) {
        compileOnly("com.sk89q.$module") { isTransitive = false }
    }

    // MySQL のドライバーは同梱しない。サーバーに入っているものが読み込まれるため。
    implementation("com.zaxxer:HikariCP:7.1.0") {
        // SLF4J はサーバーが用意している。jar にもう 1 つ入れると、そちらのログはどこにも出なくなる。
        exclude(group = "org.slf4j")
    }

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // サーバーを動かさずに、Bukkit のクラスを使うためのもの。Paper の API も、これと一緒に入る。
    testImplementation("org.mockbukkit.mockbukkit:mockbukkit-v1.21:4.72.8")
    testImplementation("com.github.MilkBowl:VaultAPI:1.7.1") { isTransitive = false }
    // サーバーに入っているものと同じ版。
    testRuntimeOnly("com.mysql:mysql-connector-j:9.2.0")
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

    test {
        useJUnitPlatform()
        // 本物の MySQL を使うテストの接続先（ユーザー:パスワード@ホスト:ポート/データベース）。なければ、そのテストは飛ばす。
        // データベースの中身は消えるので、使い捨てのものを渡す。
        inputs.property("mysql", providers.environmentVariable("MAN10VEHICLE_TEST_MYSQL").orElse(""))
        testLogging {
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    jar {
        archiveClassifier.set("unshaded")
    }

    shadowJar {
        archiveClassifier.set("")
        // 下の transformer には、重複したエントリーを最初の 1 つだけでなく、すべて見せる必要がある。
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        mergeServiceFiles()
    }

    build {
        dependsOn(shadowJar)
    }

    // 同梱の車種（見本の車）を描くサンプルのリソースパックを、サーバーから配れるように zip にする。
    register<Zip>("samplePack") {
        from("resourcepack/sample")
        archiveFileName.set("Man10Vehicle-sample-pack.zip")
        destinationDirectory.set(layout.buildDirectory.dir("resourcepack"))
    }

    // 車モデルを作る人に渡す、見本の車 1 台だけのリソースパック。作り方の説明も一緒に入れる。
    register<Zip>("sampleCarPack") {
        from("resourcepack/sample")
        // Blockbench のテンプレートとプラグイン。
        from("resourcepack/blockbench") { into("blockbench") }
        from("docs") {
            include("車モデルの作り方.md", "車をテンプレートから作る.md", "images/sample-car.jpg", "images/template.jpg", "images/pose.jpg")
            // zip の中の日本語のファイル名は、展開するソフトによって文字化けする。
            rename("車モデルの作り方.md", "README.md")
            rename("車をテンプレートから作る.md", "TEMPLATE.md")
        }
        archiveFileName.set("Man10Vehicle-sample-car-pack.zip")
        destinationDirectory.set(layout.buildDirectory.dir("resourcepack"))
    }
}
