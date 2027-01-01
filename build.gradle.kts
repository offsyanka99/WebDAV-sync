// AGP 9 compiles Kotlin itself (built-in Kotlin) and ships KGP 2.2.10.
// These classpaths select a newer KGP and the matching KSP. See
// https://developer.android.com/build/releases/agp-9-0-0-release-notes#android-gradle-plugin-built-in-kotlin
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
        classpath("com.google.devtools.ksp:symbol-processing-gradle-plugin:2.3.16")
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("com.google.dagger.hilt.android") version "2.61" apply false
    id("com.google.devtools.ksp") version "2.3.16" apply false
    id("com.mikepenz.aboutlibraries.plugin.android") version "15.3.0" apply false
}
