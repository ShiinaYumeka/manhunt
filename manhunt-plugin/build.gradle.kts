plugins {
    id("com.gradleup.shadow")
    id("xyz.jpenilla.run-paper")
}

dependencies {
    "implementation"(project(":manhunt-core"))
    "implementation"(project(":manhunt-items"))
    "implementation"(project(":manhunt-runner"))
    "implementation"(project(":manhunt-hunter"))
    "implementation"(project(":manhunt-progress"))
    "implementation"(project(":manhunt-world"))
    "implementation"(project(":manhunt-lobby"))
    "implementation"(project(":manhunt-match"))
}

tasks.named<Jar>("jar") {
    enabled = false
}

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    archiveClassifier.set("")
    mergeServiceFiles()
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
}

tasks.named("build") {
    dependsOn("shadowJar")
}

tasks.named<xyz.jpenilla.runpaper.task.RunServer>("runServer") {
    minecraftVersion("1.21.11")
    jvmArgs("-Xms2G", "-Xmx2G", "-Dcom.mojang.eula.agree=true")
}

tasks.named<ProcessResources>("processResources") {
    val props = mapOf("version" to version)
    filesMatching("paper-plugin.yml") {
        expand(props)
    }
}
