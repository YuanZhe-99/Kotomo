import groovy.json.JsonSlurper
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing reads the ignored key.properties at the repository root (storeFile,
// storePassword, keyAlias, keyPassword). Without it, assembleRelease still builds but leaves the
// APK unsigned rather than falling back to the debug key.
val keyProperties = rootProject.file("key.properties").takeIf { it.exists() }?.let { file ->
    Properties().apply { file.inputStream().use(::load) }
}

val buildInputs = rootProject.layout.projectDirectory.file("build-lock.json")
val buildPins = JsonSlurper().parseText(providers.fileContents(buildInputs).asText.get()) as Map<*, *>
val tools = buildPins["toolchain"] as Map<*, *>
val androidPlatform = (tools["compileSdk"] as String).split('.').map(String::toInt)
val cmakeVersion = tools["cmake"] as String

android {
    namespace = "com.yuanzhe.kotomo"
    compileSdk {
        version = release(androidPlatform.first()) { minorApiLevel = androidPlatform.getOrElse(1) { 0 } }
    }
    buildToolsVersion = tools["buildTools"] as String
    ndkVersion = tools["ndk"] as String

    defaultConfig {
        applicationId = "com.yuanzhe.kotomo"
        minSdk = tools["minSdk"] as Int
        targetSdk = tools["targetSdk"] as Int
        versionCode = 22
        versionName = "0.4.6"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("../core/CMakeLists.txt")
            version = cmakeVersion
        }
    }

    // The English dictionary, cross-language lexicon, Japanese dictionary, and static collocation
    // index are read straight from the APK, so they must stay uncompressed.
    androidResources { noCompress += listOf("dict", "klx", "kdic", "kcol") }

    // Mozc is built by scripts/build-mozc.sh (x86_64 Linux or macOS), which puts the libraries and
    // data into build/mozc-prebuilt and compares them with the hashes in build-lock.json. Without
    // them Japanese mode has no conversion; KOTOMO_REQUIRE_MOZC=1 makes their absence an error,
    // so a release never ships without them.
    val mozcPrebuilt = rootProject.layout.projectDirectory.dir("build/mozc-prebuilt").asFile
    if (mozcPrebuilt.resolve("assets/mozc.data").isFile) {
        sourceSets["main"].jniLibs.directories += mozcPrebuilt.resolve("jniLibs").path
        sourceSets["main"].assets.directories += mozcPrebuilt.resolve("assets").path
    } else {
        check(providers.environmentVariable("KOTOMO_REQUIRE_MOZC").orNull != "1") {
            "no prebuilt Mozc in $mozcPrebuilt; run scripts/build-mozc.sh --abi arm64-v8a --abi x86_64"
        }
        logger.warn("app: no prebuilt Mozc; Japanese mode will not convert")
    }

    signingConfigs {
        if (keyProperties != null) {
            create("release") {
                storeFile = file(keyProperties.getProperty("storeFile"))
                storePassword = keyProperties.getProperty("storePassword")
                keyAlias = keyProperties.getProperty("keyAlias")
                keyPassword = keyProperties.getProperty("keyPassword")
            }
        }
    }

    // Native libraries are stored compressed (the installer unpacks them): about 3 MB less to
    // download, at the cost of unpacked copies on the phone.
    packaging { jniLibs { useLegacyPackaging = true } }

    // One APK per ABI: phones take arm64-v8a, emulators and ChromeOS x86_64; each carries only its
    // own native libraries.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
    }

    // The English engine's native code logs through android.util.Log; in a corpus run the stub
    // android.jar returns defaults instead of throwing (ordinary unit tests keep the strict stubs).
    testOptions {
        unitTests.isReturnDefaultValues = providers.environmentVariable("KOTOMO_CORPUS").orNull == "1"
    }
}

/**
 * Builds the English dictionary asset with tool/BuildEnglishDict.java (pinned, hash-checked inputs
 * under .deps/).
 * Notes: runs from the repository root because the tool resolves .deps/ there; the output is
 * build output and never committed.
 */
