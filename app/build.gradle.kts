import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// ---------------------------------------------------------------------------
// Bundled speech models.
//
// The app never touches the network (it has no INTERNET permission), so the
// Moonshine model files are fetched once at BUILD time and packaged into the
// APK as assets. On first launch they are copied to internal storage so ONNX
// Runtime can memory-map them.
//
// Version pinned to the files compatible with ai.moonshine:moonshine-voice
// 0.1.6 (the newer 26_11_07 export needs a newer runtime: "Missing Input:
// cache"). Source: the official Moonshine asset mirror on Hugging Face.
// ---------------------------------------------------------------------------
val moonshineAssetBase =
    "https://huggingface.co/moonshine-ai/moonshine-voice-assets/resolve/v0.1.6/model"
val moonshineQuant = "quantized_26_08_21"
// file -> md5 (null where the upstream manifest has no md5; size is checked instead)
val moonshineFiles: Map<String, Map<String, Pair<Long, String?>>> = mapOf(
    "medium" to mapOf(
        "adapter.ort" to (3651296L to "c777bb67aacd33db352369535a0f1d07"),
        "cross_kv.ort" to (11643776L to "973691f8e73517cba8e66e8cc03f0fdc"),
        "decoder_kv.ort" to (146972408L to null),
        "encoder.ort" to (94705376L to "4e00a1d1b9e5c89dcdc3c5b656461768"),
        "frontend.model.ort" to (28720L to "3900274dc147d35c23f09fd07e591ea5"),
        "frontend.weights.ort" to (11889560L to "178a6138ee00353d4c99166f381e1922"),
        "streaming_config.json" to (513L to "ec6a3ae3ee48ded4a41df5b8cd8240b4"),
        "tokenizer.bin" to (249974L to "1373d5894cf6669c03c31e8ed141f969"),
    ),
    // Tiny: only for quick emulator/CI builds (-Ptrace.models=tiny); too inaccurate to ship.
    "tiny" to mapOf(
        "adapter.ort" to (1319664L to "28f9ac9b805a0568fa7e6faffbfdcb43"),
        "cross_kv.ort" to (1287544L to "9f378059869b1f717dd665e6d8c9384d"),
        "decoder_kv.ort" to (32583720L to "e36c347007d8cf7c8f58c4b4e01ee1af"),
        "encoder.ort" to (7675440L to "c45933e762def3e8c62e087aa94ad6d8"),
        "frontend.model.ort" to (23344L to "6c5e6287b3a34eee5f269e3d97ca72a6"),
        "frontend.weights.ort" to (2093464L to "39738f64c940e07c9a239447a841d331"),
        "streaming_config.json" to (509L to "d022b54c561ca6009f5949c09a0377c7"),
        "tokenizer.bin" to (249974L to "1373d5894cf6669c03c31e8ed141f969"),
    ),
    "small" to mapOf(
        "adapter.ort" to (2870368L to "5142d3834bcc63d8a7da939c12a1a236"),
        "cross_kv.ort" to (5356536L to "10de3c678cb9615b688c8009841e9076"),
        "decoder_kv.ort" to (81878600L to "372bcbd04357a8b1f7d5055b69c25006"),
        "encoder.ort" to (44148576L to "2a307b35e64aaa8ac9860ead270d6f84"),
        "frontend.model.ort" to (26944L to "43c2d6eb445ed9a56665be659d9a6e8e"),
        "frontend.weights.ort" to (7769464L to "08bb77e8849826aa22bd2caa7684ef83"),
        "streaming_config.json" to (512L to "c987419d7fbd825ace3a36e76c413c4c"),
        "tokenizer.bin" to (249974L to "1373d5894cf6669c03c31e8ed141f969"),
    ),
)
val bundledModels: List<String> =
    (findProperty("trace.models") as String? ?: "medium").split(",").map { it.trim() }.filter { it.isNotEmpty() }

