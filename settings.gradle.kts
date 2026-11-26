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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // sherpa-onnx Android AAR（含 JNI + libonnxruntime.so），仅这些 group 走 JitPack，避免拖慢其它依赖解析。
        // v1.13.0 group 是 com.github.k2-fsa（ORT 1.24.3，与 onnxruntime-android 对齐）；
        // v2.x group 是 com.github.k2-fsa.sherpa-onnx（ORT 1.28.2）。
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.k2-fsa.sherpa-onnx")
                includeGroup("com.github.k2-fsa")
            }
        }
    }
}

rootProject.name = "MeaPet"
include(":app")
