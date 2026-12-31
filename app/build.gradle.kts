import java.util.Properties
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.Adler32
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val nativeSourceDigest = MessageDigest.getInstance("SHA-256").apply {
    update("toolchain:ndk-28.2.13676358;cmake-3.22.1;platform:android-30;abi:arm64-v8a;c++17".toByteArray())
    fileTree("src/main/rust") {
        include(
            "src/**/*.rs",
            "solus-rag-rs/src/**/*.rs",
            "solus-ai-rs/src/**/*.rs",
            "Cargo.toml",
            "solus-rag-rs/Cargo.toml",
            "solus-ai-rs/Cargo.toml",
            "Cargo.lock",
            "vendor/**/*.rs",
            "vendor/**/Cargo.toml"
        )
    }
        .files.sortedBy { it.relativeTo(projectDir).invariantSeparatorsPath }.forEach { source ->
            update(source.relativeTo(projectDir).invariantSeparatorsPath.toByteArray())
            update(source.readBytes())
        }
    fileTree("src/main/cpp") {
        include(
            "**/*.c", "**/*.cpp", "**/*.h", "**/*.hpp",
            "**/*.comp", "**/*.spv", "**/*.glsl", "**/*.vert", "**/*.frag",
            "**/CMakeLists.txt", "**/*.cmake", "**/*.map"
        )
        exclude(
            "third_party/stable-diffusion.cpp/examples/**",
            "third_party/stable-diffusion.cpp/tests/**",
            "third_party/stable-diffusion.cpp/thirdparty/cutlass/**",
            "third_party/stable-diffusion.cpp/thirdparty/libwebp/**",
            "third_party/stable-diffusion.cpp/thirdparty/libwebm/**"
        )
    }.files.sortedBy { it.relativeTo(projectDir).invariantSeparatorsPath }.forEach { source ->
        update(source.relativeTo(projectDir).invariantSeparatorsPath.toByteArray())
        source.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var count = input.read(buffer)
            while (count >= 0) {
                if (count > 0) update(buffer, 0, count)
                count = input.read(buffer)
            }
        }
    }
}.digest().joinToString("") { "%02x".format(it) }
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.isFile) {
        keystorePropertiesFile.inputStream().use(::load)
    }
}
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use(::load)
}
fun resolveLocalOrEnv(propKey: String, envKey: String): String {
    return (localProps.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }).orEmpty()
}
val qnnSdkDir = resolveLocalOrEnv("qnn.sdk.dir", "QNN_SDK_ROOT")
val hexagonSdkDir = resolveLocalOrEnv("hexagon.sdk.dir", "HEXAGON_SDK_ROOT")
val hexagonToolsDir = resolveLocalOrEnv("hexagon.tools.dir", "HEXAGON_TOOLS_ROOT")
val neuropilotSdkDir = resolveLocalOrEnv("neuropilot.sdk.dir", "NEUROPILOT_SDK_ROOT")
val kleidiAiSrcDir = resolveLocalOrEnv("kleidiai.src.dir", "KLEIDIAI_SRC_DIR")
val hasQnnSdk = qnnSdkDir.isNotEmpty() && file(qnnSdkDir).isDirectory
val hasHexagonSdk = hexagonSdkDir.isNotEmpty() && file(hexagonSdkDir).isDirectory
val hasNeuropilotSdk = neuropilotSdkDir.isNotEmpty() && file(neuropilotSdkDir).isDirectory

