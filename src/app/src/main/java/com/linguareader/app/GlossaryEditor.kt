package com.linguareader.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.linguareader.app.ai.BookGlossary
import com.linguareader.app.ai.GlossaryCategory
import com.linguareader.app.ai.GlossaryEntry
import com.linguareader.app.ai.GlossaryGroup
import com.linguareader.app.ai.category
import com.linguareader.app.ai.groupGlossaryEntries
import com.linguareader.shared.ai.glossaryTermKey
import com.linguareader.app.components.LinguaScaffold
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.components.PrimaryButton
import com.linguareader.app.data.Book
import com.linguareader.app.skin.LocalDesignTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 书架全屏页和 AI 抽屉共用的本书术语表编辑器。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun GlossaryEditorBody(
    books: List<Book>,
    /** 全屏入口固定书目时传非空；抽屉入口传 null，由组件提供书目下拉。 */
    lockedBookId: String?,
    onLoad: suspend (String) -> BookGlossary,
    onAdd: suspend (String, String, String) -> BookGlossary,
    onUpdate: suspend (String, GlossaryEntry) -> BookGlossary,
    onRemove: suspend (String, String) -> BookGlossary,
    onBack: (() -> Unit)? = null
) {
    val t = LocalDesignTokens.current
    val scope = rememberCoroutineScope()
    val fullScreen = onBack != null
    var selectedId by rememberSaveable { mutableStateOf(lockedBookId ?: books.firstOrNull()?.id ?: "") }
    val book = books.firstOrNull { it.id == selectedId }
    var entries by remember(selectedId) { mutableStateOf<List<GlossaryEntry>>(emptyList()) }
    var loading by remember(selectedId) { mutableStateOf(book != null) }
    var query by rememberSaveable(selectedId) { mutableStateOf("") }
    var originFilter by rememberSaveable(selectedId) { mutableStateOf<String?>(null) }
    var categoryFilter by rememberSaveable(selectedId) { mutableStateOf<GlossaryCategory?>(null) }
    var editingTerm by remember(selectedId) { mutableStateOf<String?>(null) }
    var adding by rememberSaveable(selectedId) { mutableStateOf(false) }
    var newTerm by rememberSaveable(selectedId) { mutableStateOf("") }
    var newTranslation by rememberSaveable(selectedId) { mutableStateOf("") }
    var submitting by remember(selectedId) { mutableStateOf(false) }
    var notice by remember(selectedId) { mutableStateOf<String?>(null) }

    val addedMsg = stringResource(R.string.glossary_added, "%s")
    val savedMsg = stringResource(R.string.glossary_saved, "%s")
    val removedMsg = stringResource(R.string.glossary_removed, "%s")
    val mergedMsg = stringResource(R.string.glossary_merged, "%s")
    val separatedMsg = stringResource(R.string.glossary_separated, "%s")
    val toggleOnMsg = stringResource(R.string.glossary_toggle_on, "%s")
    val toggleOffMsg = stringResource(R.string.glossary_toggle_off, "%s")

    fun addEntry() {
        val target = book ?: return
        val term = newTerm.trim()
        if (term.isEmpty() || submitting) return
        val translation = newTranslation
        submitting = true
        scope.launch {
            try {
                entries = onAdd(target.id, term, translation).entries
                newTerm = ""
                newTranslation = ""
                adding = false
                if (fullScreen) {
                    query = ""
                    categoryFilter = null
                    originFilter = "manual"
                }
                notice = addedMsg.format(term)
            } finally {
                submitting = false
            }
        }
    }

    // 行内反馈自动消失；同一时刻只保留最新一条。
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2500)
            notice = null
        }
    }

    LaunchedEffect(selectedId) {
        if (book != null) {
            loading = true
            entries = onLoad(book.id).entries
            loading = false
        } else {
            entries = emptyList()
        }
    }

    if (books.isEmpty()) {
        Text(
            stringResource(R.string.glossary_no_books),
            style = t.typography.body,
            color = t.colors.inkSoft
        )
        return
    }

    val groups = remember(entries) { groupGlossaryEntries(entries) }
    val categories = remember(groups) {
        GlossaryCategory.entries.filter { category -> groups.any { it.category == category } }
    }
    val needle = glossaryTermKey(query)
    val filtered = groups.filter { group ->
        val spellings = listOf(group.main) + group.variants
        (categoryFilter == null || group.category == categoryFilter) &&
            (originFilter == null || spellings.any { normalizeOrigin(it.origin) == originFilter }) &&
            (needle.isEmpty() ||
                spellings.any { it.key.contains(needle) || glossaryTermKey(it.translation).contains(needle) } ||
                group.otherNames.any { glossaryTermKey(it).contains(needle) })
    }

    GlossaryEditorLayout(onBack, onAdd = { adding = true }, addEnabled = !loading && book != null) {
        if (fullScreen && book != null) {
            Text(
                text = book.title,
                style = t.typography.body.copy(lineBreak = LineBreak.Heading),
                color = t.colors.inkSoft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = t.spacing.s)
            )
        }
        if (lockedBookId == null) {
            BookPickerRow(books, book) { selectedId = it.id }
            Spacer(Modifier.height(t.spacing.xs))
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.glossary_search_hint)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.glossary_clear_search)
                        )
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(t.spacing.s))

        if (fullScreen) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(t.spacing.xs)
            ) {
                listOf(null, "manual", "auto", "local").forEach { origin ->
                    FilterChip(
                        selected = originFilter == origin,
                        onClick = { originFilter = origin },
                        label = {
                            Text(origin?.let { originLabel(it) } ?: stringResource(R.string.glossary_filter_all))
                        }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(t.spacing.xs)
            ) {
                Text(
                    pluralStringResource(R.plurals.glossary_result_count, filtered.size, filtered.size),
                    style = t.typography.caption,
                    color = t.colors.inkSoft,
                    modifier = Modifier.weight(1f)
                )
                if (categories.isNotEmpty()) {
                    GlossaryCategoryPicker(
                        categories = categories,
                        selected = categoryFilter,
                        onSelect = { categoryFilter = it },
                        modifier = Modifier.weight(1.5f)
                    )
                }
                Text(
                    stringResource(R.string.glossary_sentence_translation),
                    style = t.typography.caption,
                    color = t.colors.inkSoft,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1.2f)
                )
            }
            HorizontalDivider(color = t.colors.outline)
        } else {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(t.spacing.xs)
            ) {
                FilterChip(
                    selected = categoryFilter == null,
                    onClick = { categoryFilter = null },
                    label = { Text(stringResource(R.string.glossary_filter_all)) }
                )
                categories.forEach { category ->
                    FilterChip(
                        selected = categoryFilter == category,
                        onClick = { categoryFilter = if (categoryFilter == category) null else category },
                        label = { Text(categoryLabel(category)) }
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { adding = !adding }) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(t.spacing.m))
                    Spacer(Modifier.width(GapTight))
                    Text(stringResource(R.string.glossary_add))
                }
                Box {
                    var expanded by remember { mutableStateOf(false) }
                    TextButton(onClick = { expanded = true }) {
                        Text(originFilter?.let { originLabel(it) } ?: stringResource(R.string.glossary_filter_origin))
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        listOf(null, "manual", "auto", "local").forEach { origin ->
                            DropdownMenuItem(
                                text = {
                                    Text(origin?.let { originLabel(it) } ?: stringResource(R.string.glossary_filter_origin))
                                },
                                onClick = {
                                    originFilter = origin
                                    expanded = false
                                }
                            )
                        }
                    }
                }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = fullScreen)) {
            if (adding && !fullScreen) {
                item {
                    Column {
                        GlossaryAddFields(
                            term = newTerm,
                            onTermChange = { newTerm = it },
                            translation = newTranslation,
                            onTranslationChange = { newTranslation = it }
                        )
                        Button(
                            onClick = ::addEntry,
                            enabled = newTerm.isNotBlank() && !submitting,
                            colors = ButtonDefaults.buttonColors(containerColor = t.colors.accent, contentColor = OnAccent)
                        ) { Text(stringResource(R.string.glossary_add)) }
                        Text(
                            stringResource(R.string.glossary_hint),
                            style = t.typography.caption,
                            color = t.colors.inkSoft
                        )
                    }
                }
            }
            when {
                loading -> item {
                    CircularProgressIndicator(color = t.colors.accent, modifier = Modifier.size(SmallSpinnerSize))
                }
                groups.isEmpty() -> item { Text(stringResource(R.string.glossary_empty), color = t.colors.inkSoft) }
                filtered.isEmpty() -> item { Text(stringResource(R.string.glossary_no_match), color = t.colors.inkSoft) }
            }
            for (category in GlossaryCategory.entries) {
                val section = filtered.filter { it.category == category }
                if (section.isEmpty()) continue
                item {
                    Text(
                        stringResource(R.string.glossary_category_count, categoryLabel(category), section.size),
                        style = t.typography.body,
                        fontWeight = FontWeight.SemiBold,
                        color = t.colors.ink,
                        modifier = Modifier.semantics { heading() }.padding(top = t.spacing.xs, bottom = PaddingHairline)
                    )
                }
                items(section, key = { it.main.key }) { group ->
                    val entry = group.main
                    GlossaryEntryRow(
                        group = group,
                        editing = editingTerm == entry.key,
                        mergeTargets = if (editingTerm == entry.key) {
                            groups.filter {
                                it.main.key != entry.key && it.canOwnAliases
                            }.map { it.main }
                        } else {
                            emptyList()
                        },
                        onToggleEdit = {
                            editingTerm = if (editingTerm == entry.key) null else entry.key
                        },
                        onUpdate = { updated ->
                            val target = book ?: return@GlossaryEntryRow
                            scope.launch {
                                entries = onUpdate(target.id, updated).entries
                                editingTerm = null
                                notice = when {
                                    updated.key != entry.key -> separatedMsg.format(updated.term)
                                    updated.aliasOf != entry.aliasOf -> mergedMsg.format(updated.term)
                                    else -> savedMsg.format(updated.term)
                                }
                            }
                        },
                        onToggleEnabled = { enabled ->
                            val target = book ?: return@GlossaryEntryRow
                            scope.launch {
                                entries = onUpdate(target.id, entry.copy(enabled = enabled)).entries
                                notice = if (enabled) toggleOnMsg.format(entry.term)
                                else toggleOffMsg.format(entry.term)
                            }
                        },
                        onRemove = {
                            val target = book ?: return@GlossaryEntryRow
                            scope.launch {
                                entries = onRemove(target.id, entry.term).entries
                                if (editingTerm == entry.key) editingTerm = null
                                notice = removedMsg.format(entry.term)
                            }
                        }
                    )
                    HorizontalDivider(color = t.colors.inkFaint.copy(alpha = .18f))
                }
            }
        }

        notice?.let {
            Spacer(Modifier.height(t.spacing.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = t.colors.success,
                    modifier = Modifier.size(t.spacing.m)
                )
                Spacer(Modifier.width(t.spacing.xs))
                Text(it, style = t.typography.caption, color = t.colors.success)
            }
        }
    }

    if (fullScreen && adding) {
        LinguaSheet(
            onDismiss = { adding = false },
            title = stringResource(R.string.glossary_add),
            contentArrangement = Arrangement.Top
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(t.spacing.s)
            ) {
                GlossaryAddFields(
                    term = newTerm,
                    onTermChange = { newTerm = it },
                    translation = newTranslation,
                    onTranslationChange = { newTranslation = it }
                )
                Text(
                    stringResource(R.string.glossary_hint),
                    style = t.typography.caption,
                    color = t.colors.inkSoft
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { adding = false }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                    PrimaryButton(
                        text = stringResource(R.string.glossary_save),
                        onClick = ::addEntry,
                        enabled = newTerm.isNotBlank() && !submitting
                    )
                }
            }
        }
    }
}

