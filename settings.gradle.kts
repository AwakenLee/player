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

gradle.extra.set("androidxMediaModulePrefix", "media3-")
gradle.extra.set(
    "androidxMediaSettingsDir",
    file("third_party/media3").canonicalPath
)

rootProject.name = "player"
include(":app")

include(":media3-lib-common")
project(":media3-lib-common").projectDir = file("third_party/media3/libraries/common")

include(":media3-lib-container")
project(":media3-lib-container").projectDir = file("third_party/media3/libraries/container")

include(":media3-lib-database")
project(":media3-lib-database").projectDir = file("third_party/media3/libraries/database")

include(":media3-lib-datasource")
project(":media3-lib-datasource").projectDir = file("third_party/media3/libraries/datasource")

include(":media3-lib-decoder")
project(":media3-lib-decoder").projectDir = file("third_party/media3/libraries/decoder")

include(":media3-lib-extractor")
project(":media3-lib-extractor").projectDir = file("third_party/media3/libraries/extractor")

include(":media3-lib-exoplayer")
project(":media3-lib-exoplayer").projectDir = file("third_party/media3/libraries/exoplayer")

include(":media3-lib-exoplayer-dash")
project(":media3-lib-exoplayer-dash").projectDir = file("third_party/media3/libraries/exoplayer_dash")

include(":media3-lib-exoplayer-hls")
project(":media3-lib-exoplayer-hls").projectDir = file("third_party/media3/libraries/exoplayer_hls")

include(":media3-lib-effect")
project(":media3-lib-effect").projectDir = file("third_party/media3/libraries/effect")

include(":media3-lib-inspector")
project(":media3-lib-inspector").projectDir = file("third_party/media3/libraries/inspector")

include(":media3-lib-muxer")
project(":media3-lib-muxer").projectDir = file("third_party/media3/libraries/muxer")

include(":media3-lib-transformer")
project(":media3-lib-transformer").projectDir = file("third_party/media3/libraries/transformer")

include(":media3-test-data")
project(":media3-test-data").projectDir = file("third_party/media3/libraries/test_data")

include(":media3-test-utils")
project(":media3-test-utils").projectDir = file("third_party/media3/libraries/test_utils")

include(":media3-test-utils-robolectric")
project(":media3-test-utils-robolectric").projectDir = file("third_party/media3/libraries/test_utils_robolectric")

include(":media3-lib-ui")
project(":media3-lib-ui").projectDir = file("third_party/media3/libraries/ui")
 
