package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linguareader.shared.ai.AiProtocol
import com.linguareader.shared.ai.AiProviderProfile
import com.linguareader.shared.ai.AiTranslators
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.ai.ReadingExplanationAttribution
import com.linguareader.shared.ai.ReadingExplanationDefaults
import com.linguareader.shared.ai.ReadingExplanationDomain
import com.linguareader.shared.ai.ReadingExplanationItem
import com.linguareader.shared.ai.ReadingExplanationMaterial
import com.linguareader.shared.ai.ReadingExplanationMaterialRole
import com.linguareader.shared.ai.ReadingExplanationPolicy
import com.linguareader.shared.ai.ReadingExplanationRecord
import com.linguareader.shared.ai.ReadingExplanationResult
import com.linguareader.shared.ai.ReadingExplanationStore
import com.linguareader.shared.ai.ReadingPassageWorkflow
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.text.DateFormat
import java.util.Date
import javax.swing.SwingUtilities

/** Desktop keeps its provider preferences separate from the Android AI switch. */
@Composable
internal fun DesktopExplanationDialog(
    book: Book,
    anchor: ReadingExplanationAnchor,
    store: ReadingExplanationStore,
    prefs: PreferencesStore,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var loaded by remember(book.id) { mutableStateOf(false) }
    var busy by remember(book.id) { mutableStateOf(false) }
    var status by remember(book.id) { mutableStateOf("") }
    var materials by remember(book.id) { mutableStateOf<List<ReadingExplanationMaterial>>(emptyList()) }
    var history by remember(book.id) { mutableStateOf<List<ReadingExplanationRecord>>(emptyList()) }
    var result by remember(anchor) { mutableStateOf<ReadingExplanationResult?>(null) }
    var target by remember(anchor) { mutableStateOf(anchor) }
    var showOriginal by remember(target) { mutableStateOf(false) }
    var question by remember(anchor) { mutableStateOf("") }
    var earlierQuestions by remember(anchor) { mutableStateOf<List<String>>(emptyList()) }
    var domain by remember { mutableStateOf(ReadingExplanationDomain.CLASSICAL) }
    var policy by remember { mutableStateOf(ReadingExplanationPolicy.MATERIALS_FIRST) }
    var detail by remember { mutableStateOf("medium") }
    var allowInference by remember(anchor) { mutableStateOf(false) }
    var bookContext by remember(book.id) { mutableStateOf("") }
    var provider by remember { mutableStateOf(DesktopExplanationProviderSettings()) }
    // No persistence path ever receives this field; closing the dialog drops the session key.
    var apiKey by remember { mutableStateOf("") }
    var showProvider by remember { mutableStateOf(false) }
    var showMaterials by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var temporaryDetail by remember(result) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var sourceDetails by remember(result) { mutableStateOf<Set<String>>(emptySet()) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var materialName by remember { mutableStateOf("") }
    var materialAuthor by remember { mutableStateOf("") }
    var materialVersion by remember { mutableStateOf("") }
    var materialText by remember { mutableStateOf("") }
    var materialRole by remember { mutableStateOf(ReadingExplanationMaterialRole.DESIGNATED) }
    val sourceKinds = listOf("original" to "原作或作者自释", "interpreter" to "解释者评论", "background" to "背景资料")
    var materialKind by remember { mutableStateOf("interpreter") }
    var materialParagraphs by remember { mutableStateOf("") }
    var pendingRemoval by remember { mutableStateOf<ReadingExplanationMaterial?>(null) }

    LaunchedEffect(book.id, store, prefs) {
        try {
            val initial = withContext(Dispatchers.IO) {
                Triple(store.materials(book.id), store.history(book.id), store.defaults()) to
                    DesktopExplanationProviderSettings.fromJson(prefs.getString("provider"))
            }
            materials = initial.first.first
            history = initial.first.second
            domain = initial.first.third.domain
            policy = initial.first.third.materialPolicy
            detail = initial.first.third.detailLevel.takeIf { it in DETAIL_LEVELS } ?: "medium"
            provider = initial.second
            result = history.firstOrNull { it.result.anchor == anchor }?.result
            status = if (result != null) "已载入此选区的历史版本；重新生成会保留旧版。" else "尚未生成，可先配置材料或查看离线原文。"
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            status = "读取解释设置或历史失败；请关闭后重试。"
        } finally {
            loaded = true
        }
    }

    fun updateMaterials(onSaved: (() -> Unit)? = null, action: () -> List<ReadingExplanationMaterial>) {
        scope.launch {
            busy = true
            try {
                materials = withContext(Dispatchers.IO) { action() }
                onSaved?.invoke()
                status = "材料已保存。"
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                status = "材料保存失败，请重试。"
            } finally {
                busy = false
            }
        }
    }

    fun generate() {
        if (!loaded || busy) return
        val frozenTarget = target
        val frozenQuestion = question
        val frozenDomain = domain
        val frozenPolicy = policy
        val permission = allowInference && frozenDomain == ReadingExplanationDomain.PHILOSOPHY
        val frozenPrevious = (earlierQuestions + listOfNotNull(result?.question?.takeIf { it.isNotBlank() })).distinct().takeLast(4)
        val frozenProvider = provider
        val frozenKey = apiKey
        val frozenContext = bookContext
        // Permission is consumed by this request, even if it fails or falls back offline.
        allowInference = false
        busy = true
        status = if (frozenProvider.enabled) "正在生成完整解释，短、中、详会同时返回。" else "正在整理离线原文证据。"
        scope.launch {
            try {
                val validProvider = frozenProvider.enabled && runCatching { frozenProvider.validate() }.isSuccess
                val client = if (!validProvider) null else AiTranslators.forProvider(
                    AiProviderProfile(
                        id = "desktop-reading-explanation", name = "阅读解释服务",
                        baseUrl = frozenProvider.baseUrl.trim(), model = frozenProvider.model.trim(),
                        protocol = frozenProvider.protocol, apiKey = frozenKey
                    )
                )
                val generated = ReadingPassageWorkflow.generate(
                    book = book, anchor = frozenTarget, question = frozenQuestion, domain = frozenDomain,
                    materialPolicy = frozenPolicy, allowInference = permission, previousQuestions = frozenPrevious,
                    bookContext = frozenContext, store = store, client = client,
                    offlineReason = if (frozenProvider.enabled && !validProvider)
                        "AI 服务配置无效；仅展示原文证据。请修正服务地址和模型后重试，或关闭窗口继续阅读。"
                    else "联网解释未启用；仅展示原文证据，未生成 AI 解释。",
                    failureReason = "AI 连接失败、超时或输出无法验证；仅展示原文证据，请重试。"
                )
                result = generated
                earlierQuestions = frozenPrevious
                history = withContext(Dispatchers.IO) { store.history(book.id) }
                status = when {
                    !generated.generatedByAi -> "当前为离线原文摘录，可配置后重试。"
                    generated.items.isEmpty() -> "未得到可核验解释，请查看缺口并补充材料。"
                    else -> "解释已生成并保存为新版本；展开详略不会再次联网。"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "解释生成或保存失败；请检查服务地址、模型与本次密钥后重试。"
            } finally {
                busy = false
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 960.dp).fillMaxWidth(0.94f).heightIn(max = 820.dp), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("阅读解释", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                if (busy || !loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(book.title, fontWeight = FontWeight.Bold)
                    Text(anchorDescription(book, target), style = MaterialTheme.typography.labelMedium)
                    SelectionContainer {
                        Text(target.originalText, maxLines = if (showOriginal) Int.MAX_VALUE else if (detail == "short") 3 else 6,
                            overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { showOriginal = !showOriginal }) { Text(if (showOriginal) "收起原选区" else "展开原选区") }
                    if (target != anchor) TextButton(enabled = !busy, onClick = {
                        target = anchor; result = null; question = ""; earlierQuestions = emptyList(); allowInference = false
                    }) { Text("回到当前阅读选区") }
                    HorizontalDivider()
                    ExplanationChoices("领域", listOf(ReadingExplanationDomain.CLASSICAL to "文言文", ReadingExplanationDomain.PHILOSOPHY to "哲学"), domain, !busy) {
                        domain = it; allowInference = false
                    }
                    ExplanationChoices("材料范围", listOf(ReadingExplanationPolicy.MATERIALS_ONLY to "只用指定材料", ReadingExplanationPolicy.MATERIALS_FIRST to "指定优先，允许文献补充"), policy, !busy) { policy = it }
                    Text("两种范围都保留本书原文；无文献证据的内容只报告缺口。", style = MaterialTheme.typography.bodySmall)
                    ExplanationChoices("默认详略", DETAIL_LEVELS.entries.map { it.key to it.value }, detail, !busy) { detail = it }
                    TextButton(enabled = loaded && !busy, onClick = {
                        val defaults = ReadingExplanationDefaults(detailLevel = detail, domain = domain, materialPolicy = policy)
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.saveDefaults(defaults) }
                                status = "默认详略与解释偏好已保存。"
                            } catch (failure: Exception) {
                                if (failure is CancellationException) throw failure
                                status = "默认偏好保存失败。"
                            }
                        }
                    }) { Text("保存为默认偏好") }
                    if (domain == ReadingExplanationDomain.PHILOSOPHY) {
                        Row {
                            Checkbox(checked = allowInference, enabled = !busy, onCheckedChange = { allowInference = it })
                            Text("仅为下一次请求授权 AI 推论（须有引文并说明超出原文的步骤）", Modifier.padding(top = 12.dp))
                        }
                    }
                    OutlinedTextField(question, { question = it.take(2000) }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("问题或追问（可留空）") }, minLines = 2, maxLines = 4)
                    OutlinedTextField(bookContext, { bookContext = it.take(1800) }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("手动书级语境（可选，仅辅助选词和定位）") }, maxLines = 3)
                    Text("桌面未自动生成开书 AI 档案；这里只使用你手动填写的辅助语境，不作为解释证据。", style = MaterialTheme.typography.bodySmall)
                    Text("点击生成或追问时，将选段、书中相关段落（可跨章）、问题及必要的追问上下文、手动辅助语境，以及被所选策略允许的资料摘录发送给已配置的 AI 服务。解释与引用来源快照保存在本机，可离线复看。", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = loaded && !busy, onClick = ::generate) {
                            Text(if (!provider.enabled) "查看离线原文" else if (result == null) "生成解释" else "重新生成 / 追问")
                        }
                        OutlinedButton(onClick = { showMaterials = !showMaterials }, enabled = !busy) { Text("材料 (${materials.size})") }
                        OutlinedButton(onClick = { showProvider = !showProvider }, enabled = !busy) { Text("AI 服务") }
                        OutlinedButton(onClick = { showHistory = !showHistory }, enabled = !busy) { Text("历史 (${history.size})") }
                    }
                    Text(status, color = MaterialTheme.colorScheme.primary)

                    if (showProvider) Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("解释服务", fontWeight = FontWeight.Bold)
                            Row {
                                Checkbox(provider.enabled, { provider = provider.copy(enabled = it) }, enabled = !busy)
                                Text("启用联网解释（默认关闭）", Modifier.padding(top = 12.dp))
                            }
                            Text("可填写兼容 HTTP API，包括 DSH 提供的兼容服务；命令行或 SSH 地址不能直接作为服务地址。发送范围以生成按钮上方的提示为准。", style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(provider.baseUrl, { provider = provider.copy(baseUrl = it) }, Modifier.fillMaxWidth(), label = { Text("服务地址") }, singleLine = true, enabled = !busy)
                            OutlinedTextField(provider.model, { provider = provider.copy(model = it) }, Modifier.fillMaxWidth(), label = { Text("模型") }, singleLine = true, enabled = !busy)
                            ExplanationChoices("协议", listOf(AiProtocol.OPENAI_COMPAT to "OpenAI 兼容", AiProtocol.ANTHROPIC to "Anthropic", AiProtocol.GEMINI to "Gemini"), provider.protocol, !busy) { provider = provider.copy(protocol = it) }
                            OutlinedTextField(apiKey, { apiKey = it }, Modifier.fillMaxWidth(), label = { Text("API Key（仅本次会话，不保存；免密服务可留空）") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation())
                            TextButton(enabled = !busy, onClick = {
                                val snapshot = provider
                                scope.launch {
                                    try {
                                        if (snapshot.enabled) snapshot.validate()
                                        withContext(Dispatchers.IO) { prefs.putString("provider", snapshot.toJson().toString()) }
                                        status = "服务配置已保存；API Key 未写入磁盘。"
                                    } catch (failure: Exception) {
                                        if (failure is CancellationException) throw failure
                                        status = "服务配置无效或保存失败；地址须为无查询参数的 HTTP(S) 地址。"
                                    }
                                }
                            }) { Text("保存服务配置") }
                        }
                    }

                    if (showMaterials) Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("本书解释材料", fontWeight = FontWeight.Bold)
                            Text("指定材料优先；补充材料只有在允许文献补充时使用。可填写版本和原文定位，未知署名请留空。", style = MaterialTheme.typography.bodySmall)
                            materials.forEach { material ->
                                Row(Modifier.fillMaxWidth()) {
                                    Checkbox(material.selected, { selected ->
                                        updateMaterials { store.saveMaterial(book.id, material.copy(selected = selected), settings = null) }
                                    }, enabled = !busy)
                                    Column(Modifier.weight(1f)) {
                                        Text(material.name, fontWeight = FontWeight.Medium)
                                        Text(listOf(material.author, material.versionOrLocator, sourceKinds.first { it.first == material.sourceKind }.second,
                                            if (material.role == ReadingExplanationMaterialRole.DESIGNATED) "指定材料" else "补充材料").filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                    }
                                    TextButton(enabled = !busy, onClick = {
                                        editingId = material.id; materialName = material.name; materialAuthor = material.author
                                        materialVersion = material.versionOrLocator; materialText = material.text; materialRole = material.role
                                        materialKind = material.sourceKind
                                        materialParagraphs = material.selectedParagraphIndices.joinToString(",") { (it + 1).toString() }
                                    }) { Text("编辑") }
                                    TextButton(enabled = !busy, onClick = { pendingRemoval = material }) { Text("移除") }
                                }
                            }
                            HorizontalDivider()
                            Text(if (editingId == null) "添加材料" else "编辑材料", fontWeight = FontWeight.Bold)
                            OutlinedButton(enabled = !busy, onClick = {
                                scope.launch {
                                    busy = true
                                    try {
                                        val imported = withContext(Dispatchers.IO) { selectExplanationMaterial() }
                                        if (imported != null) {
                                            materialText = imported.second
                                            if (materialName.isBlank()) materialName = imported.first
                                            status = "材料已读入编辑区；补全信息后点击保存材料。"
                                        }
                                    } catch (failure: Exception) {
                                        if (failure is CancellationException) throw failure
                                        status = "材料导入失败；请选择 2 MB 内的 UTF-8 TXT、MD 或 HTML 文件。"
                                    }
                                    finally { busy = false }
                                }
                            }) { Text("从 TXT / MD / HTML 导入") }
                            OutlinedTextField(materialName, { materialName = it }, Modifier.fillMaxWidth(), label = { Text("材料名称") }, singleLine = true, enabled = !busy)
                            OutlinedTextField(materialAuthor, { materialAuthor = it }, Modifier.fillMaxWidth(), label = { Text("解释者 / 作者（可留空）") }, singleLine = true, enabled = !busy)
                            OutlinedTextField(materialVersion, { materialVersion = it }, Modifier.fillMaxWidth(), label = { Text("版本 / 卷页 / 定位（可留空）") }, enabled = !busy)
                            ExplanationChoices("材料性质", sourceKinds, materialKind, !busy) { materialKind = it }
                            ExplanationChoices("用途", listOf("designated" to "指定材料", "supplementary" to "补充材料"), if (materialRole == ReadingExplanationMaterialRole.DESIGNATED) "designated" else "supplementary", !busy) {
                                materialRole = if (it == "designated") ReadingExplanationMaterialRole.DESIGNATED else ReadingExplanationMaterialRole.SUPPLEMENTARY
                            }
                            OutlinedTextField(materialParagraphs, { materialParagraphs = it }, Modifier.fillMaxWidth(), label = { Text("只取这些段落（可选，1 起编号，逗号分隔）") }, singleLine = true, enabled = !busy)
                            OutlinedTextField(materialText, { materialText = it }, Modifier.fillMaxWidth(), label = { Text("材料原文（可直接粘贴）") }, minLines = 4, maxLines = 8, enabled = !busy)
                            Row {
                                Button(enabled = !busy && materialName.isNotBlank() && materialText.isNotBlank(), onClick = {
                                    try {
                                        val paragraphIndices = parseExplanationParagraphs(materialParagraphs)
                                        val material = ReadingExplanationMaterial(
                                            name = materialName.trim(), text = materialText, author = materialAuthor.trim(),
                                            versionOrLocator = materialVersion.trim(), role = materialRole, sourceKind = materialKind,
                                            selectedParagraphIndices = paragraphIndices
                                        ).let { fresh -> editingId?.let { fresh.copy(id = it, selected = materials.firstOrNull { old -> old.id == it }?.selected ?: true) } ?: fresh }
                                        updateMaterials(onSaved = {
                                            materialKind = "interpreter"
                                            editingId = null; materialName = ""; materialAuthor = ""; materialVersion = ""; materialText = ""; materialParagraphs = ""
                                        }) { store.saveMaterial(book.id, material, settings = null) }
                                    } catch (_: Exception) { status = "段落编号须为正整数，使用逗号分隔。" }
                                }) { Text("保存材料") }
                                if (editingId != null) TextButton(enabled = !busy, onClick = { editingId = null; materialName = ""; materialAuthor = ""; materialVersion = ""; materialText = ""; materialParagraphs = ""; materialKind = "interpreter" }) { Text("取消编辑") }
                            }
                        }
                    }

                    if (showHistory) Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("本书解释历史（每次生成保留独立版本）", fontWeight = FontWeight.Bold)
                            if (history.isEmpty()) Text("还没有已生成的历史解释。")
                            history.forEach { record ->
                                TextButton(enabled = !busy, onClick = {
                                    result = record.result; target = record.result.anchor; question = ""
                                    earlierQuestions = listOf(record.result.question).filter(String::isNotBlank)
                                    allowInference = false
                                    status = "正在查看历史版本；追问将固定于此版本的原选区。"
                                }) {
                                    Text("${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(record.createdAt))} · ${record.result.anchor.originalText.take(32)} · ${record.result.question.ifBlank { "初次解释" }.take(30)}")
                                }
                            }
                        }
                    }

                    result?.let { explanation ->
                        HorizontalDivider()
                        Text(if (explanation.generatedByAi) "解释结果" else "离线原文摘录（未生成解释）", style = MaterialTheme.typography.titleLarge)
                        Text("本版：${if (explanation.domain == ReadingExplanationDomain.PHILOSOPHY) "哲学" else "文言文"} · ${if (explanation.materialPolicy == ReadingExplanationPolicy.MATERIALS_ONLY) "只用指定材料" else "指定优先，允许文献补充"}", style = MaterialTheme.typography.labelMedium)
                        if (explanation.domain == ReadingExplanationDomain.PHILOSOPHY && explanation.allowPhilosophicalInference) {
                            Text("本版请求授权了 AI 推论；新的请求需重新授权。", style = MaterialTheme.typography.bodySmall)
                        }
                        if (explanation.question.isNotBlank()) Text("本版问题：${explanation.question}")
                        Text(explanation.scope, style = MaterialTheme.typography.bodySmall)
                        explanation.items.forEach { item ->
                            val itemLevel = temporaryDetail[item.id] ?: detail
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(item.title, fontWeight = FontWeight.Bold)
                                    Text("${attributionLabel(item.attribution)} · ${item.attributedTo}", color = MaterialTheme.colorScheme.primary)
                                    SelectionContainer {
                                        Text(itemText(item, itemLevel))
                                    }
                                    if (item.uncertainty.isNotBlank()) Text(item.uncertainty, style = MaterialTheme.typography.bodySmall)
                                    if (item.crossTextInference) Text("跨文本 AI 推论，不代表作者原意。", style = MaterialTheme.typography.bodySmall)
                                    Row {
                                        if (detail != "detailed") TextButton(onClick = {
                                            temporaryDetail = if (temporaryDetail[item.id] == "detailed") temporaryDetail - item.id else temporaryDetail + (item.id to "detailed")
                                        }) { Text(if (itemLevel == "detailed") "恢复默认详略" else "临时展开详细") }
                                        TextButton(onClick = { sourceDetails = if (item.id in sourceDetails) sourceDetails - item.id else sourceDetails + item.id }) { Text(if (item.id in sourceDetails) "收起出处" else "出处 (${item.citations.size})") }
                                    }
                                    if (item.id in sourceDetails) item.citations.forEach { citation ->
                                        val source = explanation.sources.firstOrNull { it.id == citation.sourceId }
                                        Text(listOfNotNull(source?.title, source?.author?.takeIf(String::isNotBlank), source?.version?.takeIf(String::isNotBlank), source?.location?.takeIf(String::isNotBlank)).joinToString(" · "), fontWeight = FontWeight.Medium)
                                        Text("来源 ID：${citation.sourceId}", style = MaterialTheme.typography.labelSmall)
                                        SelectionContainer { Text("“${citation.quote}”") }
                                        if (source != null && source.text != citation.quote) {
                                            var expanded by remember(explanation, citation) { mutableStateOf(false) }
                                            TextButton(onClick = { expanded = !expanded }) {
                                                Text(if (expanded) "收起材料原段" else "查看材料原段")
                                            }
                                            if (expanded) SelectionContainer { Text(source.text) }
                                        }
                                    }
                                }
                            }
                        }
                        if (explanation.gaps.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("缺口与限制", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                                explanation.gaps.forEach { Text("• $it") }
                            }
                        }
                        Text("引文匹配只确认原文存在；解释与推论仍需结合列出的来源和限制判断。", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
    pendingRemoval?.let { material ->
        AlertDialog(onDismissRequest = { pendingRemoval = null }, title = { Text("移除材料？") },
            text = { Text("移除“${material.name}”后，新解释不会再使用它；历史版本保留当时引用。") },
            confirmButton = { TextButton(onClick = {
                pendingRemoval = null
                updateMaterials { store.removeMaterial(book.id, material.id, settings = null) }
            }) { Text("移除") } },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("取消") } })
    }
}