abstract class EnglishDictTask : DefaultTask() {
    @get:InputFile abstract val tool: RegularFileProperty
    @get:Internal abstract val root: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun build() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        exec.exec {
            workingDir = root.get().asFile
            commandLine(java, tool.get().asFile.path, outputDir.file("main_en_us.dict").get().asFile.path)
        }
    }
}

val englishDict = tasks.register<EnglishDictTask>("englishDict") {
    inputs.file(buildInputs)
    tool = rootProject.layout.projectDirectory.file("tool/BuildEnglishDict.java")
    root = rootProject.layout.projectDirectory
    outputDir = layout.buildDirectory.dir("generated/dict")
}

/**
 * Builds the emoji asset (`emoji.tsv`: groups, skin-tone variants, keyword keys) with
 * lexicon/EmojiData.java from pinned, hash-checked Unicode, CLDR, Unihan, CC-CEDICT and Mozc data
 * under .deps/.
 * Notes: runs from the repository root because the tool resolves .deps/ there; the output is
 * build output and never committed.
 */
abstract class EmojiDataTask : DefaultTask() {
    @get:InputFile abstract val tool: RegularFileProperty
    @get:Internal abstract val root: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun build() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        exec.exec {
            workingDir = root.get().asFile
            commandLine(java, tool.get().asFile.path, outputDir.file("emoji.tsv").get().asFile.path)
        }
    }
}

val emojiData = tasks.register<EmojiDataTask>("emojiData") {
    inputs.file(buildInputs)
    tool = rootProject.layout.projectDirectory.file("lexicon/EmojiData.java")
    root = rootProject.layout.projectDirectory
    outputDir = layout.buildDirectory.dir("generated/emoji")
}

/**
 * Puts the LLM dictionary prompt (lexicon/llm-dictionary-prompt.txt, PLAN appendix B) into the
 * assets, where the dictionary settings read it for their Copy button.
 * Notes: the file in lexicon/ is the only copy; nothing under res/ duplicates it.
 */
abstract class PromptTask : DefaultTask() {
    @get:InputFile abstract val prompt: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            from(prompt)
            into(outputDir)
        }
    }
}

val llmPrompt = tasks.register<PromptTask>("llmPrompt") {
    prompt = rootProject.layout.projectDirectory.file("lexicon/llm-dictionary-prompt.txt")
    outputDir = layout.buildDirectory.dir("generated/prompt")
}

/**
 * Puts the compiled cross-language lexicon (build/lexicon/cross.klx, doc/en-us/lexicon-format.md)
 * into the assets, where Mixed mode maps it in place.
 * Notes: the file comes from kotomo_lexicon_compile on the host. Without it the app builds with
 * no cross-language conversion; with KOTOMO_REQUIRE_LEXICON set its absence fails the build, so a
 * release never ships without it. Build output, never committed.
 */
abstract class LexiconTask : DefaultTask() {
    @get:Internal abstract val compiled: RegularFileProperty
    @get:Input abstract val require: Property<Boolean>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        val file = compiled.get().asFile
        check(file.isFile || !require.get()) { "no compiled lexicon/index at $file; see doc/en-us/lexicon-format.md" }
        if (!file.isFile) logger.warn("$name: missing $file; continuing without this asset")
        files.sync {
            if (file.isFile) from(file)
            into(outputDir)
        }
    }
}

val crossLexicon = tasks.register<LexiconTask>("crossLexicon") {
    compiled = rootProject.layout.projectDirectory.file("build/lexicon/cross.klx")
    require = providers.environmentVariable("KOTOMO_REQUIRE_LEXICON").map { it == "1" }.orElse(false)
    outputDir = layout.buildDirectory.dir("generated/lexicon")
    // The compiled file is rebuilt outside Gradle; the sync copies only when it changed.
    outputs.upToDateWhen { false }
}

val collocations = tasks.register<LexiconTask>("collocations") {
    compiled = rootProject.layout.projectDirectory.file("build/lexicon/collocations.kcol")
    require = providers.environmentVariable("KOTOMO_REQUIRE_LEXICON").map { it == "1" }.orElse(false)
    outputDir = layout.buildDirectory.dir("generated/collocations")
    outputs.upToDateWhen { false }
}

