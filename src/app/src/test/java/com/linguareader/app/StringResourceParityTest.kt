package com.linguareader.app

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory

/**
 * `values/`（中文默认）与 `values-en/`（英文）全部 string/plurals 资源的全量对拍。
 *
 * 现有 [StringResourcesTest] 用 Robolectric 抽查少量文案能否取到/格式化；本测试不依赖
 * Android 运行时，直接解析 `src/main/res/values{,-en}/` 下的所有 `.xml`，守住文案资源的静态契约：
 *
 * 1. 六对资源文件在两个目录都存在；目录下所有 `.xml` 都会参与扫描（`colors.xml`、
 *    `themes.xml` 等非 string/plurals 资源自动忽略，额外新增的字符串文件也会参与比较）。
 *    支持 `<string>`、`<item type="string">` 与 `<plurals>`。
* 2. 同一语言内资源名（string 与 plurals 共用命名空间）跨全部文件不能重复；错误信息带文件与名称。
 * 3. 中英键集合完全一致，且每个键的资源类型一致（string 对 string、plurals 对 plurals）；
 *    六对必选文件逐文件比较 key 集合（同一文件在 zh/en 两侧的 key 集合必须一致）。
 * 4. 每个 string 的占位符一致：按 Java Formatter 语法解析 `%[参数序号$][flags][width][.precision]转换`
 *    （覆盖实际用到的 `%1$s`、`%1$d`、未编号的 `%d`、`%%`，以及 `%s`/`%d`/`%.1f` 等）。
 *    比较的是规范化 token 多重集：忽略占位符前后的译文文字、忽略 flags/width/precision 这类
 *    纯排版差异，但保留「显式参数序号（或未编号）+ 转换类型」，因此能抓到多/少占位符、
 *    `%1$s`→`%1$d` 类型变化、`%1$s`→`%2$s` 参数序号变化。
 *    - `%%` 是字面量百分号，不算参数占位符，但作为字面量 token 要求两侧数量一致；
 *      未构成合法格式说明符的零散 `%` 记为 `literal%` token，两侧一致时不误报。
 *    - `formatted="false"` 的 string 不是格式串，跳过该键的占位符比较（仍检查键/类型/重复）。
 * 5. 每个 plurals：中英两侧都必须有 `other` 形态（形态数量可不同，如中文只有 other、英文有 one/other）；
 *    两侧所有形态（含 `<item quantity=...>`）的占位符多重集必须与中文 `other` 一致，
 *    同时也就保证了同一键内各形态占位符一致；形态 quantity 重复或非法值也会报告。
 *    （若任一形态 `formatted="false"`，跳过该键的占位符比较以避免误报。）
 * 6. 键数量断言 `> 1000` 以防扫描失效，但不写死具体数字（P1 会继续新增文案）。
 *
 * 测试工作目录按 Gradle `:app` 单测的模块目录 `src/app` 约定（与本仓库其他读 `src/main` 的
 * 单测一致），因此路径写作 `src/main/res/values`。
 *
 * 后半部分是基于临时目录的 checker 自测，证明上述规则确实能抓住缺 key、占位符类型/序号变化、
 * string↔plurals 类型变化、plurals 形态问题、重复名、缺文件，以及额外 XML 文件参与扫描。
 */
class StringResourceParityTest {

    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `required resource files exist in both values and values-en`() {
        val zhDir = File("src/main/res/values")
        val enDir = File("src/main/res/values-en")
        val missing = buildList {
            for (fileName in REQUIRED_RESOURCE_FILES) {
                val zhFile = File(zhDir, fileName)
                val enFile = File(enDir, fileName)
                if (!zhFile.isFile) add(zhFile.path)
                if (!enFile.isFile) add(enFile.path)
            }
        }
        assertTrue(
            "六对文案资源文件必须齐全，缺少：\n" + missing.joinToString("\n") { "  - $it" },
            missing.isEmpty(),
        )
    }

