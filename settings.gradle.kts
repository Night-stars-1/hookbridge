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

// 独立构建时使用子模块里的 AndroidVMTools；作为其他项目的子项目引入时本文件不生效，由宿主项目提供依赖。
includeBuild("AndroidVMTools") {
    dependencySubstitution {
        substitute(module("io.github.vova7878:AndroidVMTools")).using(project(":"))
    }
}
