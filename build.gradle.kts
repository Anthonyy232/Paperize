plugins {
    alias(libs.plugins.spotless)
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.kotlinCompose) apply false
    alias(libs.plugins.hiltAndroid) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotlinSerialization) apply false
}

spotless {
    kotlin {
        target("**/src/**/*.kt", "**/*.gradle.kts")
        targetExclude("**/build/**", "**/.gradle/**")
        ktfmt("0.64").kotlinlangStyle().configure {
            it.setMaxWidth(120)
        }
    }
}
