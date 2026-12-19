plugins {
    id("com.android.application") version "8.9.1" apply false
    id("org.jetbrains.kotlin.android") version "2.1.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.10" apply false
    // :shared 是纯 JVM 库（Android 与未来的桌面壳共同依赖）
    id("org.jetbrains.kotlin.jvm") version "2.1.10" apply false
    // 桌面 UI：Compose Multiplatform Desktop（M2 起，纯 JVM 模块可直接套用）
    id("org.jetbrains.compose") version "1.9.3" apply false
}

// Windows may treat tools launched from the checkout differently from local executables.
// Allow WiX and the packaged app to use the same local build tree as a standalone JDK.
// Keep Android, shared, and JVM test outputs in their usual locations.
if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
    providers.gradleProperty("lrWindowsBuildRoot").orNull?.let { path ->
        val localRoot = File(path)
        require(localRoot.isAbsolute) { "lrWindowsBuildRoot must be an absolute path" }
        layout.buildDirectory.set(localRoot.resolve("root"))
    }
}
