import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.maven.publish)
}

android {
    namespace = "io.github.nightstars1.hookbridge.activity"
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
    testImplementation(libs.junit)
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
        artifactId = "hookbridge-activity",
        version = project.version.toString(),
    )

    pom {
        name.set("hookbridge-activity")
        description.set("Launch module Activities inside a hooked host process without declaring them in the host manifest")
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