/**
 * Compiles Kotomo's built-in Japanese dictionary seed (`lexicon/jp-dict-seed.json`) into the
 * compact read-only binary index `jp_dict.kdic` via `lexicon/BuildJpDict.java`.
 */
abstract class JpDictTask : DefaultTask() {
    @get:InputFile abstract val tool: RegularFileProperty
    @get:InputFile abstract val seed: RegularFileProperty
    @get:Internal abstract val root: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun build() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        exec.exec {
            workingDir = root.get().asFile
            commandLine(
                java,
                tool.get().asFile.path,
                outputDir.file("jp_dict.kdic").get().asFile.path,
                "--seed",
                seed.get().asFile.path,
            )
        }
    }
}

val jpDict = tasks.register<JpDictTask>("jpDict") {
    tool = rootProject.layout.projectDirectory.file("lexicon/BuildJpDict.java")
    seed = rootProject.layout.projectDirectory.file("lexicon/jp-dict-seed.json")
    root = rootProject.layout.projectDirectory
    outputDir = layout.buildDirectory.dir("generated/jpdict")
}

/** Compiles direction-specific offline reference indexes using the verified emoji source cache. */
abstract class StudyDataTask : DefaultTask() {
    @get:InputFile abstract val compiler: RegularFileProperty
    @get:InputFile abstract val encoder: RegularFileProperty
    @get:InputFile abstract val source: RegularFileProperty
    @get:InputFile abstract val pins: RegularFileProperty
    @get:InputFile abstract val cedict: RegularFileProperty
    @get:Internal abstract val root: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    /** Builds the standalone tools with the host JDK and generates uncompressed KJPD assets. */
    @TaskAction
    fun build() {
        val bin = File(System.getProperty("java.home"), "bin")
        exec.exec {
            workingDir = root.get().asFile
            commandLine(bin.resolve("javac"), "-encoding", "UTF-8", "-d", temporaryDir,
                encoder.get().asFile, compiler.get().asFile)
        }
        exec.exec {
            workingDir = root.get().asFile
            commandLine(bin.resolve("java"), "-Xmx1g", "-cp", temporaryDir, "StudyData", outputDir.get().asFile)
        }
    }
}

val studyData = tasks.register<StudyDataTask>("studyData") {
    dependsOn(emojiData)
    val repo = rootProject.layout.projectDirectory
    compiler = repo.file("lexicon/StudyData.java")
    encoder = repo.file("lexicon/BuildJpDict.java")
    source = repo.file("lexicon/study.tsv")
    pins = repo.file("build-lock.json")
    cedict = repo.file(".deps/cc-cedict/cedict_1_0_ts_utf-8_mdbg.zip")
    root = repo
    outputDir = layout.buildDirectory.dir("generated/study")
}

/**
 * Puts librime's data into the assets under `rime/`: the prebuilt data from
 * scripts/prebuild-rime.sh (staged data plus the compiled `build/`) when it exists, otherwise only
 * the staged text data from core/rime/stage-data.cmake, which the phone then compiles itself.
 * Notes: prebuilding needs a Linux host (CI, or WSL on Windows); with KOTOMO_REQUIRE_RIME_PREBUILT
 * set (CI) a missing prebuild fails the build instead of shipping uncompiled data.
 */
