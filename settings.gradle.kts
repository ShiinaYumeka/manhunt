pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/public")
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "manhunt"

include(
    ":manhunt-core",
    ":manhunt-items",
    ":manhunt-runner",
    ":manhunt-hunter",
    ":manhunt-progress",
    ":manhunt-world",
    ":manhunt-lobby",
    ":manhunt-match",
    ":manhunt-plugin",
)