abstract class FetchModelsTask : DefaultTask() {
    @get:Input abstract val models: ListProperty<String>
    @get:Input abstract val baseUrl: Property<String>
    @get:Input abstract val quant: Property<String>
    @get:Input abstract val manifest: MapProperty<String, String>
    @get:Internal abstract val cacheDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun fetch() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        for (model in models.get()) {
            val dir = "$model-streaming-en"
            val files = manifest.get().filterKeys { it.startsWith("$model/") }
            require(files.isNotEmpty()) { "Unknown model '$model' in trace.models" }
            for ((key, spec) in files) {
                val name = key.substringAfter('/')
                val size = spec.substringBefore(':').toLong()
                val md5 = spec.substringAfter(':').ifEmpty { null }
                val cached = cacheDir.file("${quant.get()}/$dir/$name").get().asFile
                fun ok(f: File): Boolean {
                    if (!f.exists() || f.length() != size) return false
                    if (md5 == null) return true
                    val d = MessageDigest.getInstance("MD5")
                    f.inputStream().use { s ->
                        val buf = ByteArray(1 shl 20)
                        while (true) { val n = s.read(buf); if (n < 0) break; d.update(buf, 0, n) }
                    }
                    return d.digest().joinToString("") { "%02x".format(it) } == md5
                }
                if (!ok(cached)) {
                    cached.parentFile.mkdirs()
                    val url = "${baseUrl.get()}/$dir/${quant.get()}/$name"
                    logger.lifecycle("Downloading $url")
                    val tmp = File(cached.path + ".part")
                    URI(url).toURL().openStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
                    check(tmp.renameTo(cached)) { "rename failed for $cached" }
                    check(ok(cached)) { "Checksum/size mismatch for $url" }
                }
                val dst = File(out, "models/$dir/$name")
                dst.parentFile.mkdirs()
                cached.copyTo(dst, overwrite = true)
            }
            File(out, "models/$dir/VERSION").writeText(quant.get())
        }
    }
}

val fetchModels = tasks.register<FetchModelsTask>("fetchModels") {
    description = "Downloads and verifies the bundled Moonshine models (build-time only)."
    models.set(bundledModels)
    baseUrl.set(moonshineAssetBase)
    quant.set(moonshineQuant)
    manifest.set(moonshineFiles.flatMap { (m, fs) -> fs.map { (n, sp) -> "$m/$n" to "${sp.first}:${sp.second ?: ""}" } }.toMap())
    // Shared download cache outside build/ so `clean` does not refetch 400 MB.
    cacheDir.set(rootProject.layout.projectDirectory.dir("model-cache"))
    outputDir.set(layout.buildDirectory.dir("generated/modelAssets"))
}


// ---------------------------------------------------------------------------
// Native libraries: one ONNX Runtime for every speech engine.
//
// An APK can hold only one libonnxruntime.so, but Moonshine 0.1.6 was linked
// against ORT 1.23.2 and sherpa-onnx 1.13.8 against ORT 1.28.2. We ship the
// official, unmodified ORT 1.32.0 and rewrite the *required* symbol version in
// the two consumer libraries (ELF .gnu.version_r: VERS_1.23.2 / VERS_1.28.2 ->
// VERS_1.32.0, same length). ORT's C API is backward compatible, so both run
// unchanged on 1.32, which also has the SME1-safe KleidiAI kernels (the 1.23.2
// build crashed on SME1-only CPUs).
//
// Every archive is pinned by SHA-256. Library classes come from the same
// archives, so Java and native code always match.
// ---------------------------------------------------------------------------
data class NativeDep(val name: String, val url: String, val sha256: String,
                     val libs: List<String>, val patchFrom: String?, val classes: Boolean)

val nativeDeps = listOf(
    NativeDep("onnxruntime", "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.32.0/onnxruntime-android-1.32.0.aar",
        "8e8dbb412ed4939675a157702f0c1e3621b436a645af7f7244536ac20bfad628", listOf("libonnxruntime.so"), null, false),
    NativeDep("moonshine", "https://repo1.maven.org/maven2/ai/moonshine/moonshine-voice/0.1.6/moonshine-voice-0.1.6.aar",
        "65282ac1a1381ee99ecf1190f9059c9ef41684e8afb3fea90db8ca150865b52d", listOf("libmoonshine.so", "libmoonshine-jni.so"), "VERS_1.23.2", true),
    NativeDep("sherpa", "https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-1.13.8.aar",
        "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96", listOf("libsherpa-onnx-jni.so"), "VERS_1.28.2", true),
)
val ORT_VERSION_TAG = "VERS_1.32.0"
val appAbis: List<String> =
    (findProperty("trace.abis") as String? ?: "arm64-v8a").split(",").map { it.trim() }.filter { it.isNotEmpty() }