@Composable
private fun ExplanationChoices(label: String, choices: List<Pair<String, String>>, value: String, enabled: Boolean, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { (key, text) ->
                if (key == value) Button(enabled = enabled, onClick = { onSelect(key) }) { Text(text) }
                else OutlinedButton(enabled = enabled, onClick = { onSelect(key) }) { Text(text) }
            }
        }
    }
}

private val DETAIL_LEVELS = linkedMapOf("short" to "简短", "medium" to "适中", "detailed" to "详细")

private fun itemText(item: ReadingExplanationItem, level: String): String = when (level) {
    "short" -> item.short
    "detailed" -> item.detailed
    else -> item.medium
}

private fun attributionLabel(attribution: String): String = when (attribution) {
    ReadingExplanationAttribution.ORIGINAL -> "原文解释"
    ReadingExplanationAttribution.INTERPRETER -> "解释者读法"
    ReadingExplanationAttribution.BACKGROUND -> "相关背景"
    ReadingExplanationAttribution.AI_INFERENCE -> "AI 推论"
    else -> "归属未知"
}

private fun anchorDescription(book: Book, anchor: ReadingExplanationAnchor): String = buildString {
    append(book.chapters.getOrNull(anchor.chapterIndex)?.title ?: "章节未知")
    if (anchor.paragraphIndex >= 0) append(" · 第 ${anchor.paragraphIndex + 1} 段")
    if (anchor.startOffset >= 0 && anchor.endOffset >= anchor.startOffset) append(" · 字符 ${anchor.startOffset}–${anchor.endOffset}")
    append(" · 原选区固定")
}

