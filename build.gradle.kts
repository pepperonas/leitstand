// Top-level build file.
// AGP 9 compiles Kotlin itself (built-in Kotlin) — there is no org.jetbrains.kotlin.android plugin.
// termlib 0.4.0 needs compileSdk 37 and Kotlin 2.4.21 metadata, hence this toolchain (docs/entscheidungen.md).
plugins {
    id("com.android.application") version "9.1.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("com.google.devtools.ksp") version "2.3.15" apply false
}