abstract class FetchNativeTask : DefaultTask() {
    @get:Input abstract val specs: ListProperty<String>   // name|url|sha256|lib1,lib2|patchFrom|classes
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val versionTag: Property<String>
    @get:Internal abstract val cacheDir: DirectoryProperty
    @get:OutputDirectory abstract val jniDir: DirectoryProperty
    @get:OutputDirectory abstract val jarDir: DirectoryProperty

    private fun elfHash(s: String): Long {
        var h = 0L
        for (c in s.toByteArray()) {
            h = ((h shl 4) + (c.toInt() and 0xff)) and 0xffffffffL
            val g = h and 0xf0000000L
            if (g != 0L) h = h xor (g ushr 24)
            h = h and g.inv() and 0xffffffffL
        }
        return h
    }

    /** Rewrites a *required* symbol version (Elf64 SHT_GNU_verneed). Returns how many entries changed. */
    private fun patchVerneed(b: ByteArray, old: String, new: String): Int {
        require(old.length == new.length)
        require(b[0] == 0x7f.toByte() && b[1] == 'E'.code.toByte() && b[4] == 2.toByte() && b[5] == 1.toByte()) { "not ELF64 LE" }
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val shoff = bb.getLong(0x28).toInt()
        val shentsize = bb.getShort(0x3A).toInt()
        val shnum = bb.getShort(0x3C).toInt()
        fun sec(i: Int) = shoff + i * shentsize
        var count = 0
        for (i in 0 until shnum) {
            if (bb.getInt(sec(i) + 4) != 0x6ffffffe) continue // SHT_GNU_verneed
            var off = bb.getLong(sec(i) + 24).toInt()
            val strOff = bb.getLong(sec(bb.getInt(sec(i) + 40)) + 24).toInt()
            while (true) {
                val cnt = bb.getShort(off + 2).toInt()
                val aux = bb.getInt(off + 8)
                val next = bb.getInt(off + 12)
                var a = off + aux
                repeat(cnt) {
                    val nameOff = bb.getInt(a + 8)
                    val anext = bb.getInt(a + 12)
                    val p = strOff + nameOff
                    var e = p
                    while (b[e] != 0.toByte()) e++
                    if (String(b, p, e - p) == old) {
                        new.toByteArray().copyInto(b, p)
                        bb.putInt(a, elfHash(new).toInt())
                        count++
                    }
                    a += anext
                }
                if (next == 0) break
                off += next
            }
        }
        return count
    }

