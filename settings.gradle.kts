pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "phone-mcp"

// Pure Kotlin/JVM MCP protocol engine + HTTP transport (no Android dependencies).
include(":mcp-core")

// One Android library module per phone app integration ("connector").
include(":connectors:messages")

// The Android application: UI, foreground server service, connector registry.
include(":app")
