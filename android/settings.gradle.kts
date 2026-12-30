pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "Echo-system"
include(":app")
include(":maps")
project(":maps").projectDir = file("../maps/android")
