/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
@file:Suppress("UnstableApiUsage")

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    id("com.osfans.trime.app-convention")
    id("com.osfans.trime.native-app-convention")
    id("com.osfans.trime.data-checksums")
    id("com.osfans.trime.native-cache-hash")
    id("com.osfans.trime.opencc-data")
    alias(libs.plugins.aboutlibraries)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.c2cwl.chenime"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.c2cwl.chenime"
        minSdk = 21
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        targetSdk = 37
        versionCode = 20261176
        versionName = "6.5-chen"

        multiDexEnabled = true
        buildConfigField("String", "BUILDER", "\"${project.builder}\"")
        buildConfigField("long", "BUILD_TIMESTAMP", project.buildTimestamp)
        buildConfigField("String", "BUILD_COMMIT_HASH", "\"${project.buildCommitHash}\"")
        buildConfigField("String", "BUILD_GIT_REPO", "\"${project.buildGitRepo}\"")
        buildConfigField("String", "BUILD_VERSION_NAME", "\"${project.buildVersionName}\"")
    }

    base {
        // https://www.norio.be/blog/archivesBaseName-removed-from-gradle9.html
        archivesName = "${android.defaultConfig.applicationId}-$buildVersionName"
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
        resValues = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig =
                project.signKeyFile?.let {
                    signingConfigs.create("release") {
                        storeFile = it
                        storePassword = project.signKeyStorePwd
                        keyAlias = project.signKeyAlias
                        keyPassword = project.signKeyPwd
                    }
                }

            resValue("string", "trime_app_name", "@string/app_name_release")
        }
        debug {
            applicationIdSuffix = ".debug"

            resValue("string", "trime_app_name", "@string/app_name_debug")
        }
        all {
            // remove META-INF/version-control-info.textproto
            @Suppress("UnstableApiUsage")
            vcsInfo.include = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes +=
                setOf(
                    "/META-INF/*.version",
                    "/META-INF/*.kotlin_module", // cannot be excluded actually
                    "/META-INF/androidx/**",
                    "/DebugProbesKt.bin",
                    "/kotlin-tooling-metadata.json",
                )
        }
    }
}

aboutLibraries {
    collect {
        configPath.set(file("licenses").takeIf { it.exists() })
        fetchRemoteLicense.set(false)
        fetchRemoteFunding.set(false)
        includePlatform.set(false)
    }
    export {
        excludeFields.set(
            setOf("generated", "developers", "organization", "scm", "funding", "content"),
        )
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    ksp(project(":codegen"))
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.autofill)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)
    implementation(libs.androidx.paging.runtime.ktx)
    implementation(libs.androidx.preference)
    implementation(libs.androidx.recyclerview)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.flexbox)
    implementation(libs.bravh)
    implementation(libs.timber)
    implementation(libs.xxpermissions)
    implementation(libs.kodein.di)
    implementation(libs.kaml)
    implementation(libs.storageaccess)
    implementation(libs.splitties.bitflags)
    implementation(libs.splitties.systemservices)
    implementation(libs.splitties.views.dsl)
    implementation(libs.splitties.views.dsl.constraintlayout)
    implementation(libs.splitties.views.dsl.coordinatorlayout)
    implementation(libs.splitties.views.dsl.recyclerview)
    implementation(libs.splitties.views.recyclerview)
    implementation(libs.aboutlibraries.core)
    implementation(libs.iconics.core)
    implementation(libs.community.material.typeface) {
        artifact { type = "aar" }
    }

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    androidTestImplementation(libs.junit)
    androidTestImplementation("androidx.test:runner:1.7.0")
}

configurations {
    all {
        // remove Baseline Profile Installer or whatever it is...
        exclude(group = "androidx.profileinstaller", module = "profileinstaller")
    }
}

// Official Ismantic/Handwritten Java runtime + on-device NCNN model
android {
    sourceSets.getByName("main").java.srcDir(rootProject.file("third_party/handwritten/runtime/src/main/java"))
    defaultConfig {
        externalNativeBuild {
            cmake {
                val ncnnRoot = rootProject.file("third_party/ncnn-android/ncnn-20261020-android")
                arguments("-DHCCR_NCNN_ROOT=${ncnnRoot.invariantSeparatorsPath}")
            }
        }
    }
}

val handwrittenNcnnVersion = "20261020"
val handwrittenNcnnRoot = rootProject.file("third_party/ncnn-android/ncnn-$handwrittenNcnnVersion-android")
val downloadHandwrittenDeps =
    tasks.register("downloadHandwrittenDeps") {
        outputs.dir(handwrittenNcnnRoot)
        onlyIf { !handwrittenNcnnRoot.resolve("arm64-v8a/lib/cmake/ncnn/ncnnConfig.cmake").exists() }
        doLast {
            val url =
                "https://github.com/Tencent/ncnn/releases/download/$handwrittenNcnnVersion/ncnn-$handwrittenNcnnVersion-android.zip"
            val dest = handwrittenNcnnRoot.parentFile
            dest.mkdirs()
            val zip = dest.resolve("ncnn-$handwrittenNcnnVersion-android.zip")
            ant.invokeMethod(
                "get",
                mapOf("src" to url, "dest" to zip, "skipexisting" to true),
            )
            copy {
                from(zipTree(zip))
                into(dest)
            }
        }
    }

tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }.configureEach {
    dependsOn(downloadHandwrittenDeps)
}

// Keep runtime artifacts out of git and verify the official, pinned Android SDK before use.
val voiceSdkVersion = "2.0.4"
val voiceSdkHash = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
val voiceSdkName = "sherpa-onnx-static-link-onnxruntime-$voiceSdkVersion.aar"
val voiceSdkFile = layout.buildDirectory.file("voice-sdk/$voiceSdkName")
val fetchVoiceSdk = tasks.register("fetchVoiceSdk") {
    inputs.property("sha256", voiceSdkHash)
    outputs.file(voiceSdkFile)
    doLast {
        val sdkFile = voiceSdkFile.get().asFile
        sdkFile.parentFile.mkdirs()
        val temp = sdkFile.resolveSibling("${sdkFile.name}.part")
        try {
            val url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$voiceSdkVersion/$voiceSdkName").toURL()
            val connection = url.openConnection().apply {
                connectTimeout = 20_000
                readTimeout = 60_000
            }
            connection.getInputStream().use { input ->
                temp.outputStream().use { input.copyTo(it) }
            }
            val digest = MessageDigest.getInstance("SHA-256")
            temp.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            check(hash == voiceSdkHash) { "Unexpected sherpa-onnx Android SDK SHA-256: $hash" }
            Files.move(temp.toPath(), sdkFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}

// The SDK API is small. Keep ABI-specific native code in a separately signed
// Android split so normal installations do not carry the recognition runtime.
val voiceSdkApi = layout.buildDirectory.file("voice-sdk/sherpa-onnx-api.jar")
val extractVoiceSdkApi = tasks.register("extractVoiceSdkApi") {
    dependsOn(fetchVoiceSdk)
    inputs.file(voiceSdkFile)
    outputs.file(voiceSdkApi)
    doLast {
        ZipFile(voiceSdkFile.get().asFile).use { aar ->
            aar.getInputStream(aar.getEntry("classes.jar")).use { source ->
                voiceSdkApi.get().asFile.outputStream().use { source.copyTo(it) }
            }
        }
    }
}

dependencies {
    implementation(files(voiceSdkApi).builtBy(extractVoiceSdkApi))
    implementation("org.apache.commons:commons-compress:1.28.0")
}