    @Test
    fun `all string and plurals resources are in parity between zh and en`() {
        val zhDir = File("src/main/res/values")
        val enDir = File("src/main/res/values-en")
        assertTrue("中文资源目录不存在: ${zhDir.absolutePath}", zhDir.isDirectory)
        assertTrue("英文资源目录不存在: ${enDir.absolutePath}", enDir.isDirectory)

        val report = checkResourceParity(zhDir, enDir)
        assertTrue(
            "values/ 与 values-en/ 文案资源对拍失败（${report.violations.size} 处）：\n" +
                report.violations.joinToString("\n") { "  - $it" },
            report.violations.isEmpty(),
        )

        // 防空扫描：不写死具体数量（P1 期间会新增文案），只要求明显大于扫描失效时的规模。
        assertTrue(
            "中文键数量应 > $MIN_EXPECTED_KEYS（实际 ${report.zh.byName.size}，疑似扫描失效）",
            report.zh.byName.size > MIN_EXPECTED_KEYS,
        )
        assertTrue(
            "英文键数量应 > $MIN_EXPECTED_KEYS（实际 ${report.en.byName.size}，疑似扫描失效）",
            report.en.byName.size > MIN_EXPECTED_KEYS,
        )
        assertTrue(
            "中英文键数量应一致（中文=${report.zh.byName.size}，英文=${report.en.byName.size}）",
            report.zh.byName.size == report.en.byName.size,
        )
        assertTrue(
            "中文应至少扫描到一个 plurals 资源",
            report.zh.byName.values.any { it.type == ResourceType.PLURALS },
        )
        assertTrue(
            "英文应至少扫描到一个 plurals 资源",
            report.en.byName.values.any { it.type == ResourceType.PLURALS },
        )
        for (fileName in REQUIRED_RESOURCE_FILES) {
            assertTrue(
                "$fileName 在中文侧未解析到任何 string/plurals（疑似漏扫）",
                (report.zh.fileDeclarationCounts[fileName] ?: 0) > 0,
            )
            assertTrue(
                "$fileName 在英文侧未解析到任何 string/plurals（疑似漏扫）",
                (report.en.fileDeclarationCounts[fileName] ?: 0) > 0,
            )
        }
    }

    @Test
    fun `checker accepts a fixture that follows all parity rules`() {
        val (zhDir, enDir) = writeFixture()
        val report = checkResourceParity(zhDir, enDir)
        assertTrue(
            "符合规则的最小夹具不应报告问题，实际：${report.violations}",
            report.violations.isEmpty(),
        )
    }

