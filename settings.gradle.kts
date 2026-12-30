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
include(":extensions:youtube-donghua")
include(":extensions:rss-video-feed")
include(":extensions:jellyfin-emby")
include(":extensions:plex-donghua")
include(":extensions:webdav-nas")
include(":extensions:internet-archive")
include(":extensions:peertube-animation")
include(":extensions:m3u-playlist")
include(":extensions:lucifer-donghua")
include(":extensions:donghuastream")
include(":extensions:mydonghua")
include(":extensions:anime4i")
include(":extensions:donghuakai")
include(":extensions:misterdonghua")