android {
    namespace = "com.shounak.localmeshai"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.shounak.localmeshai"
        minSdk = 30
        targetSdk = 37
        versionCode = 20
        versionName = "7.26.1"
        buildConfigField("String", "NATIVE_BUILD_ID", "\"$nativeSourceDigest\"")
        buildConfigField("String", "LITERT_RUNTIME_VERSION", "\"${libs.versions.litertLm.get()}\"")
        buildConfigField("boolean", "ALLOW_IN_APP_APK_INSTALL", "true")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("boolean", "NPU_FLAVOR_ENABLED", "true")
        buildConfigField("boolean", "QNN_SDK_CONFIGURED", "${hasQnnSdk || hasHexagonSdk}")
        buildConfigField("boolean", "NEUROPILOT_SDK_CONFIGURED", "$hasNeuropilotSdk")

        val requestedAbis = (providers.gradleProperty("solusAbi").orNull ?: "arm64-v8a")
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("arm64-v8a") }
        ndk {
            abiFilters.clear()
            abiFilters.addAll(requestedAbis)
        }

        externalNativeBuild {
            cmake {
                arguments("-DANDROID_PLATFORM=android-30", "-DANDROID_LD=lld", "-DSOLUS_ENABLE_QNN_NPU=ON", "-DSOLUS_SD_ENABLE_VULKAN=OFF")
                if (kleidiAiSrcDir.isNotEmpty() && file(kleidiAiSrcDir).isDirectory) {
                    arguments("-DSOLUS_KLEIDIAI_SOURCE_DIR=$kleidiAiSrcDir")
                }
                if (hasHexagonSdk) {
                    arguments("-DHEXAGON_SDK_ROOT=$hexagonSdkDir")
                }
                if (hexagonToolsDir.isNotEmpty() && file(hexagonToolsDir).isDirectory) {
                    arguments("-DHEXAGON_TOOLS_ROOT=$hexagonToolsDir")
                }
            }
        }
    }

    val debugKeystoreFile = file("${rootDir}/debug.keystore")
    signingConfigs {
        if (debugKeystoreFile.isFile) {
            create("debugConfig") {
                storeFile = debugKeystoreFile
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        if (keystorePropertiesFile.isFile) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    val isReleaseSmoke = (project.findProperty("solusReleaseSmoke")?.toString()?.toBoolean() == true)
    if (isReleaseSmoke) {
        testBuildType = "release"
    }

    buildTypes {
        debug {
            // Fork-only test build: installs beside the official Solus so existing data is untouched.
            applicationIdSuffix = ".advisor"
            versionNameSuffix = "-advisor"
            if (debugKeystoreFile.isFile) {
                signingConfig = signingConfigs.findByName("debugConfig")
            }
            externalNativeBuild {
                cmake {
                    arguments += "-DCMAKE_BUILD_TYPE=RelWithDebInfo"
                }
            }
        }
        release {
            if (isReleaseSmoke && debugKeystoreFile.isFile) {
                signingConfig = signingConfigs.findByName("debugConfig")
            } else if (keystorePropertiesFile.isFile) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            optimization {
                keepRules {
                    // Haze 1.7.3's consumer rule uses { *; }, which also
                    // matches Object methods. Replace it in proguard-rules.pro.
                    // Version-scoped so future Haze rules are reviewed on upgrade.
                    ignoreFrom("dev.chrisbanes.haze:haze-android:1.7.3")
                }
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("playRelease") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            // Play Store builds rely on Google Play updates and strip REQUEST_INSTALL_PACKAGES via src/playRelease/AndroidManifest.xml.
            buildConfigField("boolean", "ALLOW_IN_APP_APK_INSTALL", "false")
        }
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all { test ->
            val currentMajor = JavaVersion.current().majorVersion.toIntOrNull() ?: 21
            var effectiveMajor = currentMajor
            if (currentMajor < 25) {
                val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
                val javaBin = if (isWindows) "bin/java.exe" else "bin/java"
                val javaHomeDir = providers.environmentVariable("JAVA_HOME").orNull?.let(::File)
                val javaHomeMajor = javaHomeDir?.let { File(it, "release") }
                    ?.takeIf { it.isFile }
                    ?.let { releaseFile ->
                        Regex("""JAVA_VERSION="(\d+)""").find(releaseFile.readText())?.groupValues?.getOrNull(1)?.toIntOrNull()
                    }
                val candidate = javaHomeDir
                    ?.takeIf { (javaHomeMajor ?: 0) >= 25 }
                    ?.let { File(it, javaBin) }
                    ?.takeIf { it.isFile }
                if (candidate != null) {
                    test.executable = candidate.absolutePath
                    effectiveMajor = javaHomeMajor ?: effectiveMajor
                }
            }
            if (effectiveMajor >= 24) {
                test.jvmArgs("--enable-native-access=ALL-UNNAMED")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "org/bouncycastle/pqc/**",
                "META-INF/*.version",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "DebugProbesKt.bin"
            )
        }
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf(
                "**/libc++_shared.so",
                "**/libtensorflowlite_jni.so",
                "**/libtensorflowlite_gpu_jni.so"
            )
            val packagedAbis = (providers.gradleProperty("solusAbi").orNull ?: "arm64-v8a")
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .ifEmpty { listOf("arm64-v8a") }
                .toSet()
            val allExcludedAbis = listOf("arm64-v8a", "x86", "x86_64", "armeabi-v7a", "armeabi", "mips", "mips64")
            excludes += allExcludedAbis
                .filter { it !in packagedAbis }
                .map { "**/$it/**" }
        }
    }
}

abstract class VerifyDexIntegrityTask : DefaultTask() {
    @get:InputDirectory
    abstract val apkFolder: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val dir = apkFolder.get().asFile
        val apkFiles = dir.listFiles { file -> file.isFile && file.name.endsWith(".apk") }
            ?: emptyArray()
        if (apkFiles.isEmpty()) {
            throw GradleException("verifyDebugApkDexIntegrity: No APK files found in directory: ${dir.absolutePath}")
        }
        for (apkFile in apkFiles) {
            verifyApk(apkFile)
        }
    }

    private fun verifyApk(apkFile: File) {
        ZipFile(apkFile).use { zip ->
            val dexEntries = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.startsWith("classes") && it.name.endsWith(".dex") }
                .toList()
            if (dexEntries.isEmpty()) {
                throw GradleException("verifyDebugApkDexIntegrity: No classes*.dex entries found in APK '${apkFile.name}'")
            }
            for (entry in dexEntries) {
                val dexBytes = zip.getInputStream(entry).use { it.readBytes() }
                verifyDexBytes(apkFile.name, entry.name, dexBytes)
            }
            logger.lifecycle("verifyDebugApkDexIntegrity: Verified ${dexEntries.size} DEX file(s) in '${apkFile.name}' successfully.")
        }
    }

    private fun verifyDexBytes(apkName: String, entryName: String, dexBytes: ByteArray) {
        if (dexBytes.size < 112) {
            throw GradleException(
                "verifyDebugApkDexIntegrity: DEX entry '$entryName' in APK '$apkName' is too small (${dexBytes.size} bytes < 112 bytes minimum header)"
            )
        }

        // 1. Magic & Version check (8 bytes: dex\n + 3 ascii digits + \0)
        val isMagicValid = dexBytes[0] == 0x64.toByte() &&
            dexBytes[1] == 0x65.toByte() &&
            dexBytes[2] == 0x78.toByte() &&
            dexBytes[3] == 0x0a.toByte() &&
            dexBytes[7] == 0x00.toByte()

        if (!isMagicValid) {
            val prefixHex = dexBytes.take(8).joinToString(" ") { "%02x".format(it) }
            throw GradleException(
                "verifyDebugApkDexIntegrity: DEX entry '$entryName' in APK '$apkName' has invalid magic bytes: [$prefixHex]"
            )
        }

        val version = String(dexBytes, 4, 3, Charsets.US_ASCII)
        if (!version.all { it.isDigit() }) {
            throw GradleException(
                "verifyDebugApkDexIntegrity: DEX entry '$entryName' in APK '$apkName' has invalid version: '$version'"
            )
        }

        // 2. Declared length check (offset 32..35, little-endian unsigned 32-bit int)
        val declaredLength = (dexBytes[32].toLong() and 0xFF) or
            ((dexBytes[33].toLong() and 0xFF) shl 8) or
            ((dexBytes[34].toLong() and 0xFF) shl 16) or
            ((dexBytes[35].toLong() and 0xFF) shl 24)

        if (declaredLength != dexBytes.size.toLong()) {
            throw GradleException(
                "verifyDebugApkDexIntegrity: DEX entry '$entryName' in APK '$apkName' declared length mismatch: header declares $declaredLength bytes, actual entry size is ${dexBytes.size} bytes"
            )
        }

        // 3. Adler-32 checksum check (offset 8..11, little-endian unsigned 32-bit int)
        val storedAdler = (dexBytes[8].toLong() and 0xFF) or
            ((dexBytes[9].toLong() and 0xFF) shl 8) or
            ((dexBytes[10].toLong() and 0xFF) shl 16) or
            ((dexBytes[11].toLong() and 0xFF) shl 24)

        val adler = Adler32()
        adler.update(dexBytes, 12, dexBytes.size - 12)
        val calculatedAdler = adler.value

        if (storedAdler != calculatedAdler) {
            throw GradleException(
                "verifyDebugApkDexIntegrity: DEX entry '$entryName' in APK '$apkName' Adler-32 checksum mismatch: stored=0x%08x, calculated=0x%08x"
                    .format(storedAdler, calculatedAdler)
            )
        }

        // 4. SHA-1 signature check (offset 12..31, 20 bytes)
        val storedSha1 = dexBytes.copyOfRange(12, 32)
        val md = MessageDigest.getInstance("SHA-1")
        md.update(dexBytes, 32, dexBytes.size - 32)
        val calculatedSha1 = md.digest()

        if (!storedSha1.contentEquals(calculatedSha1)) {
            val storedHex = storedSha1.joinToString("") { "%02x".format(it) }
            val calcHex = calculatedSha1.joinToString("") { "%02x".format(it) }
            throw GradleException(
                "verifyDebugApkDexIntegrity: DEX entry '$entryName' in APK '$apkName' SHA-1 signature mismatch: stored=$storedHex, calculated=$calcHex"
            )
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.dex.useLegacyPackaging.set(true)
        val variantTaskSuffix = variant.name.replaceFirstChar { it.uppercaseChar() }
        val verifyTask = tasks.register<VerifyDexIntegrityTask>("verify${variantTaskSuffix}ApkDexIntegrity") {
            apkFolder.set(variant.artifacts.get(SingleArtifact.APK))
        }
        tasks.matching { it.name == "assemble$variantTaskSuffix" }.configureEach {
            dependsOn(verifyTask)
        }
    }
    onVariants(selector().withBuildType("playRelease")) { variant ->
        variant.packaging.dex.useLegacyPackaging.set(true)
    }
    onVariants(selector().withBuildType("debug")) { variant ->
        val variantTaskSuffix = variant.name.replaceFirstChar { it.uppercaseChar() }
        val verifyTask = tasks.register<VerifyDexIntegrityTask>("verify${variantTaskSuffix}ApkDexIntegrity") {
            apkFolder.set(variant.artifacts.get(SingleArtifact.APK))
        }
        tasks.matching { it.name == "assemble$variantTaskSuffix" }.configureEach {
            dependsOn(verifyTask)
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            // Bound memory usage and avoid the parallel JVM codegen race in this toolchain.
            "-Xbackend-threads=1"
        )
    }
}

// Keep Rust compilation out of Kotlin-only checks; every packaged APK includes the JNI runtime.
val candleJniDirectory = layout.buildDirectory.dir("generated/candleJni")
android.sourceSets.getByName("main").jniLibs.directories += candleJniDirectory.get().asFile.absolutePath
if (hasQnnSdk) {
    listOf("lib/aarch64-android", "jniLibs/arm64-v8a", "arm64-v8a").map { file(qnnSdkDir).resolve(it) }
        .firstOrNull { it.isDirectory }
        ?.let { android.sourceSets.getByName("npu").jniLibs.directories += it.absolutePath }
}
if (hasNeuropilotSdk) {
    listOf("lib/arm64-v8a", "jniLibs/arm64-v8a", "arm64-v8a").map { file(neuropilotSdkDir).resolve(it) }
        .firstOrNull { it.isDirectory }
        ?.let { android.sourceSets.getByName("npu").jniLibs.directories += it.absolutePath }
}
val buildCandleAndroid = tasks.register<Exec>("buildCandleAndroid") {
    val candleTargetAbis = (providers.gradleProperty("solusAbi").orNull ?: "arm64-v8a")
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .ifEmpty { listOf("arm64-v8a") }
        .joinToString(",")
    workingDir(rootDir)
    inputs.property("solusTargetAbis", candleTargetAbis)
    inputs.dir("src/main/rust/src")
    inputs.dir("src/main/rust/solus-rag-rs/src")
    inputs.file("src/main/rust/solus-rag-rs/Cargo.toml")
    inputs.dir("src/main/rust/solus-ai-rs/src")
    inputs.file("src/main/rust/solus-ai-rs/Cargo.toml")
    inputs.dir("src/main/rust/vendor")
    inputs.file("src/main/rust/Cargo.toml")
    inputs.file("src/main/rust/Cargo.lock")
    inputs.file(rootProject.file("tools/build-candle.ps1"))
    inputs.file(rootProject.file("tools/build-candle.sh"))
    outputs.dir(candleJniDirectory)
    val ndkPath = androidComponents.sdkComponents.ndkDirectory.get().asFile.absolutePath
    if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        commandLine("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
            rootProject.file("tools/build-candle.ps1").absolutePath, "-NdkPath", ndkPath,
            "-OutputDirectory", candleJniDirectory.get().asFile.absolutePath)
    } else {
        environment("SOLUS_TARGET_ABIS", candleTargetAbis)
        commandLine("bash", rootProject.file("tools/build-candle.sh").absolutePath,
            ndkPath, candleJniDirectory.get().asFile.absolutePath)
    }
}
tasks.configureEach {
    if (name.startsWith("merge") && (name.endsWith("NativeLibs") || name.endsWith("JniLibFolders"))) dependsOn(buildCandleAndroid)
}

