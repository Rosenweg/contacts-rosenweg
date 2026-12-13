plugins {
    alias(libs.plugins.android).apply(false)
    alias(libs.plugins.kotlinAndroid).apply(false)
    alias(libs.plugins.ksp).apply(false)
    // Kotlin-Version aus libs.versions.toml (sonst nimmt AGP 9 sein eingebautes, aelteres Kotlin)
    alias(libs.plugins.kotlinAndroid).apply(false)
    alias(libs.plugins.detekt).apply(false)
}
