import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.maven.publish)
}

android {
    namespace = "io.github.nightstars1.hookbridge"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidvmtools)
    // 由 LSPosed 在运行时提供；Zygisk 路径从不加载这些类。
    compileOnly(libs.libxposed.api)
    // 仅 KavaRefHooks.kt 的便捷扩展使用；不用 KavaRef 的项目不受影响。
    compileOnly(libs.kavaref.core)
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
    configure(
        AndroidSingleVariantLibrary(
            javadocJar = JavadocJar.Empty(),
            sourcesJar = SourcesJar.Sources(),
            variant = "release",
        )
    )

    coordinates(
        groupId = "io.github.night-stars-1",
        artifactId = "hookbridge",
        version = project.version.toString(),
    )

    pom {
        name.set("hookbridge")
        description.set("Shared hook API for Zygisk (AndroidVMTools) and LSPosed (libxposed API 101/102)")
        inceptionYear.set("2026")
        url.set("https://github.com/Night-stars-1/hookbridge")

        licenses {
            license {
                name.set("MIT")
                url.set("https://opensource.org/license/mit")
                distribution.set("repository")
            }
        }

        developers {
            developer {
                id.set("Night-stars-1")
                url.set("https://github.com/Night-stars-1")
            }
        }

        scm {
            url.set("https://github.com/Night-stars-1/hookbridge")
            connection.set("scm:git:git://github.com/Night-stars-1/hookbridge.git")
            developerConnection.set("scm:git:ssh://git@github.com/Night-stars-1/hookbridge.git")
        }
    }
}