    @TaskAction fun run() {
        val jni = jniDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val jars = jarDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        for (spec in specs.get()) {
            val parts = spec.split("|")
            val name = parts[0]; val url = parts[1]; val sha = parts[2]
            val libList = parts[3]; val patchFrom = parts[4]; val classes = parts[5]
            val f = cacheDir.file(url.substringAfterLast('/')).get().asFile
            fun sha256(file: File): String {
                val d = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { s -> val buf = ByteArray(1 shl 20); while (true) { val n = s.read(buf); if (n < 0) break; d.update(buf, 0, n) } }
                return d.digest().joinToString("") { "%02x".format(it) }
            }
            if (!f.exists() || sha256(f) != sha) {
                f.parentFile.mkdirs()
                logger.lifecycle("Downloading $url")
                URI(url).toURL().openStream().use { i -> f.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
                check(sha256(f) == sha) { "SHA-256 mismatch for $url" }
            }
            ZipFile(f).use { zip ->
                for (abi in abis.get()) for (lib in libList.split(",")) {
                    val entry = zip.getEntry("jni/$abi/$lib") ?: error("$name: no jni/$abi/$lib")
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    if (patchFrom.isNotEmpty()) {
                        val n = patchVerneed(bytes, patchFrom, versionTag.get())
                        // libmoonshine-jni needs ORT only through libmoonshine; 0 is fine there.
                        if (lib != "libmoonshine-jni.so") check(n > 0) { "$name/$abi/$lib: no $patchFrom requirement found" }
                    }
                    File(jni, "$abi/$lib").apply { parentFile.mkdirs(); writeBytes(bytes) }
                }
                if (classes == "true") {
                    val e = zip.getEntry("classes.jar") ?: error("$name: no classes.jar")
                    File(jars, "$name.jar").writeBytes(zip.getInputStream(e).use { it.readBytes() })
                }
            }
        }
    }
}

val fetchNative = tasks.register<FetchNativeTask>("fetchNative") {
    description = "Fetches pinned native libraries and aligns them on one ONNX Runtime."
    specs.set(nativeDeps.map { "${it.name}|${it.url}|${it.sha256}|${it.libs.joinToString(",")}|${it.patchFrom ?: ""}|${it.classes}" })
    abis.set(appAbis)
    versionTag.set(ORT_VERSION_TAG)
    cacheDir.set(rootProject.layout.projectDirectory.dir("model-cache/deps"))
    jniDir.set(layout.buildDirectory.dir("generated/nativeJni"))
    jarDir.set(layout.buildDirectory.dir("generated/nativeJars"))
}

// ---------------------------------------------------------------------------
// llama.cpp (on-device cleanup model), pinned to an exact commit and compiled
// from source with hardening flags (see src/main/cpp/CMakeLists.txt).
// ---------------------------------------------------------------------------
val llamaCommit = "9214bdb554544c35e4a9e2c2e8b75d8cfee330ab" // tag b12465
val llamaSrcDir = rootProject.layout.projectDirectory.dir("model-cache/src/llama.cpp").asFile

val fetchLlama = tasks.register("fetchLlama") {
    description = "Checks out llama.cpp at the pinned commit."
    outputs.upToDateWhen { File(llamaSrcDir, ".trace-commit").takeIf { it.exists() }?.readText() == llamaCommit }
    doLast {
        fun git(vararg a: String, dir: File? = null) {
            val p = ProcessBuilder(listOf("git") + a).directory(dir).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "git ${a.joinToString(" ")} failed: $out" }
        }
        if (!File(llamaSrcDir, ".git").exists()) {
            llamaSrcDir.parentFile.mkdirs()
            git("clone", "--depth", "1", "--branch", "b12465", "https://github.com/ggml-org/llama.cpp", llamaSrcDir.path)
        }
        val head = ProcessBuilder("git", "rev-parse", "HEAD").directory(llamaSrcDir).start().inputStream.bufferedReader().readText().trim()
        check(head == llamaCommit) { "llama.cpp is at $head, expected $llamaCommit" }
        File(llamaSrcDir, ".trace-commit").writeText(llamaCommit)
    }
}
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }.configureEach { dependsOn(fetchLlama) }