configurations.all {
    // GenAI's LlmTaskRunner does not use tasks-core's general TaskRunner logging.
    // Remove its whole unused transport chain together: retaining TransportRuntime
    // while removing only Firebase encoders leaves missing classes during R8.
    exclude(group = "com.google.firebase")
    exclude(group = "com.google.android.datatransport")
    exclude(group = "com.google.android.gms", module = "play-services-measurement")
    exclude(group = "com.google.android.gms", module = "play-services-measurement-base")
    exclude(group = "com.google.android.gms", module = "play-services-measurement-api")
    exclude(group = "com.google.android.gms", module = "play-services-measurement-sdk")
    exclude(group = "com.google.android.gms", module = "play-services-measurement-sdk-api")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtimeKtx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodelCompose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.latex.base)
    implementation(libs.latex.parser)
    implementation(libs.latex.renderer)
    implementation(libs.material)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.mediapipe.tasks.genai)
    implementation(libs.mediapipe.tasks.core)
    // MediaPipe's compiled model/options classes reference these annotations.
    // They were formerly supplied indirectly by the removed transport chain.
    implementation(libs.auto.value.annotations)
    implementation(libs.litert.lm)
    implementation(libs.litert)
    implementation(libs.tensorflow.lite)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation(libs.pdfbox.android)
    implementation(libs.haze)
    implementation(libs.haze.materials)
    implementation(libs.okhttp)
    implementation(libs.androidx.javascriptengine)
    implementation("com.google.zxing:core:3.5.4")

    testRuntimeOnly("com.microsoft.onnxruntime:onnxruntime:1.32.0")
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.mockwebserver)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}




// JVM execution fixtures use the host ORT native library, never packaged into Android APKs.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}