    @Test
    fun `checker reports a key missing from english`() {
        val enXml = BASE_EN_XML.replace(
            "<string name=\"progress\">Done %1\$d%%</string>",
            "",
        )
        val (zhDir, enDir) = writeFixture(enStrings = enXml)
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告英文缺少 progress，实际：$violations",
            violations.any {
                "progress" in it && "英文缺失资源" in it && "中文 strings.xml" in it
            },
        )
    }

    @Test
    fun `checker reports a key missing from chinese`() {
        val zhXml = BASE_ZH_XML.replace(
            "<string name=\"progress\">完成 %1\$d%%</string>",
            "",
        )
        val (zhDir, enDir) = writeFixture(zhStrings = zhXml)
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告中文缺少 progress，实际：$violations",
            violations.any {
                "progress" in it && "中文缺失资源" in it && "英文 strings.xml" in it
            },
        )
    }

    @Test
    fun `checker reports string changed to plurals on one side`() {
        val enXml = BASE_EN_XML.replace(
            "<string name=\"greeting\">Hello %1\$s, %2\$d items</string>",
            "<plurals name=\"greeting\">" +
                "<item quantity=\"one\">Hello %1\$s, %2\$d item</item>" +
                "<item quantity=\"other\">Hello %1\$s, %2\$d items</item>" +
                "</plurals>",
        )
        val (zhDir, enDir) = writeFixture(enStrings = enXml)
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告 greeting 的 string↔plurals 类型不一致，实际：$violations",
            violations.any {
                "资源类型不一致" in it && "greeting" in it &&
                    "中文=string" in it && "英文=plurals" in it
            },
        )
    }

    @Test
    fun `checker reports placeholder type change from s to d`() {
        val enXml = BASE_EN_XML.replace(
            "Hello %1\$s, %2\$d items",
            "Hello %1\$d, %2\$d items",
        )
        val (zhDir, enDir) = writeFixture(enStrings = enXml)
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告 greeting 的 %1\$s→%1\$d 类型变化，实际：$violations",
            violations.any {
                "字符串占位符不一致" in it && "greeting" in it &&
                    "%1\$s" in it && "%1\$d" in it
            },
        )
    }

    @Test
    fun `checker reports placeholder argument index change`() {
        val enXml = BASE_EN_XML.replace(
            "<string name=\"progress\">Done %1\$d%%</string>",
            "<string name=\"progress\">Done %2\$d%%</string>",
        )
        val (zhDir, enDir) = writeFixture(enStrings = enXml)
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告 progress 的 %1\$d→%2\$d 参数序号变化，实际：$violations",
            violations.any {
                "字符串占位符不一致" in it && "progress" in it &&
                    "%1\$d" in it && "%2\$d" in it && "%%" in it
            },
        )
    }

    @Test
    fun `checker reports extra and missing placeholders`() {
        val extraXml = BASE_EN_XML.replace(
            "Hello %1\$s, %2\$d items",
            "Hello %1\$s, %2\$d items %3\$s",
        )
        val (zhDirExtra, enDirExtra) = writeFixture(enStrings = extraXml)
        val extraViolations = checkResourceParity(zhDirExtra, enDirExtra).violations
        assertTrue(
            "应报告 greeting 多出 %3\$s，实际：$extraViolations",
            extraViolations.any {
                "字符串占位符不一致" in it && "greeting" in it && "%3\$s" in it
            },
        )

        val missingXml = BASE_EN_XML.replace(
            "Hello %1\$s, %2\$d items",
            "Hello %1\$s items",
        )
        val (zhDirMissing, enDirMissing) = writeFixture(enStrings = missingXml)
        val missingViolations = checkResourceParity(zhDirMissing, enDirMissing).violations
        assertTrue(
            "应报告 greeting 少了 %2\$d，实际：$missingViolations",
            missingViolations.any {
                "字符串占位符不一致" in it && "greeting" in it &&
                    "%1\$s" in it && "%2\$d" in it
            },
        )
    }

    @Test
    fun `checker reports literal percent mismatch`() {
        val enXml = BASE_EN_XML.replace(
            "<string name=\"progress\">Done %1\$d%%</string>",
            "<string name=\"progress\">Done %1\$d%</string>",
        )
        val (zhDir, enDir) = writeFixture(enStrings = enXml)
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告 progress 的 %% 与零散 % 不一致，实际：$violations",
            violations.any {
                "字符串占位符不一致" in it && "progress" in it &&
                    "literal%" in it && "%%" in it
            },
        )
    }

    @Test
    fun `checker reports plurals form placeholder mismatch`() {
        val enXml = BASE_EN_XML.replace(
            "<item quantity=\"one\">%1\$d book</item>",
            "<item quantity=\"one\">%1\$s book</item>",
        )
        val (zhDir, enDir) = writeFixture(enStrings = enXml)
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告 book_count 英文 one 形态的占位符不一致，实际：$violations",
            violations.any {
                "plurals 占位符不一致" in it && "book_count" in it &&
                    "quantity=one" in it && "%1\$s" in it && "%1\$d" in it
            },
        )
    }

    @Test
    fun `checker reports plurals missing other form`() {
        val enXml = BASE_EN_XML.replace(
            "<item quantity=\"other\">%1\$d books</item>",
            "",
        )
        val (zhDirEn, enDirEn) = writeFixture(enStrings = enXml)
        val enViolations = checkResourceParity(zhDirEn, enDirEn).violations
        assertTrue(
            "应报告英文 book_count 缺 other，实际：$enViolations",
            enViolations.any {
                "plurals 缺少 other 形态" in it && "book_count" in it && "英文" in it
            },
        )

        val zhXml = BASE_ZH_XML.replace(
            "<item quantity=\"other\">%1\$d 本书</item>",
            "",
        )
        val (zhDirZh, enDirZh) = writeFixture(zhStrings = zhXml)
        val zhViolations = checkResourceParity(zhDirZh, enDirZh).violations
        assertTrue(
            "应报告中文 book_count 缺 other，实际：$zhViolations",
            zhViolations.any {
                "plurals 缺少 other 形态" in it && "book_count" in it && "中文" in it
            },
        )
    }

    @Test
    fun `checker reports duplicate resource name across files`() {
        val duplicateXml = "<resources><string name=\"progress\">完成 %1\$d%%</string></resources>"
        val (zhDir, enDir) = writeFixture(zhFiles = mapOf("prosody.xml" to duplicateXml))
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告 progress 在 prosody.xml 与 strings.xml 重复，实际：$violations",
            violations.any {
                "资源名重复" in it && "progress" in it &&
                    "prosody.xml" in it && "strings.xml" in it
            },
        )
    }

    @Test
    fun `checker reports missing required resource file`() {
        val (zhDir, enDir) = writeFixture(
            omitZhFiles = setOf("pack_voice.xml"),
            omitEnFiles = setOf("prosody.xml"),
        )
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "应报告中文缺 pack_voice.xml，实际：$violations",
            violations.any { "缺少中文资源文件" in it && "values/pack_voice.xml" in it },
        )
        assertTrue(
            "应报告英文缺 prosody.xml，实际：$violations",
            violations.any { "缺少英文资源文件" in it && "values-en/prosody.xml" in it },
        )
    }

    @Test
    fun `checker includes extra xml files in comparison`() {
        val extraXml = "<resources><string name=\"extra_only\">仅中文</string></resources>"
        val (zhDir, enDir) = writeFixture(zhFiles = mapOf("extra_strings.xml" to extraXml))
        val violations = checkResourceParity(zhDir, enDir).violations
        assertTrue(
            "额外文件中的 extra_only 也应参与键集合对拍，实际：$violations",
            violations.any {
                "英文缺失资源" in it && "extra_only" in it && "extra_strings.xml" in it
            },
        )
    }

    private fun writeFixture(
        zhStrings: String = BASE_ZH_XML,
        enStrings: String = BASE_EN_XML,
        zhFiles: Map<String, String> = emptyMap(),
        enFiles: Map<String, String> = emptyMap(),
        omitZhFiles: Set<String> = emptySet(),
        omitEnFiles: Set<String> = emptySet(),
    ): Pair<File, File> {
        val zhDir = temporary.newFolder()
        val enDir = temporary.newFolder()
        writeLanguageDir(zhDir, zhStrings, zhFiles, omitZhFiles)
        writeLanguageDir(enDir, enStrings, enFiles, omitEnFiles)
        return zhDir to enDir
    }

    private fun writeLanguageDir(
        dir: File,
        stringsXml: String,
        extras: Map<String, String>,
        omit: Set<String>,
    ) {
        for (fileName in REQUIRED_RESOURCE_FILES) {
            if (fileName in omit) continue
            val content = when {
                fileName == "strings.xml" -> stringsXml
                fileName in extras -> extras.getValue(fileName)
                else -> "<resources />\n"
            }
            File(dir, fileName).writeText(content)
        }
        for ((fileName, content) in extras) {
            if (fileName !in REQUIRED_RESOURCE_FILES) {
                File(dir, fileName).writeText(content)
            }
        }
    }
}