android {
    namespace = "app.trace"
    compileSdk = 37
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "app.trace.dictation"
        minSdk = 29
        targetSdk = 37
        versionCode = 9
        versionName = "0.6.0"
        ndk {
            // Phone: arm64-v8a. Add x86_64 with -Ptrace.abis=arm64-v8a,x86_64 for the emulator.
            abiFilters += appAbis
        }
        buildConfigField("String", "BUNDLED_MODELS", "\"${bundledModels.joinToString(",")}\"")
        externalNativeBuild {
            cmake {
                arguments += listOf("-DLLAMA_SRC=${llamaSrcDir.path}", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
                // The cleanup model is always built optimized, even in debug builds.
                arguments += "-DCMAKE_BUILD_TYPE=Release"
            }
        }
    }

    flavorDimensions += "network"
    productFlavors {
        // Model downloader included. The only code allowed to use the network is
        // app.trace.models.download (enforced by verifyNetworkIsolation*).
        create("full") { dimension = "network" }
        // No INTERNET permission at all. Models come bundled or via file import.
        // Same applicationId and signing key: install it over "full" to keep the
        // downloaded models and have Android itself cut network access.
        create("offline") { dimension = "network" }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sideload build: signed with the debug key so it installs without a keystore.
            // Replace with your own signingConfig for anything you distribute.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // .ort files are copied to internal storage on first run; storing them
        // uncompressed makes that a fast straight copy.
        noCompress += listOf("ort", "bin", "json")
    }

    packaging {
        jniLibs { useLegacyPackaging = false }
    }

    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// ---------------------------------------------------------------------------
// Network checks (run before every assemble):
//  - offline: the merged manifest must not request INTERNET / ACCESS_NETWORK_STATE.
//  - every variant: no class in app.trace.* outside app.trace.models.download may
//    reference java.net / javax.net / OkHttp. Audio, the speech engine and all
//    text handling can therefore never reach the network, by construction.
// ---------------------------------------------------------------------------
abstract class NetworkIsolationTask : DefaultTask() {
    @get:InputFiles abstract val allJars: ListProperty<RegularFile>
    @get:InputFiles abstract val allDirectories: ListProperty<Directory>
    @get:Input abstract val variantName: Property<String>
    @get:OutputFile abstract val report: RegularFileProperty

    @TaskAction fun scan() {
        val banned = listOf("java/net/", "javax/net/", "okhttp3/", "java/nio/channels/SocketChannel", "android/net/http")
        val allowedPrefix = "app/trace/models/download/"
        val violations = mutableListOf<String>()
        fun check(path: String, bytes: ByteArray) {
            if (!path.startsWith("app/trace/") || path.startsWith(allowedPrefix) || !path.endsWith(".class")) return
            val text = String(bytes, Charsets.ISO_8859_1)
            banned.filter { text.contains(it) }.forEach { violations += "$path -> $it" }
        }
        var scanned = 0
        for (d in allDirectories.get()) d.asFile.walkTopDown().filter { it.isFile }.forEach {
            scanned++; check(it.relativeTo(d.asFile).invariantSeparatorsPath, it.readBytes())
        }
        for (j in allJars.get()) ZipFile(j.asFile).use { z ->
            z.entries().asSequence().filter { !it.isDirectory }.forEach { e -> scanned++; check(e.name, z.getInputStream(e).readBytes()) }
        }
        check(scanned > 0) { "network isolation check found no classes to scan" }
        check(violations.isEmpty()) { "Network code outside $allowedPrefix:\n" + violations.joinToString("\n") }
        report.get().asFile.writeText("OK: $scanned class files scanned\n")
        logger.lifecycle("verifyNetworkIsolation${variantName.get()}: OK ($scanned classes scanned)")
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchModels, FetchModelsTask::outputDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(fetchNative, FetchNativeTask::jniDir)
        val name = variant.name.replaceFirstChar { it.uppercase() }

        val isolation = tasks.register<NetworkIsolationTask>("verifyNetworkIsolation$name") {
            variantName.set(name)
            report.set(layout.buildDirectory.file("reports/network-isolation-$name.txt"))
        }
        variant.artifacts.forScope(com.android.build.api.variant.ScopedArtifacts.Scope.PROJECT)
            .use(isolation)
            .toGet(com.android.build.api.artifact.ScopedArtifact.CLASSES, NetworkIsolationTask::allJars, NetworkIsolationTask::allDirectories)

        val manifestCheck = tasks.register("verifyNoNetwork$name") {
            val manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
            val offline = variant.flavorName?.contains("offline", ignoreCase = true) == true
            inputs.file(manifest)
            doLast {
                val text = manifest.get().asFile.readText()
                val net = listOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE").filter { text.contains("\"$it\"") }
                if (offline) {
                    check(net.isEmpty()) { "Offline build requests network permissions: $net" }
                    logger.lifecycle("verifyNoNetwork$name: OK (offline build, no network permissions)")
                } else {
                    logger.lifecycle("verifyNoNetwork$name: full build declares $net (downloader only)")
                }
            }
        }
        tasks.matching { it.name == "assemble$name" }.configureEach { dependsOn(manifestCheck, isolation) }
    }
}

dependencies {
    implementation(files(fetchNative.flatMap { it.jarDir.file("moonshine.jar") }))
    implementation(files(fetchNative.flatMap { it.jarDir.file("sherpa.jar") }))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    // Material Color Utilities (Kotlin port, Apache-2.0, ~250 KB): palettes generated from a picked colour.
    implementation("com.materialkolor:material-color-utilities:6.0.0")
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.androidx.biometric)
    implementation(libs.commons.codec)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303") // real org.json for the punctuation harness (JVM tests only get stubs)
}
