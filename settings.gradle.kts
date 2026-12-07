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

rootProject.name = "hookbridge"
include(":activity")

// 独立构建时使用子模块里的 AndroidVMTools（未发布的改动也能立即生效）；
// 作为其他项目的子项目引入时本文件不生效，由宿主项目提供依赖。
includeBuild("AndroidVMTools") {
    dependencySubstitution {
        substitute(module("io.github.night-stars-1:androidvmtools")).using(project(":"))
    }
}