private val REQUIRED_RESOURCE_FILES = listOf(
    "strings.xml",
    "pack_center_strings.xml",
    "pack_playback_strings.xml",
    "pack_voice.xml",
    "prosody.xml",
    "release_history.xml",
)

private const val MIN_EXPECTED_KEYS = 1000

private val PLURAL_QUANTITIES = setOf("zero", "one", "two", "few", "many", "other")

private const val LITERAL_PERCENT_TOKEN = "literal%"

/**
 * Java Formatter 占位符：`%[argument_index$][flags][width][.precision]conversion`。
 * `%%` 也会被匹配（conversion = `%`）；`[tT][a-zA-Z]` 覆盖 `%tY` 这类日期时间后缀。
 */
private val FORMAT_SPECIFIER = Regex("""%(?:(\d+)[$])?([-#+ 0,(<]*)(\d+)?(\.\d+)?([tT][a-zA-Z]|[a-zA-Z%])""")

private val BASE_ZH_XML = listOf(
    "<resources>",
    "    <string name=\"greeting\">你好 %1\$s，共 %2\$d 项</string>",
    "    <string name=\"progress\">完成 %1\$d%%</string>",
    "    <plurals name=\"book_count\">",
    "        <item quantity=\"other\">%1\$d 本书</item>",
    "    </plurals>",
    "</resources>",
).joinToString("\n")

