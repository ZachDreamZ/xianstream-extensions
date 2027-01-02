pluginManagement {
    repositories {
        google()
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

rootProject.name = "xianstream-extensions"

include(":lib:source-api-stub")
include(":lib:extension-common")
include(":extensions:lucifer-donghua")
include(":extensions:donghuastream")
include(":extensions:mydonghua")
include(":extensions:anime4i")
include(":extensions:animekhor")
include(":extensions:naruldonghua")
include(":extensions:animexin")
include(":extensions:donghuafans")
include(":extensions:donghuakai")
include(":extensions:misterdonghua")
