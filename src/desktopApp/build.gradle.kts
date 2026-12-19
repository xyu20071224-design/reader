import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":shared"))

    // Compose Desktop UI（M2 起）：currentOs 只拉 Windows 运行时，别换成 universal。
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

    // :shared 里的 org.json / coroutines 是 compileOnly（Android 侧由平台与 lifecycle 提供），
    // 桌面没有 android.jar，所以运行时得由本模块补齐 —— 版本与 :app 在用的一致。
    // 刀5 起 DesktopAppContext 自己也编译期用 org.json（叶子模块，无撞类风险），升为 implementation。
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    // :shared 的 EPUB/FB2 导入器仅 compileOnly；桌面必须显式提供解析器运行时。
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("org.apache.pdfbox:pdfbox:3.0.8")

    // 桌面听书：JVM 无内置 MP3 解码，mp3spi（JavaZoom）提供 SPI，javax.sound 直接吃 MP3。
    implementation("com.googlecode.soundlibs:mp3spi:1.9.5.4")

    // 桌面阅读器（M4，路线 B）：jcefmaven 引导 CEF/Chromium，运行时按需下载浏览器内核。
    implementation("me.friwi:jcefmaven:146.0.10")

    // 词典/译本记忆的只读驱动（M1 验证目标）
    implementation("org.xerial:sqlite-jdbc:3.46.1.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:2.1.10")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
}

// M2 起默认入口是桌面 UI 主程序；探针用 -PmainClass=... 切换（配置期读取）。
// compose.desktop.application 同时提供 run（带 JCEF 的 JetBrains Runtime，JCEF 阅读器必需）
// 与 packageAppImage / packageDistributionForCurrentOS（M5 打包）。
// 注意：jpackage 的 @args 文件按系统码表（GBK）解码，元数据必须是 ASCII，否则 "Input length = 1"。
// jpackage 只能为**构建机所在 OS** 打包，所以目标格式按宿主 OS 选择。
// 选择依据（2026-09-20 实测）：
// - Linux：AppImage 在这个 Compose/JDK 组合下只落 app-image 目录、不产出 .AppImage
//   （jpackage 日志 "Input length = 1"），故不列为目标格式；Deb 需要宿主有 dpkg-deb
//   （开发机没有、GitHub ubuntu-latest 有）。app-image（createDistributable）三平台都可用，
//   始终作为可分发产物之一。
// - Windows：Exe 和 Msi 都需要 WiX。Compose 会为打包任务准备 WiX。
// - macOS：Dmg。
// 三平台产物必须由对应 OS（或对应 CI runner）构建，见 .github/workflows/platform-build.yml。
val hostOs = System.getProperty("os.name").lowercase()
val desktopFormats = when {
    hostOs.contains("win") -> listOf(TargetFormat.Exe)
    hostOs.contains("mac") || hostOs.contains("darwin") -> listOf(TargetFormat.Dmg)
    else -> listOf(TargetFormat.Deb)
}

compose.desktop.application {
    mainClass = providers.gradleProperty("mainClass")
        .orElse("com.linguareader.desktop.LinguaReaderAppKt")
        .get()
    nativeDistributions {
        if (hostOs.startsWith("windows")) {
            providers.gradleProperty("lrWindowsBuildRoot").orNull?.let { path ->
                outputBaseDir.set(File(path, "compose"))
            }
        }
        targetFormats(*desktopFormats.toTypedArray())
        modules("java.sql") // Required by SQLite JDBC in the packaged runtime.
        packageName = "LinguaReader"
        packageVersion = "1.0.0"
        description = "LinguaReader Desktop"
        vendor = "LinguaReader"
        macOS {
            bundleID = "com.linguareader.desktop"
        }
    }
}

// Separate from ordinary offline unit tests. The caller supplies the verified SQLite file.
tasks.register<JavaExec>("checkReaderDictionary") {
    dependsOn("testClasses")
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.linguareader.desktop.DesktopDictionaryLookupTestKt")
    doFirst { args(requireNotNull(System.getenv("LR_ACCEPTANCE_DICT")) { "LR_ACCEPTANCE_DICT required" }) }
}