private val BASE_EN_XML = listOf(
    "<resources>",
    "    <string name=\"greeting\">Hello %1\$s, %2\$d items</string>",
    "    <string name=\"progress\">Done %1\$d%%</string>",
    "    <plurals name=\"book_count\">",
    "        <item quantity=\"one\">%1\$d book</item>",
    "        <item quantity=\"other\">%1\$d books</item>",
    "    </plurals>",
    "</resources>",
).joinToString("\n")

private enum class ResourceType(val label: String) {
    STRING("string"),
    PLURALS("plurals"),
}

private data class PluralForm(
    val quantity: String,
    val text: String,
    val formatted: Boolean,
)

private data class ResourceDecl(
    val type: ResourceType,
    val name: String,
    val file: String,
    val formatted: Boolean,
    val text: String,
    val forms: List<PluralForm>,
)

private data class LanguageScan(
    val byName: Map<String, ResourceDecl>,
    val fileDeclarationCounts: Map<String, Int>,
    val fileKeys: Map<String, Set<String>>,
)

private data class ParityReport(
    val violations: List<String>,
    val zh: LanguageScan,
    val en: LanguageScan,
)

private fun newSecureDocumentBuilder(): DocumentBuilder {
    val factory = DocumentBuilderFactory.newInstance().apply {
        // 文案 XML 不允许 DTD/外部实体；与仓库其他 XML 守卫测试保持同一安全基线。
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        // 用属性名字符串而不是 XMLConstants.ACCESS_EXTERNAL_*：:app 单测编译期用的是
        // android.jar，那里没有这两个常量；运行期是 JDK，属性名按 JAXP 规范生效。
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        isXIncludeAware = false
        isExpandEntityReferences = false
        isNamespaceAware = false
    }
    return factory.newDocumentBuilder()
}

private fun checkResourceParity(zhDir: File, enDir: File): ParityReport {
    val violations = mutableListOf<String>()
    for (fileName in REQUIRED_RESOURCE_FILES) {
        if (!File(zhDir, fileName).isFile) {
            violations += "缺少中文资源文件: values/$fileName（${File(zhDir, fileName).path}）"
        }
        if (!File(enDir, fileName).isFile) {
            violations += "缺少英文资源文件: values-en/$fileName（${File(enDir, fileName).path}）"
        }
    }
    val zh = loadLanguage(zhDir, "zh", violations)
    val en = loadLanguage(enDir, "en", violations)
    for (fileName in (zh.fileKeys.keys + en.fileKeys.keys).sorted()) {
        val zhKeys = zh.fileKeys[fileName].orEmpty()
        val enKeys = en.fileKeys[fileName].orEmpty()
        if (zhKeys != enKeys) {
            violations += "文件键集合不一致: $fileName" +
                "（仅中文=${zhKeys - enKeys}，仅英文=${enKeys - zhKeys}）"
        }
    }
    for (name in (zh.byName.keys + en.byName.keys).sorted()) {
        val zhDecl = zh.byName[name]
        val enDecl = en.byName[name]
        when {
            zhDecl != null && enDecl == null ->
                violations += "中文有、英文缺失资源: $name（中文 ${zhDecl.file}）"
            zhDecl == null && enDecl != null ->
                violations += "英文有、中文缺失资源: $name（英文 ${enDecl.file}）"
            zhDecl != null && enDecl != null -> {
                if (zhDecl.type != enDecl.type) {
                    violations += "资源类型不一致: $name（中文=${zhDecl.type.label}@${zhDecl.file}，" +
                        "英文=${enDecl.type.label}@${enDecl.file}）"
                } else {
                    when (zhDecl.type) {
                        ResourceType.STRING -> checkStringPlaceholders(name, zhDecl, enDecl, violations)
                        ResourceType.PLURALS -> checkPlurals(name, zhDecl, enDecl, violations)
                    }
                }
            }
            else -> Unit
        }
    }
    return ParityReport(violations, zh, en)
}

