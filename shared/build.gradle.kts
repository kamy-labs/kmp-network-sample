import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

// Writes the QA server address and key from local.properties into a Kotlin file under build/,
// so they are never committed.
val generateQaConfig = tasks.register("generateQaConfig") {
    val propertiesFile = rootProject.layout.projectDirectory.file("local.properties")
    val properties = Properties().apply {
        providers.fileContents(propertiesFile).asText.orNull?.let { load(it.reader()) }
    }
    val baseUrl = properties.getProperty("qa.baseUrl", "")
    val key = properties.getProperty("qa.key", "")
    val outputDir = layout.buildDirectory.dir("generated/qaConfig")
    inputs.property("baseUrl", baseUrl)
    inputs.property("key", key)
    outputs.dir(outputDir)
    doLast {
        outputDir.get().file("QaConfig.kt").asFile.writeText(
            """
            package com.tk.network.sample

            internal object QaConfig {
                const val BASE_URL = "$baseUrl"
                const val KEY = "$key"
            }
            """.trimIndent() + "\n",
        )
    }
}

kotlin {
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }
    android {
        namespace = "com.tk.network.sample.shared"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        androidResources {
            enable = true
        }
        withHostTest {
            isIncludeAndroidResources = true
        }
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }
    sourceSets {
        androidMain.dependencies {
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.compose.uiTooling)
        }
        commonMain {
            kotlin.srcDir(generateQaConfig)
        }
        commonMain.dependencies {
            implementation("com.tk.network:network")
            implementation("com.tk.auth:auth")
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.androidx.testRunner)
        }
    }
}

dependencies {
    androidRuntimeClasspath(libs.compose.uiTooling)
}