abstract class RimeDataTask : DefaultTask() {
    @get:InputFile abstract val script: RegularFileProperty
    @get:InputFile abstract val cmake: RegularFileProperty
    @get:Internal abstract val root: DirectoryProperty
    @get:Internal abstract val prebuilt: DirectoryProperty
    @get:Input abstract val requirePrebuilt: Property<Boolean>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun stage() {
        val compiled = prebuilt.get().asFile
        if (compiled.resolve("build/default.yaml").isFile) {
            files.sync {
                from(compiled)
                into(outputDir.dir("rime"))
                // The compiled build/ replaces these sources on the phone; they are only read when
                // the data is compiled again, which prebuilt data never needs (about 10 MB). The
                // compiled stroke data (about 9.4 MB) stays: it serves the stroke lookup that u
                // starts in Chinese mode (PLAN §10.4, librime's backquote reverse lookup).
                exclude("essay.txt", "*.dict.yaml", "stroke.schema.yaml")
            }
            return
        }
        check(!requirePrebuilt.get()) { "no prebuilt librime data in $compiled; run scripts/prebuild-rime.sh" }
        logger.warn("rimeData: no prebuilt librime data; the phone will compile it on first use")
        files.delete { delete(outputDir.dir("rime")) }
        exec.exec {
            commandLine(
                cmake.get().asFile.path,
                "-DKOTOMO_ROOT=${root.get().asFile.path}",
                "-DOUT=${outputDir.dir("rime").get().asFile.path}",
                "-P", script.get().asFile.path,
            )
        }
    }
}

val rimeData = tasks.register<RimeDataTask>("rimeData") {
    script = rootProject.layout.projectDirectory.file("core/rime/stage-data.cmake")
    cmake = androidComponents.sdkComponents.sdkDirectory.map {
        it.file("cmake/$cmakeVersion/bin/" + if (System.getProperty("os.name").startsWith("Windows")) "cmake.exe" else "cmake")
    }
    root = rootProject.layout.projectDirectory
    prebuilt = rootProject.layout.projectDirectory.dir("build/rime-prebuilt")
    requirePrebuilt = providers.environmentVariable("KOTOMO_REQUIRE_RIME_PREBUILT").map { it == "1" }.orElse(false)
    outputDir = layout.buildDirectory.dir("generated/rime")
    // The staged data follows the submodules; the script rewrites only changed files, so it always runs.
    outputs.upToDateWhen { false }
}

// The conversion corpus (tests/conversion/run.sh) sets KOTOMO_CORPUS=1: the unit-test JVM then
// loads the host engine libraries built under build/, and ConversionCorpusTest, FuzzyRimeTest,
// DictionaryRimeTest and DictionaryPacksTest run instead of being skipped.
if (providers.environmentVariable("KOTOMO_CORPUS").orNull == "1") {
    val root = rootProject.layout.projectDirectory.asFile
    val libraries = listOf("build/host/rime", "build/host/english", "build/mozc/out/host", "build/host/mixed")
        .joinToString(File.pathSeparator) { root.resolve(it).path }
    tasks.withType<Test>().configureEach {
        systemProperty("java.library.path", libraries)
        systemProperty("kotomo.corpus.root", root.path)
        if (System.getProperty("kotomo.corpus.update") == "1") {
            systemProperty("kotomo.corpus.update", "1")
        }
        // KOTOMO_PACKS=1 also converts the pinned dictionary sources (DictionaryPacksTest), which needs a larger heap.
        if (providers.environmentVariable("KOTOMO_PACKS").orNull == "1") {
            dependsOn(studyData)
            systemProperty("kotomo.study", studyData.get().outputDir.get().asFile.path)
            systemProperty("kotomo.packs", "1")
            maxHeapSize = "4g"
        }
    }
}

/**
 * Writes the debug unit-test runtime classpath (one absolute path per line, including AGP's
 * mockable `android.jar`) so `tests/conversion/run.sh` can invoke `JUnitCore` under WSL `aarch64`
 * Java where AGP's Linux `x86_64` `aapt2` cannot execute.
 */
abstract class WriteUnitTestClasspathTask : DefaultTask() {
    @get:Internal abstract val classpath: ConfigurableFileCollection
    @get:OutputFile abstract val outputFile: RegularFileProperty

    @TaskAction
    fun write() {
        val out = outputFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(classpath.files.filter { it.exists() }.joinToString("\n", postfix = "\n") { it.absolutePath })
    }
}

tasks.register<WriteUnitTestClasspathTask>("writeDebugUnitTestClasspath") {
    val testTask = tasks.named<Test>("testDebugUnitTest")
    dependsOn("compileDebugUnitTestKotlin")
    classpath.from(testTask.map { it.classpath })
    outputFile = rootProject.layout.projectDirectory.file("build/conversion/unit-test-classpath.txt")
    outputs.upToDateWhen { false }
}