private fun loadLanguage(
    dir: File,
    language: String,
    violations: MutableList<String>,
): LanguageScan {
    if (!dir.isDirectory) {
        violations += "[$language] 资源目录不存在: ${dir.path}"
        return LanguageScan(emptyMap(), emptyMap(), emptyMap())
    }
    val xmlFiles = dir.listFiles { file -> file.isFile && file.extension == "xml" }
        ?.sortedBy { it.name }
        .orEmpty()
    if (xmlFiles.isEmpty()) {
        violations += "[$language] 资源目录下没有 .xml 文件: ${dir.path}"
        return LanguageScan(emptyMap(), emptyMap(), emptyMap())
    }
    val declarations = mutableListOf<ResourceDecl>()
    val fileDeclarationCounts = mutableMapOf<String, Int>()
    val fileKeys = mutableMapOf<String, Set<String>>()
    for (file in xmlFiles) {
        val parsed = parseResourceXml(file, language, violations)
        fileDeclarationCounts[file.name] = parsed.size
        fileKeys[file.name] = parsed.mapTo(mutableSetOf()) { it.name }
        for (decl in parsed) {
            if (decl.name.isBlank()) {
                violations += "[$language] ${file.name} 中存在缺少 name 的 ${decl.type.label} 资源"
            }
            declarations += decl
        }
    }
    val grouped = declarations.groupBy { it.name }
    val byName = linkedMapOf<String, ResourceDecl>()
    for (name in grouped.keys.sorted()) {
        val duplicates = grouped.getValue(name)
        if (duplicates.size > 1) {
            val locations = duplicates.joinToString("、") { "${it.type.label}@${it.file}" }
            violations += "[$language] 资源名重复: $name（$locations）"
        }
        byName[name] = duplicates.first()
    }
    return LanguageScan(byName, fileDeclarationCounts, fileKeys)
}

private fun parseResourceXml(
    file: File,
    language: String,
    violations: MutableList<String>,
): List<ResourceDecl> {
    val document: Document = try {
        newSecureDocumentBuilder().parse(file)
    } catch (e: Exception) {
        violations += "[$language] 解析 XML 失败: ${file.name}: ${e.message ?: e.javaClass.simpleName}"
        return emptyList()
    }
    val root = document.documentElement
    if (root == null) {
        violations += "[$language] XML 缺少根节点: ${file.name}"
        return emptyList()
    }
    val declarations = mutableListOf<ResourceDecl>()
    val children = root.childNodes
    for (i in 0 until children.length) {
        val element = children.item(i) as? Element ?: continue
        when {
            element.tagName == "string" -> declarations += parseStringElement(element, file.name)
            element.tagName == "item" && element.getAttribute("type") == "string" ->
                declarations += parseStringElement(element, file.name)
            element.tagName == "plurals" -> declarations += parsePluralsElement(element, file.name)
            else -> Unit
        }
    }
    return declarations
}

private fun parseStringElement(element: Element, fileName: String): ResourceDecl = ResourceDecl(
    type = ResourceType.STRING,
    name = element.getAttribute("name"),
    file = fileName,
    formatted = element.getAttribute("formatted") != "false",
    text = element.textContent ?: "",
    forms = emptyList(),
)

private fun parsePluralsElement(element: Element, fileName: String): ResourceDecl {
    val forms = mutableListOf<PluralForm>()
    val children = element.childNodes
    for (i in 0 until children.length) {
        val item = children.item(i) as? Element ?: continue
        if (item.tagName != "item") continue
        forms += PluralForm(
            quantity = item.getAttribute("quantity"),
            text = item.textContent ?: "",
            formatted = item.getAttribute("formatted") != "false",
        )
    }
    return ResourceDecl(
        type = ResourceType.PLURALS,
        name = element.getAttribute("name"),
        file = fileName,
        formatted = element.getAttribute("formatted") != "false",
        text = "",
        forms = forms,
    )
}

private fun checkStringPlaceholders(
    name: String,
    zh: ResourceDecl,
    en: ResourceDecl,
    violations: MutableList<String>,
) {
    // formatted="false" 不是格式串，% 只是字面量；当前资源没有该属性，未来出现时避免误报。
    if (!zh.formatted || !en.formatted) return
    val zhTokens = placeholderTokens(zh.text)
    val enTokens = placeholderTokens(en.text)
    if (zhTokens != enTokens) {
        violations += "字符串占位符不一致: $name（中文 ${zh.file}，英文 ${en.file}）" +
            " 中文=${formatTokens(zhTokens)} 英文=${formatTokens(enTokens)}"
    }
}

