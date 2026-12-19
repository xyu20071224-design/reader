import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 内置默认同步服务器：真实值只写在 gitignored 的 src/local.properties，仓库里不落 IP/指纹。
// 键：sync.defaultServerUrl / sync.defaultCertSha256；缺省空串 = 无默认服务器（保持手填行为）。
val syncLocalProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}
val defaultSyncServerUrl = syncLocalProperties.getProperty("sync.defaultServerUrl").orEmpty().trim()
val defaultSyncCertSha256 = syncLocalProperties.getProperty("sync.defaultCertSha256").orEmpty().trim()

/**
 * 转成 buildConfigField 的 Java 字符串字面量：URL 有斜杠、指纹有冒号，还可能含引号/反斜杠/$，
 * 不转义会把生成的 BuildConfig.java 写坏。
 */
fun buildConfigString(raw: String): String = buildString {
    append('"')
    for (ch in raw) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '$' -> {
                append('\\')
                append('$')
            }
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            else -> append(ch)
        }
    }
    append('"')
}

// Release notes must describe the source that actually produced the installed APK.
// A missing Git checkout is deliberately treated as an unverified build.
fun sourceGit(vararg arguments: String): String? = runCatching {
    val process = ProcessBuilder(listOf("git") + arguments)
        .directory(rootProject.projectDir.parentFile)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
    if (process.waitFor() == 0) output else null
}.getOrNull()
val buildSourceCommit = sourceGit("rev-parse", "HEAD").orEmpty()
val buildSourceDirty = sourceGit("status", "--porcelain", "--untracked-files=normal")?.isNotEmpty() ?: true

android {
    namespace = "com.linguareader.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.linguareader.app"
        minSdk = 23
        targetSdk = 35
        // 同一基础 APK 的 DEX 补丁使用独立 revision。
        versionCode = 36
        versionName = "2.5.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["tinkerId"] = "reader-$versionCode"
        buildConfigField("String", "HOTFIX_BASE_ID", buildConfigString("reader-$versionCode"))
        buildConfigField("String", "SOURCE_COMMIT", buildConfigString(buildSourceCommit))
        buildConfigField("boolean", "SOURCE_DIRTY", buildSourceDirty.toString())

        // 默认同步服务器（可选增强；出厂状态仍零出网：enabled 只能由用户保存/登录置 true）。
        buildConfigField("String", "SYNC_DEFAULT_SERVER_URL", buildConfigString(defaultSyncServerUrl))
        buildConfigField("String", "SYNC_DEFAULT_CERT_SHA256", buildConfigString(defaultSyncCertSha256))
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Generated notes can bind to a clean release tag without modifying its tracked source.
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/releaseNotesAssets"))

    buildTypes {
        debug {
            // 加 -PverifyBuild 时安装成并存的验证包（com.linguareader.app.verify），
            // 这样真机上已有的正式调试包（可能是别的调试签名）与其数据都不用动。
            if (project.hasProperty("verifyBuild")) {
                applicationIdSuffix = ".verify"
                versionNameSuffix = "-verify"
            }
        }
        release {
            // release 也认 -PverifyBuild：R8 + 资源裁剪是这个项目唯一没被真机验证过的
            // 构建路径，而验证时不能覆盖用户的正式包（签名不同装不上，卸载又会清掉
            // 真实书库）。给它同样的并存后缀，才可能把 release 包装上去挨个点一遍。
            if (project.hasProperty("verifyBuild")) {
                applicationIdSuffix = ".verify"
                versionNameSuffix = "-verify"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // The complete native-rendering suite was verified with a 2 GiB
            // worker. Keep one worker so CI memory use is bounded and repeatable.
            it.maxHeapSize = "2g"
            it.maxParallelForks = 1
            val environmentMode = providers.environmentVariable("UPDATE_VISUAL_BASELINE").getOrElse("")
            val propertyMode = providers.systemProperty("updateVisualBaseline").getOrElse("")
            val generating = environmentMode == "1" || propertyMode == "true"
            it.systemProperty("updateVisualBaseline", propertyMode)
            it.inputs.property("visualBaselineEnvironmentMode", environmentMode)
            it.inputs.property("visualBaselinePropertyMode", propertyMode)
            it.outputs.upToDateWhen { !generating }
            it.outputs.doNotCacheIf("Reference generation must actually execute") { generating }
        }
    }

    lint {
        // 源码只有一份，CI 只跑 debug 变体；release 再跑一遍纯属浪费额度。
        checkReleaseBuilds = false
        // error 级问题直接失败；warning 不升级为 error——本仓库还没做过整轮 lint
        // 清理，一上来全量升级会红几百条，反而没人看。清完再把 warningsAsErrors 打开。
        abortOnError = true
        warningsAsErrors = false
        // 报告落盘：CI 失败时作为 artifact 上传，本地可直接开 HTML 看。
        htmlReport = true
        xmlReport = true
        textReport = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.excludes += "META-INF/services/javax.annotation.processing.Processor"
    }
}

dependencies {
    // 跨端共享的纯逻辑（禁止 android.*/androidx.*，见 src/shared/README.md）。
    api(project(":shared"))

    implementation("com.tencent.tinker:tinker-android-lib:1.9.15.2")
    implementation("com.tencent.tinker:tinker-android-loader:1.9.15.2")
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:2.1.10")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("org.jsoup:jsoup:1.18.3")
    testImplementation("org.json:json:20240303")
    testImplementation("com.tom-roush:pdfbox-android:2.0.27.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    // Compose UI 测试搬到 JVM（P25）：
    // 4 个 UI 交互仪器测试原本只在 androidTest 里，需要设备 —— 而本项目长期无设备
    // （HypervisorPresent=False），它们一次都没跑过。Robolectric 支持 Compose 语义树，
    // 所以「文案在不在、能不能点、点了之后出现什么」这类断言可以搬到 JVM 上跑。
    //
    // 注意：这不替代设备验证 —— 手势、真实布局测量、WebView、insets 仍然只有设备能测。
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // 桌面迁移 M1：词典 SQL 双引擎对账用（DictionarySqlParityTest，不进 APK）
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.3")

    androidTestImplementation(platform("androidx.compose:compose-bom:2025.05.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}

// 补丁构建必须复用基础包的 R8 映射；无需引入依赖旧 AGP API 的 Gradle 插件。
providers.gradleProperty("hotfixMapping").orNull?.let { mapping ->
    val source = file(mapping)
    require(source.isFile) { "Missing base R8 mapping: $mapping" }
    val rules = layout.buildDirectory.file("hotfix/apply-mapping.pro").get().asFile
    rules.parentFile.mkdirs()
    rules.writeText("-applymapping '"+source.absolutePath.replace("\\", "/").replace("'", "\\'")+"'\n")
    android.buildTypes.getByName("release").proguardFile(rules)
}