/** Generates the immutable, hash-verified plain downloads used by the Android catalog. */
abstract class CatalogPinsTask : DefaultTask() {
    @get:InputFile abstract val lock: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    /** Reads reviewed sources only. No files are fetched while generating catalog metadata. */
    @TaskAction
    fun generate() {
        val sources = (JsonSlurper().parse(lock.get().asFile) as Map<*, *>)["dataSources"] as Map<*, *>
        val file = output.file("com/yuanzhe/kotomo/dictionary/CatalogPins.kt").get().asFile
        file.parentFile.mkdirs()
        file.printWriter().use { out ->
            out.println("package com.yuanzhe.kotomo.dictionary")
            out.println("/** Plain downloads generated from reviewed repository pins. */")
            out.println("internal object CatalogPins {")
            out.println("    val files = mapOf(")
            val railway = sources.getValueOf("catalog").getValueOf("sha256")["N02-25_GML.zip"].toString()
            require(railway.matches(Regex("[a-f0-9]{64}")))
            out.println("        \"N02-25_GML.zip\" to Input.Plain(\"https://nlftp.mlit.go.jp/ksj/gml/data/N02/N02-25/N02-25_GML.zip\", \"$railway\", revision = \"2025\"),")
            for (key in listOf("rime-ice", "thuocl", "mozcdic-ut", "sudachidict")) {
                val source = sources.getValueOf(key)
                val hashes = source["sha256"] as Map<*, *>
                for ((path, hash) in hashes) {
                    val name = path.toString().substringAfterLast('/')
                    if (name in setOf("LICENSE", "LEGAL") || (key == "rime-ice" && name != "8105.dict.yaml")) continue
                    val repo = name.substringBefore('.')
                    val revision = ((source["commits"] as? Map<*, *>)?.get(repo) ?: source["commit"]).toString()
                    require(revision.matches(Regex("[a-f0-9]{40}")))
                    val url = (source["base"] as String).replace("<repository>", repo).replace("<commit>", revision) + path
                    val version = if (key == "thuocl") revision.take(12) else source["version"].toString()
                    require(url.matches(Regex("https://[A-Za-z0-9_./-]+")) && name.matches(Regex("[A-Za-z0-9_.-]+")))
                    require(hash.toString().matches(Regex("[a-f0-9]{64}")) && version.matches(Regex("[A-Za-z0-9.-]+")))
                    out.println("        \"$name\" to Input.Plain(\"$url\", \"$hash\", revision = \"$version\"),")
                }
            }
            out.println("    )")
            val commit = sources.getValueOf("sudachidict")["commit"].toString()
            require(commit.matches(Regex("[a-f0-9]{40}")))
            out.println("    const val SUDACHI_LEGAL = \"https://github.com/WorksApplications/SudachiDict/blob/$commit/LEGAL\"")
            out.println("}")
        }
    }

    /** Reads a required object from the parsed lock. */
    private fun Map<*, *>.getValueOf(name: String) = this[name] as Map<*, *>
}

val catalogPins = tasks.register<CatalogPinsTask>("catalogPins") {
    lock = buildInputs
    output = layout.buildDirectory.dir("generated/catalogPins")
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(catalogPins, CatalogPinsTask::output)
        variant.sources.assets?.addGeneratedSourceDirectory(englishDict, EnglishDictTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(rimeData, RimeDataTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(emojiData, EmojiDataTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(llmPrompt, PromptTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(crossLexicon, LexiconTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(collocations, LexiconTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(jpDict, JpDictTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(studyData, StudyDataTask::outputDir)
    }
}

dependencies {
    // Only the streaming bzip2 reader and its Commons IO dependency are used.
    implementation(libs.apache.compress) { isTransitive = false }
    implementation(libs.apache.io)
    implementation("${libs.zstd.get()}@aar")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.customview)
    implementation(libs.androidx.autofill)
    implementation(libs.mlkit.genai.proofreading)
    implementation(libs.mlkit.genai.rewriting)
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.digital.ink)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.savedstate.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.window)
    implementation(libs.androidx.window.core)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}