private fun checkPlurals(
    name: String,
    zh: ResourceDecl,
    en: ResourceDecl,
    violations: MutableList<String>,
) {
    for ((language, decl) in listOf("中文" to zh, "英文" to en)) {
        val quantities = decl.forms.map { it.quantity }
        val duplicated = quantities.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.sorted()
        if (duplicated.isNotEmpty()) {
            violations += "plurals 形态重复: $name（$language ${decl.file}）" +
                "quantity=${duplicated.joinToString(",")}"
        }
        val invalid = quantities.filter { it !in PLURAL_QUANTITIES }.distinct()
        if (invalid.isNotEmpty()) {
            violations += "plurals 形态非法: $name（$language ${decl.file}）" +
                "quantity=${invalid.joinToString(",")}"
        }
        if ("other" !in quantities) {
            val existing = quantities.joinToString(",").ifEmpty { "无" }
            violations += "plurals 缺少 other 形态: $name（$language ${decl.file}，现有=$existing）"
        }
    }
    val allFormatted = zh.formatted && en.formatted &&
        zh.forms.all { it.formatted } && en.forms.all { it.formatted }
    if (!allFormatted) return
    val (referenceLanguage, referenceForm) =
        zh.forms.firstOrNull { it.quantity == "other" }?.let { "中文" to it }
            ?: en.forms.firstOrNull { it.quantity == "other" }?.let { "英文" to it }
            ?: zh.forms.firstOrNull()?.let { "中文" to it }
            ?: en.forms.firstOrNull()?.let { "英文" to it }
            ?: return
    val referenceTokens = placeholderTokens(referenceForm.text)
    val referenceLabel = "$referenceLanguage quantity=${referenceForm.quantity}"
    for ((language, decl) in listOf("中文" to zh, "英文" to en)) {
        for (form in decl.forms) {
            val formTokens = placeholderTokens(form.text)
            if (formTokens != referenceTokens) {
                violations += "plurals 占位符不一致: $name" +
                    "（$language quantity=${form.quantity}，${decl.file}；" +
                    "参考 $referenceLabel=${formatTokens(referenceTokens)}，" +
                    "实际=${formatTokens(formTokens)}）"
            }
        }
    }
}

/**
 * 把文本解析成「占位符/字面量百分号 token 多重集」。
 *
 * - 保留显式参数序号（`%1$s` → `%1$s`）与转换类型；未编号（`%d`）保持未编号，不与 `%1$d` 混同。
 * - 忽略 flags/width/precision 等纯排版差异；占位符出现顺序也不影响比较（译文可换语序）。
 * - `%%` 记为 `%%`（字面量，不是参数）；`%n` 记为 `%n`；不构成合法说明符的 `%` 记为 `literal%`。
 */
private fun placeholderTokens(text: String): Map<String, Int> {
    val tokens = mutableMapOf<String, Int>()
    fun add(token: String) {
        tokens[token] = (tokens[token] ?: 0) + 1
    }
    var cursor = 0
    for (match in FORMAT_SPECIFIER.findAll(text)) {
        for (index in cursor until match.range.first) {
            if (text[index] == '%') add(LITERAL_PERCENT_TOKEN)
        }
        val argumentIndex = match.groupValues[1]
        val flags = match.groupValues[2]
        val conversion = match.groupValues[5]
        when (conversion) {
            "%" -> add("%%")
            "n" -> add("%n")
            else -> {
                val relative = if ('<' in flags) "<" else ""
                val indexPrefix = if (argumentIndex.isEmpty()) "" else argumentIndex + '$'
                add("%$indexPrefix$relative$conversion")
            }
        }
        cursor = match.range.last + 1
    }
    for (index in cursor until text.length) {
        if (text[index] == '%') add(LITERAL_PERCENT_TOKEN)
    }
    return tokens
}

private fun formatTokens(tokens: Map<String, Int>): String =
    if (tokens.isEmpty()) {
        "无"
    } else {
        tokens.toSortedMap().entries.joinToString("、") { (token, count) ->
            if (count == 1) token else "$token×$count"
        }
    }