internal data class DesktopExplanationProviderSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val model: String = "",
    val protocol: String = AiProtocol.OPENAI_COMPAT
) {
    fun toJson(): JSONObject = JSONObject().put("enabled", enabled).put("baseUrl", baseUrl)
        .put("model", model).put("protocol", protocol)

    fun validate() {
        val uri = URI(baseUrl.trim())
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank())
        require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
        require(model.isNotBlank() && protocol in AiProtocol.ALL)
    }

    companion object {
        fun fromJson(value: String?): DesktopExplanationProviderSettings {
            if (value.isNullOrBlank()) return DesktopExplanationProviderSettings()
            val json = JSONObject(value)
            return DesktopExplanationProviderSettings(
                enabled = json.optBoolean("enabled"), baseUrl = json.optString("baseUrl"), model = json.optString("model"),
                protocol = json.optString("protocol", AiProtocol.OPENAI_COMPAT)
            )
        }
    }
}

internal fun parseExplanationParagraphs(text: String): List<Int> = if (text.isBlank()) emptyList() else
    text.split(',', '，').map { value -> value.trim().toInt().also { require(it > 0) } - 1 }.distinct()

internal object DesktopExplanationImport {
    const val MAX_BYTES = 2_000_000
    fun decode(name: String, bytes: ByteArray): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        require(extension in setOf("txt", "md", "html", "htm"))
        require(bytes.size <= MAX_BYTES)
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        require('\u0000' !in text)
        val plain = if (extension in setOf("html", "htm")) {
            val body = Jsoup.parse(text).body()
            body.select("script, style, noscript").remove()
            buildString {
                body.traverse(object : NodeVisitor {
                    override fun head(node: Node, depth: Int) {
                        when {
                            node is TextNode -> append(node.wholeText)
                            node is Element && (node.isBlock || node.normalName() == "br") -> append('\n')
                        }
                    }
                    override fun tail(node: Node, depth: Int) {
                        if (node is Element && node.isBlock) append('\n')
                    }
                })
            }.trim()
        } else text
        require(plain.isNotBlank())
        return plain
    }
}

private fun selectExplanationMaterial(): Pair<String, String>? {
    var selected: File? = null
    val choose = {
        val dialog = FileDialog(null as Frame?, "导入 UTF-8 TXT / MD / HTML 材料", FileDialog.LOAD)
        try {
            dialog.isVisible = true
            if (dialog.file != null) selected = File(dialog.directory, dialog.file)
        } finally { dialog.dispose() }
    }
    if (SwingUtilities.isEventDispatchThread()) choose() else SwingUtilities.invokeAndWait(choose)
    val file = selected ?: return null
    require(file.isFile && file.length() <= DesktopExplanationImport.MAX_BYTES)
    return file.name to DesktopExplanationImport.decode(file.name, file.readBytes())
}
