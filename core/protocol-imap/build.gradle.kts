plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:network"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.okio)
    implementation(libs.mime4j.core)
    implementation(libs.mime4j.dom)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
