plugins {
    id("com.android.application") version "9.2.1"
}

val arm64Library = layout.buildDirectory.dir("generated/rustJniLibs")
val buildRust by tasks.registering(Exec::class) {
    val os = System.getProperty("os.name").lowercase()
    val windows = os.startsWith("windows")
    val host = when {
        windows -> "windows-x86_64"
        os.startsWith("linux") -> "linux-x86_64"
        else -> "darwin-x86_64"
    }
    val sdk = providers.environmentVariable("ANDROID_HOME")
    val ndk = providers.environmentVariable("ANDROID_NDK_HOME")
        .orElse(sdk.map { "$it/ndk/27.2.12479018" })
    val manifest = rootProject.file("native/Cargo.toml")
    val targetDir = layout.buildDirectory.dir("rustTarget").get().asFile
    val output = arm64Library.get().file("arm64-v8a/libloot_finder.so").asFile
    inputs.files(fileTree(rootProject.file("native")) { exclude("target/**") })
    inputs.property("ndkPath", ndk.orElse(""))
    outputs.file(output)
    workingDir(manifest.parentFile)
    commandLine("cargo", "build", "--locked", "--release", "--target", "aarch64-linux-android")
    environment("CARGO_TARGET_DIR", targetDir.absolutePath)
    doFirst {
        val ndkRoot = ndk.orNull ?: error("Set ANDROID_NDK_HOME or ANDROID_HOME before building.")
        val bin = file("$ndkRoot/toolchains/llvm/prebuilt/$host/bin")
        val clang = bin.resolve(if (windows) "clang.exe" else "clang")
        check(clang.isFile) { "Android NDK clang not found at $clang" }
        environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", clang.absolutePath)
        environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS", "-Clink-arg=--target=aarch64-linux-android26 -Clink-arg=-Wl,-z,max-page-size=16384")
    }
    doLast {
        targetDir.resolve("aarch64-linux-android/release/libloot_finder.so").copyTo(output, overwrite = true)
    }
}

android {
    namespace = "io.github.lootfinder"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "io.github.lootfinder"
        minSdk = 28
        targetSdk = 36
        versionCode = 26
        versionName = "0.6.11"
        ndk { abiFilters.add("arm64-v8a") }
    }
    sourceSets.getByName("main").jniLibs.directories.add(arm64Library.get().asFile.absolutePath)
    val releaseStore = providers.environmentVariable("LOOT_RELEASE_STORE_FILE")
    val releasePassword = providers.environmentVariable("LOOT_RELEASE_STORE_PASSWORD")
    if (releaseStore.isPresent && releasePassword.isPresent) {
        signingConfigs.create("distribution") {
            storeFile = file(releaseStore.get())
            storePassword = releasePassword.get()
            keyAlias = providers.environmentVariable("LOOT_RELEASE_KEY_ALIAS").orElse("lootfinder").get()
            keyPassword = providers.environmentVariable("LOOT_RELEASE_KEY_PASSWORD").orElse(releasePassword).get()
        }
    }
    buildTypes.getByName("release") {
        isDebuggable = false
        // Keep the existing JNI/ML Kit behavior for the first distribution build.
        isMinifyEnabled = false
        signingConfig = signingConfigs.findByName("distribution")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.named("preBuild").configure { dependsOn(buildRust) }
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
    doFirst {
        check(providers.environmentVariable("LOOT_RELEASE_STORE_FILE").isPresent &&
            providers.environmentVariable("LOOT_RELEASE_STORE_PASSWORD").isPresent) {
            "Set LOOT_RELEASE_STORE_FILE and LOOT_RELEASE_STORE_PASSWORD to sign the release; see android/RELEASE.md"
        }
    }
}

dependencies {
    implementation("com.google.firebase:firebase-messaging:25.0.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
