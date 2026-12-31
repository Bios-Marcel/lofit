// Security floors for transitive plugin dependencies. Let newer plugin versions raise them.
buildscript {
    dependencies {
        constraints {
            classpath("com.google.guava:guava:33.7.2-jre")
            classpath("org.apache.commons:commons-lang3:3.18.0")
            classpath("org.bitbucket.b_c:jose4j:0.9.6")
            classpath("org.bouncycastle:bcpkix-jdk18on:1.87")
            classpath("org.jdom:jdom2:2.0.6.1")
            classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    id("com.diffplug.spotless") version "8.10.4"
}

val ktfmtVersion = providers.gradleProperty("ktfmtVersion").get()

spotless {
    kotlin {
        target("app/src/**/*.kt")
        ktfmt(ktfmtVersion).kotlinlangStyle()
    }
    kotlinGradle {
        target("*.gradle.kts", "app/*.gradle.kts")
        ktfmt(ktfmtVersion).kotlinlangStyle()
    }
}

val ktfmtCli = configurations.create("ktfmtCli")

dependencies {
    add(ktfmtCli.name, "com.facebook:ktfmt:$ktfmtVersion:with-dependencies")
}

tasks.register<Sync>("prepareKtfmtCli") {
    from(ktfmtCli)
    into(layout.buildDirectory.dir("formatter/$ktfmtVersion"))
}
