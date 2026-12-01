import java.io.File
import org.gradle.api.tasks.testing.Test

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // org.json 在 Android 运行时由平台提供，若以 implementation 进入 :app 会与
    // android.jar 撞重复类（dex 报错），所以只 compileOnly、不打进任何 APK。
    // coroutines 同理：:app 经 lifecycle 已在运行时提供 1.7+，桌面壳自己声明 runtime。
    // 两端拿到的版本都与现状一致，:shared 不引入任何新的运行时版本钉死。
    compileOnly("org.json:json:20240303")
    compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    // M2 刀3：ai 包的 ChapterTextExtractor 用 jsoup 清理 HTML——纯 JVM 库，
    // Android 侧由 :app 已有的 jsoup 提供运行时，桌面壳后续自行声明 runtime。
    compileOnly("org.jsoup:jsoup:1.18.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:2.1.10")
    testImplementation("org.json:json:20240303")
    // 测试期才需要（DictionaryRepositoryTest 用 runBlocking 跑 suspend lookup）：
    // 运行时仍保持 compileOnly 不进 APK，与上面两条「不新增运行时依赖」规则不冲突。
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("org.jsoup:jsoup:1.18.3")
    // 注意：不要在这里加 kotlin-stdlib —— KGP 会自动添加与插件同版本的 stdlib。
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

// Test inputs are separate from the repository marker. Missing external material
// is reported by the acceptance tests, rather than by Gradle before JUnit runs.
val alignmentCodeRepositoryRoot = rootProject.projectDir.parentFile
val alignmentRepositoryRoot = providers.systemProperty("linguareader.repoRoot").orNull?.let { value ->
    require(value.isNotBlank()) { "linguareader.repoRoot must not be blank" }
    val candidate = File(value)
    if (candidate.isAbsolute) candidate else alignmentCodeRepositoryRoot.resolve(value)
} ?: alignmentCodeRepositoryRoot
val alignmentCorpusLocation = providers.gradleProperty("alignmentCorpusRoot")
    .orElse(providers.systemProperty("linguareader.corpusRoot"))
val alignmentCorpusDirectory = alignmentCorpusLocation.orNull?.let { value ->
    require(value.isNotBlank()) { "alignmentCorpusRoot / linguareader.corpusRoot must not be blank" }
    val candidate = File(value)
    if (candidate.isAbsolute) candidate else alignmentRepositoryRoot.resolve(value)
} ?: alignmentRepositoryRoot.resolve("artifacts/alignment-corpus")

tasks.withType<Test>().configureEach {
    // Same bounded worker configuration as the locally verified full suite;
    // real-book probes must not compete with multiple default-size workers.
    maxHeapSize = "2g"
    maxParallelForks = 1
    val writeReaderGolden = providers.environmentVariable("LR_WRITE_GOLDEN").getOrElse("")
    inputs.property("readerGoldenWriteMode", writeReaderGolden)
    outputs.upToDateWhen { writeReaderGolden != "1" }
    outputs.doNotCacheIf("Reference generation must actually execute") { writeReaderGolden == "1" }
    systemProperty("linguareader.repoRoot", alignmentRepositoryRoot.absolutePath)
    inputs.property("alignmentRepositoryLocation", alignmentRepositoryRoot.absolutePath)
}

val alignmentCorpusCategory = "com.linguareader.shared.alignment.RequiresAlignmentCorpus"

tasks.named<Test>("test") {
    useJUnit { excludeCategories(alignmentCorpusCategory) }
}

tasks.register<Test>("alignmentCorpusTest") {
    group = "verification"
    description = "Run the F01–F17 acceptance tests against external alignment corpus inputs"
    dependsOn(tasks.named("testClasses"))
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnit { includeCategories(alignmentCorpusCategory) }
    systemProperty("linguareader.corpusRoot", alignmentCorpusDirectory.absolutePath)
    inputs.property("alignmentCorpusLocation", alignmentCorpusDirectory.absolutePath)
    inputs.files(provider {
        // An incorrect root without the manifest must not recursively fingerprint
        // an unrelated directory. JUnit reports the missing manifest explicitly.
        if (alignmentCorpusDirectory.resolve("corpus-manifest.json").isFile)
            fileTree(alignmentCorpusDirectory) else files()
    })
        .withPropertyName("alignmentCorpusFiles")
        .withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
}

// An explicit, read-only material check. It never replaces the real tests or
// runs the alignment algorithm, and is deliberately not a dependency of check.
tasks.register<JavaExec>("alignmentCorpusPreflight") {
    group = "verification"
    description = "Validate external alignment inputs without running the algorithm"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.linguareader.shared.alignment.AlignmentCorpusPreflight")
    maxHeapSize = "2g"
    args("--corpus-root", alignmentCorpusDirectory.absolutePath)
    val selectedCase = providers.gradleProperty("alignmentCorpusCase").orNull
    val dictionaryOnly = providers.gradleProperty("alignmentDictionaryOnly").orNull
    require(dictionaryOnly == null || dictionaryOnly == "true") {
        "alignmentDictionaryOnly, when supplied, must be true"
    }
    require(selectedCase == null || dictionaryOnly == null) {
        "Select either alignmentCorpusCase or alignmentDictionaryOnly"
    }
    if (selectedCase != null) args("--case", selectedCase)
    if (dictionaryOnly == "true") args("--dictionary-only")
}

// Explicit local import only. No books or private translations are bundled in
// the build, fetched from the network, or implicitly uploaded by this task.
tasks.register<JavaExec>("importAlignmentCorpus") {
    group = "verification"
    description = "Import explicitly supplied local EPUBs into private acceptance inputs"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.linguareader.shared.alignment.CorpusEpubImporter")
    maxHeapSize = "2g"
    doFirst {
        val requiredFiles = mapOf(
            "--source" to "alignmentSourceEpub",
            "--target" to "alignmentTargetEpub",
            "--dictionary" to "alignmentEcdictTsv",
            "--dictionary-metadata" to "alignmentEcdictMetadata"
        )
        requiredFiles.forEach { (argument, property) ->
            val value = providers.gradleProperty(property).orNull
            require(!value.isNullOrBlank()) { "Supply -P$property=<local file>" }
            args(argument, alignmentRepositoryRoot.resolve(value).absolutePath)
        }
        val version = providers.gradleProperty("alignmentCorpusVersion").orNull
        require(!version.isNullOrBlank()) { "Supply -PalignmentCorpusVersion=<material version>" }
        args("--version", version, "--out", alignmentCorpusDirectory.absolutePath)
        providers.gradleProperty("alignmentAiEpub").orNull?.let { value ->
            require(value.isNotBlank()) { "alignmentAiEpub must not be blank" }
            args("--ai", alignmentRepositoryRoot.resolve(value).absolutePath)
        }
        mapOf("--source-sha256" to "alignmentSourceSha256",
            "--target-sha256" to "alignmentTargetSha256", "--ai-sha256" to "alignmentAiSha256")
            .forEach { (argument, property) ->
                providers.gradleProperty(property).orNull?.let { args(argument, it) }
            }
    }
}