@Composable
private fun GlossaryEditorLayout(
    onBack: (() -> Unit)?,
    onAdd: () -> Unit,
    addEnabled: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    val t = LocalDesignTokens.current
    if (onBack == null) {
        Column(Modifier.fillMaxWidth(), content = content)
    } else {
        LinguaScaffold(
            title = stringResource(R.string.shelf_glossary),
            onBack = onBack,
            actions = {
                PrimaryButton(
                    text = stringResource(R.string.glossary_add),
                    onClick = onAdd,
                    enabled = addEnabled,
                    icon = Icons.Default.Add
                )
            }
        ) {
            Column(
                Modifier.fillMaxSize().imePadding().padding(horizontal = t.spacing.gutter),
                content = content
            )
        }
    }
}

@Composable
private fun GlossaryCategoryPicker(
    categories: List<GlossaryCategory>,
    selected: GlossaryCategory?,
    onSelect: (GlossaryCategory?) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = GapTight)
        ) {
            Text(
                selected?.let { categoryLabel(it) } ?: stringResource(R.string.glossary_filter_category),
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            (listOf(null) + categories).forEach { category ->
                DropdownMenuItem(
                    text = {
                        Text(category?.let { categoryLabel(it) } ?: stringResource(R.string.glossary_filter_category))
                    },
                    onClick = {
                        onSelect(category)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun GlossaryAddFields(
    term: String,
    onTermChange: (String) -> Unit,
    translation: String,
    onTranslationChange: (String) -> Unit
) {
    val t = LocalDesignTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(t.spacing.xs)) {
        OutlinedTextField(
            value = term,
            onValueChange = onTermChange,
            label = { Text(stringResource(R.string.glossary_term_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = translation,
            onValueChange = onTranslationChange,
            label = { Text(stringResource(R.string.glossary_translation_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun categoryLabel(category: GlossaryCategory): String = stringResource(
    when (category) {
        GlossaryCategory.CHARACTERS -> R.string.glossary_category_characters
        GlossaryCategory.PLACES -> R.string.glossary_category_places
        GlossaryCategory.TERMS -> R.string.glossary_category_terms
        GlossaryCategory.UNCLASSIFIED -> R.string.glossary_category_unclassified
    }
)

private fun normalizeOrigin(origin: String): String =
    if (origin in setOf("manual", "auto")) origin else "local"

@Composable
private fun originLabel(origin: String): String = stringResource(
    when (origin) {
        "manual" -> R.string.glossary_origin_manual
        "auto" -> R.string.glossary_origin_auto
        else -> R.string.glossary_origin_local
    }
)

@Composable
private fun BookPickerRow(
    books: List<Book>,
    selected: Book?,
    onSelect: (Book) -> Unit
) {
    val t = LocalDesignTokens.current
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.multivoice_book_label), style = t.typography.caption, color = t.colors.inkSoft)
        Spacer(Modifier.width(t.spacing.s))
        Box(Modifier.weight(1f)) {
            TextButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                Text(
                    selected?.title ?: stringResource(R.string.multivoice_pick_book),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    color = t.colors.ink
                )
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = t.colors.inkSoft)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                books.forEach { candidate ->
                    DropdownMenuItem(
                        text = {
                            Text(candidate.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        onClick = {
                            onSelect(candidate)
                            menu = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun GlossaryEntryRow(
    group: GlossaryGroup,
    editing: Boolean,
    mergeTargets: List<GlossaryEntry>,
    onToggleEdit: () -> Unit,
    onUpdate: (GlossaryEntry) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onRemove: () -> Unit
) {
    val t = LocalDesignTokens.current
    val entry = group.main
    var translation by remember(entry.key, entry.translation, editing) {
        mutableStateOf(entry.translation)
    }
    var category by remember(entry.key, group.category, editing) { mutableStateOf(group.category) }
    Column(Modifier.fillMaxWidth().padding(vertical = t.spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier
                    .weight(1f)
                    .clickable(onClick = onToggleEdit)
            ) {
                Text(entry.term, fontWeight = FontWeight.Medium)
                Text(
                    entry.translation.ifBlank { stringResource(R.string.glossary_keep_original) },
                    style = t.typography.caption,
                    color = if (entry.translation.isBlank()) t.colors.inkFaint else t.colors.inkSoft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(t.spacing.s))
            OriginBadge(entry.origin)
            Spacer(Modifier.width(t.spacing.s))
            val toggleLabel = stringResource(R.string.glossary_toggle_label, entry.term)
            Switch(
                checked = entry.enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.semantics { contentDescription = toggleLabel }
            )
        }
        val names = group.variants.map { it.term } + group.otherNames
        if (names.isNotEmpty()) {
            Text(
                stringResource(R.string.glossary_aliases, names.joinToString(", ")),
                style = t.typography.caption,
                color = t.colors.inkSoft,
                maxLines = if (editing) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!editing && entry.note.isNotBlank()) {
            Text(
                entry.note,
                style = t.typography.caption,
                color = t.colors.inkFaint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (editing) {
            Spacer(Modifier.height(GapTight))
            OutlinedTextField(
                value = translation,
                onValueChange = { translation = it },
                label = { Text(stringResource(R.string.glossary_translation_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.weight(1f)) {
                    var expanded by remember { mutableStateOf(false) }
                    TextButton(onClick = { expanded = true }) {
                        Text(categoryLabel(category))
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        GlossaryCategory.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(categoryLabel(option)) },
                                onClick = {
                                    category = option
                                    expanded = false
                                }
                            )
                        }
                    }
                }
                TextButton(
                    onClick = {
                        onUpdate(entry.copy(
                            translation = translation.trim(),
                            kind = if (category == entry.category && category != GlossaryCategory.UNCLASSIFIED) {
                                entry.kind
                            } else {
                                category.kind
                            },
                            origin = "manual"
                        ))
                    },
                    enabled = translation.trim() != entry.translation || category != group.category
                ) { Text(stringResource(R.string.glossary_save)) }
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.glossary_delete),
                        tint = t.colors.danger,
                        modifier = Modifier.size(BadgeIconSize)
                    )
                }
            }
            for (variant in group.variants) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(variant.term, style = t.typography.caption)
                        if (variant.translation.isNotBlank()) {
                            Text(variant.translation, style = t.typography.caption, color = t.colors.inkSoft)
                        }
                    }
                    TextButton(onClick = { onUpdate(variant.copy(aliasOf = "")) }) {
                        Text(stringResource(R.string.glossary_separate))
                    }
                }
            }
            if (mergeTargets.isNotEmpty()) {
                Box {
                    var expanded by remember { mutableStateOf(false) }
                    TextButton(onClick = { expanded = true }) {
                        Text(stringResource(R.string.glossary_merge_into))
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        mergeTargets.forEach { target ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(target.term)
                                        if (target.translation.isNotBlank()) {
                                            Text(target.translation, style = t.typography.caption, color = t.colors.inkSoft)
                                        }
                                    }
                                },
                                onClick = {
                                    expanded = false
                                    onUpdate(entry.copy(aliasOf = target.key))
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OriginBadge(origin: String) {
    val t = LocalDesignTokens.current
    val label = originLabel(origin)
    val color = when (origin) {
        "manual" -> t.colors.accent
        // 当文字用（徽章标签 + 半透明底）⇒ 取 on-paper 变体：浅色 gold 只有 2.30:1（审查 5-3）
        "auto" -> t.colors.goldOnPaper
        else -> t.colors.inkFaint
    }
    Surface(color = color.copy(alpha = 0.12f), shape = PillShape) {
        Text(
            label,
            style = t.typography.caption,
            color = color,
            modifier = Modifier.padding(horizontal = t.spacing.s, vertical = PaddingHairline)
        )
    }
}

// ── 几何常量 ────────────────────────────────────────────────
//
// 这几个值在间距梯里没有对应档位，强套会改像素（逐条注明来源）。

/** 紧凑间隙 4dp（间距梯最细档是 6dp，比原文大 2dp）。 */
private val GapTight = 4.dp

/** 小号加载转圈的直径 28dp。 */
private val SmallSpinnerSize = 28.dp

/** 细内边距 2dp（徽章上下、行内边距）。 */
private val PaddingHairline = 2.dp

/** 来源徽标里的图标直径 18dp。 */
private val BadgeIconSize = 18.dp
