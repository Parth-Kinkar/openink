package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.cloud.CloudProvider
import io.github.parthkinkar.openink.ai.models.ModelTask
import io.github.parthkinkar.openink.focus.FocusManager
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.settings.ThemeMode
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.settings.ToolbarPosition
import kotlinx.coroutines.delay

/** Legacy full-screen page enum kept for existing MainActivity callers while routing to [SettingsCategory]. */
enum class SettingsPage { MAIN, AI_MODELS }

// Session memory so reopening Library Settings returns to the last viewed category (first time Appearance).
private var lastSessionCategory: SettingsCategory = SettingsCategory.APPEARANCE

/**
 * Rebuilt Library Settings (FigCraft page "Settings rebuild"):
 * - Landscape (`>= 900 dp`): 264 dp category sidebar + searchable list + 760 dp single-column detail pane.
 * - Portrait (`< 900 dp`): grouped category list page (or live search results) -> full-screen category detail.
 */
@Composable
fun LibrarySettingsScreen(
    settings: AppSettings,
    repo: SettingsRepository,
    page: SettingsPage,
    onPage: (SettingsPage) -> Unit,
    onClose: () -> Unit,
    initialCategory: SettingsCategory? = null,
    storageUi: SettingsStorageUi? = null,
    privacyServices: List<PrivacyServiceUi>? = null,
    creditsUi: SettingsCreditsUi = SettingsCreditsUi(),
    onClearCache: () -> Unit = {},
    onOpenFocusLibrary: () -> Unit = {},
    onOpenPrivacyPolicy: (() -> Unit)? = null,
    aiListState: ModelListUiState? = null,
    aiModels: List<ModelListItemUi>? = null,
    aiListActions: ModelListActions? = null,
) {
    val startCategory = remember(page, initialCategory) {
        when {
            initialCategory != null -> initialCategory
            page == SettingsPage.AI_MODELS -> SettingsCategory.AI
            else -> lastSessionCategory
        }
    }
    var selectedCategory by rememberSaveable { mutableStateOf(startCategory) }
    var portraitShowingDetail by rememberSaveable { mutableStateOf(initialCategory != null || page == SettingsPage.AI_MODELS) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var highlightedId by remember { mutableStateOf<String?>(null) }
    var showCreditsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(page) {
        if (page == SettingsPage.AI_MODELS) {
            selectedCategory = SettingsCategory.AI
            portraitShowingDetail = true
        }
    }
    LaunchedEffect(initialCategory) {
        if (initialCategory != null) {
            selectedCategory = initialCategory
            portraitShowingDetail = true
        }
    }
    LaunchedEffect(highlightedId) {
        if (highlightedId != null) {
            delay(1100L)
            highlightedId = null
        }
    }

    fun selectCategory(cat: SettingsCategory, openDetailInPortrait: Boolean = true) {
        selectedCategory = cat
        lastSessionCategory = cat
        if (openDetailInPortrait) portraitShowingDetail = true
        if (cat == SettingsCategory.AI && page != SettingsPage.AI_MODELS) onPage(SettingsPage.AI_MODELS)
        else if (cat != SettingsCategory.AI && page == SettingsPage.AI_MODELS) onPage(SettingsPage.MAIN)
    }

    val metas = rememberCategoryMetas(settings)
    val searchEntries = remember { settingsSearchIndex() }
    val trimmedQuery = searchQuery.trim()
    val filteredEntries = remember(trimmedQuery, searchEntries) {
        if (trimmedQuery.isEmpty()) emptyList()
        else searchEntries.filter { e ->
            e.title.contains(trimmedQuery, ignoreCase = true) ||
                e.path.contains(trimmedQuery, ignoreCase = true) ||
                e.keywords.contains(trimmedQuery, ignoreCase = true)
        }
    }

    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val storageWiring = rememberSettingsStorage()
    val resolvedStorage = storageUi ?: storageWiring.ui
    val clearCache = if (storageUi != null) onClearCache else storageWiring.clearCache
    val openPolicy = onOpenPrivacyPolicy ?: { openPrivacyPolicy(context) }
    val resolvedPrivacy = privacyServices ?: rememberPrivacyServices(settings, app)

    BoxWithConstraints(Modifier.fillMaxSize().background(Oi.colors.bg)) {
        val wide = maxWidth >= 900.dp

        BackHandler {
            if (!wide && portraitShowingDetail) {
                portraitShowingDetail = false
            } else {
                onClose()
            }
        }

        if (wide) {
            Row(Modifier.fillMaxSize()) {
                SettingsSidebar(
                    metas = metas,
                    selected = selectedCategory,
                    query = searchQuery,
                    onQuery = { searchQuery = it },
                    searchResults = filteredEntries,
                    highlightedId = highlightedId,
                    onSelectCategory = { cat -> selectCategory(cat, openDetailInPortrait = false) },
                    onPickSearchResult = { entry ->
                    focusManager.clearFocus()
                        selectCategory(entry.category, openDetailInPortrait = false)
                        highlightedId = entry.id
                    },
                    onBack = onClose,
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(Oi.colors.outline))
                SettingsDetailPane(
                    category = selectedCategory,
                    settings = settings,
                    repo = repo,
                    highlightedId = highlightedId,
                    storageUi = resolvedStorage,
                    privacyServices = resolvedPrivacy,
                    onNavigateCategory = { cat -> selectCategory(cat, openDetailInPortrait = true) },
                    onClearCache = clearCache,
                    onOpenFocusLibrary = onOpenFocusLibrary,
                    onOpenPrivacyPolicy = openPolicy,
                    onOpenCredits = { showCreditsDialog = true },
                    aiListState = aiListState,
                    aiModels = aiModels,
                    aiListActions = aiListActions,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        } else if (!portraitShowingDetail) {
            SettingsPortraitListPage(
                metas = metas,
                query = searchQuery,
                onQuery = { searchQuery = it },
                searchResults = filteredEntries,
                onSelectCategory = { cat -> selectCategory(cat, openDetailInPortrait = true) },
                onPickSearchResult = { entry ->
                    focusManager.clearFocus()
                    selectCategory(entry.category, openDetailInPortrait = true)
                    highlightedId = entry.id
                },
                onBack = onClose,
            )
        } else {
            SettingsPortraitDetailPage(
                category = selectedCategory,
                settings = settings,
                repo = repo,
                highlightedId = highlightedId,
                storageUi = resolvedStorage,
                privacyServices = resolvedPrivacy,
                onNavigateCategory = { cat -> selectCategory(cat, openDetailInPortrait = true) },
                onClearCache = clearCache,
                onOpenFocusLibrary = onOpenFocusLibrary,
                onOpenPrivacyPolicy = openPolicy,
                onOpenCredits = { showCreditsDialog = true },
                aiListState = aiListState,
                aiModels = aiModels,
                aiListActions = aiListActions,
                onBack = { portraitShowingDetail = false },
            )
        }
    }

    if (showCreditsDialog) {
        SettingsCreditsDialog(credits = creditsUi, onDismiss = { showCreditsDialog = false })
    }
}

@Composable
private fun SettingsSidebar(
    metas: List<SettingsCategoryMeta>,
    selected: SettingsCategory,
    query: String,
    onQuery: (String) -> Unit,
    searchResults: List<SettingsSearchEntry>,
    highlightedId: String?,
    onSelectCategory: (SettingsCategory) -> Unit,
    onPickSearchResult: (SettingsSearchEntry) -> Unit,
    onBack: () -> Unit,
) {
    val c = Oi.colors
    Column(
        Modifier
            .width(264.dp)
            .fillMaxHeight()
            .background(c.sidebar)
            .padding(top = 20.dp, bottom = 16.dp, start = 12.dp, end = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(c.field)
                    .border(1.dp, c.outline, CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                SymIcon(Sym.ArrowBack, size = 18.dp, tint = c.text, contentDescription = "Back")
            }
            Text("Settings", style = OiType.Brand, color = c.text, modifier = Modifier.weight(1f))
        }

        OiSearchField(
            query = query,
            onQuery = onQuery,
            placeholder = "Search settings",
            height = 40.dp,
            modifier = Modifier.fillMaxWidth(),
        )

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (query.isNotBlank()) {
                if (searchResults.isEmpty()) {
                    SettingsNoSearchResults(query)
                } else {
                    Text(
                        "${searchResults.size} ${if (searchResults.size == 1) "MATCH" else "MATCHES"}",
                        style = OiType.Caps.copy(fontSize = 11.5.sp),
                        color = c.textMuted,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        searchResults.forEach { entry ->
                            SettingsSearchResultRow(
                                entry = entry,
                                query = query,
                                selected = highlightedId == entry.id || (highlightedId == null && selected == entry.category),
                                compact = true,
                                onClick = { onPickSearchResult(entry) },
                            )
                        }
                    }
                }
            } else {
                SettingsCategoryGroup.entries.forEach { group ->
                    val groupMetas = metas.filter { it.category.group == group }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            group.label,
                            style = OiType.Caps.copy(fontSize = 11.5.sp),
                            color = c.textMuted,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                        groupMetas.forEach { meta ->
                            val compactMeta = if (meta.category in setOf(
                                    SettingsCategory.DRIVE, SettingsCategory.TODO, SettingsCategory.FOCUS,
                                )
                            ) meta else meta.copy(status = null)
                            SettingsCategoryItem(
                                meta = compactMeta,
                                selected = meta.category == selected,
                                onClick = { onSelectCategory(meta.category) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPortraitListPage(
    metas: List<SettingsCategoryMeta>,
    query: String,
    onQuery: (String) -> Unit,
    searchResults: List<SettingsSearchEntry>,
    onSelectCategory: (SettingsCategory) -> Unit,
    onPickSearchResult: (SettingsSearchEntry) -> Unit,
    onBack: () -> Unit,
) {
    val c = Oi.colors
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(c.field)
                    .border(1.dp, c.outline, CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                SymIcon(Sym.ArrowBack, size = 22.dp, tint = c.text, contentDescription = "Back")
            }
            Text("Settings", style = OiType.ScreenTitle, color = c.text, modifier = Modifier.weight(1f))
        }

        OiSearchField(
            query = query,
            onQuery = onQuery,
            placeholder = "Search settings",
            height = 46.dp,
            modifier = Modifier.fillMaxWidth(),
        )

        if (query.isNotBlank()) {
            if (searchResults.isEmpty()) {
                SettingsNoSearchResults(query)
            } else {
                Text(
                    "${searchResults.size} ${if (searchResults.size == 1) "MATCH" else "MATCHES"}",
                    style = OiType.Caps,
                    color = c.primary,
                )
                SettingsGroup {
                    searchResults.forEachIndexed { idx, entry ->
                        SettingsSearchResultRow(
                            entry = entry,
                            query = query,
                            selected = false,
                            compact = false,
                            onClick = { onPickSearchResult(entry) },
                        )
                        if (idx < searchResults.lastIndex) SettingsInsetRule()
                    }
                }
            }
        } else {
            SettingsCategoryGroup.entries.forEach { group ->
                val groupMetas = metas.filter { it.category.group == group }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsSectionLabel(group.label)
                    SettingsGroup {
                        groupMetas.forEachIndexed { idx, meta ->
                            SettingsPortraitCategoryRow(meta = meta, onClick = { onSelectCategory(meta.category) })
                            if (idx < groupMetas.lastIndex) SettingsInsetRule()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDetailPane(
    category: SettingsCategory,
    settings: AppSettings,
    repo: SettingsRepository,
    highlightedId: String?,
    storageUi: SettingsStorageUi,
    privacyServices: List<PrivacyServiceUi>,
    onNavigateCategory: (SettingsCategory) -> Unit,
    onClearCache: () -> Unit,
    onOpenFocusLibrary: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenCredits: () -> Unit,
    aiListState: ModelListUiState?,
    aiModels: List<ModelListItemUi>?,
    aiListActions: ModelListActions?,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(category) { scroll.scrollTo(0) }
    Box(
        modifier
            .verticalScroll(scroll)
            .padding(horizontal = 40.dp, vertical = 32.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            DetailHeader(category = category, showBack = false, onBack = {})
            CategoryBody(
                category = category,
                settings = settings,
                repo = repo,
                wide = true,
                highlightedId = highlightedId,
                storageUi = storageUi,
                privacyServices = privacyServices,
                onNavigateCategory = onNavigateCategory,
                onClearCache = onClearCache,
                onOpenFocusLibrary = onOpenFocusLibrary,
                onOpenPrivacyPolicy = onOpenPrivacyPolicy,
                onOpenCredits = onOpenCredits,
                aiListState = aiListState,
                aiModels = aiModels,
                aiListActions = aiListActions,
            )
        }
    }
}

@Composable
private fun SettingsPortraitDetailPage(
    category: SettingsCategory,
    settings: AppSettings,
    repo: SettingsRepository,
    highlightedId: String?,
    storageUi: SettingsStorageUi,
    privacyServices: List<PrivacyServiceUi>,
    onNavigateCategory: (SettingsCategory) -> Unit,
    onClearCache: () -> Unit,
    onOpenFocusLibrary: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenCredits: () -> Unit,
    aiListState: ModelListUiState?,
    aiModels: List<ModelListItemUi>?,
    aiListActions: ModelListActions?,
    onBack: () -> Unit,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(category) { scroll.scrollTo(0) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 28.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        DetailHeader(category = category, showBack = true, onBack = onBack)
        CategoryBody(
            category = category,
            settings = settings,
            repo = repo,
            wide = false,
            highlightedId = highlightedId,
            storageUi = storageUi,
            privacyServices = privacyServices,
            onNavigateCategory = onNavigateCategory,
            onClearCache = onClearCache,
            onOpenFocusLibrary = onOpenFocusLibrary,
            onOpenPrivacyPolicy = onOpenPrivacyPolicy,
            onOpenCredits = onOpenCredits,
            aiListState = aiListState,
            aiModels = aiModels,
            aiListActions = aiListActions,
        )
    }
}

@Composable
private fun DetailHeader(category: SettingsCategory, showBack: Boolean, onBack: () -> Unit) {
    val c = Oi.colors
    val app = LocalContext.current.applicationContext as OpeninkApp
    val focusLog by app.focus.log.collectAsState()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (showBack) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(c.field)
                    .border(1.dp, c.outline, CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                SymIcon(Sym.ArrowBack, size = 22.dp, tint = c.text, contentDescription = "Back")
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(category.title, style = OiType.ScreenTitle, color = c.text)
            Text(category.subtitle, style = aiText(13.5f), color = c.textMuted)
        }
        when (category) {
            SettingsCategory.AI -> PrivacyBadge()
            SettingsCategory.FOCUS -> {
                val today = focusLog.days[FocusManager.dayOf(FocusManager.now())] ?: (0 to 0)
                Row(
                    Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.field)
                        .border(1.dp, c.outline, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatFocusTotal(today.first, today.second), style = aiText(12.5f, FontWeight.Medium), color = c.textMuted)
                }
            }
            else -> {}
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryBody(
    category: SettingsCategory,
    settings: AppSettings,
    repo: SettingsRepository,
    wide: Boolean,
    highlightedId: String?,
    storageUi: SettingsStorageUi,
    privacyServices: List<PrivacyServiceUi>,
    onNavigateCategory: (SettingsCategory) -> Unit,
    onClearCache: () -> Unit,
    onOpenFocusLibrary: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenCredits: () -> Unit,
    aiListState: ModelListUiState?,
    aiModels: List<ModelListItemUi>?,
    aiListActions: ModelListActions?,
) {
    when (category) {
        SettingsCategory.APPEARANCE -> {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsSectionLabel("Appearance & screen")
                SettingsGroup {
                    Box(Modifier.flashScrollTarget(highlightedId == "appearance_theme")) {
                        SettingsSegmentedRow(
                            title = "Theme",
                            options = ThemeMode.entries.map { it.label },
                            selected = ThemeMode.entries.indexOf(settings.theme),
                            fontSize = 13.5f,
                            hint = "Paper keeps its colour; toggle dark paper with the moon button inside a notebook.",
                            highlighted = highlightedId == "appearance_theme",
                            onSelect = { repo.setTheme(ThemeMode.entries[it]) },
                        )
                    }
                    SettingsInsetRule()
                    Box(Modifier.flashScrollTarget(highlightedId == "appearance_pure_black")) {
                        SettingsSwitchRow(
                            title = "Pure black",
                            hint = "The dark theme on true black instead of dark grey. Saves power on OLED screens.",
                            checked = settings.pureBlack,
                            onChange = repo::setPureBlack,
                            highlighted = highlightedId == "appearance_pure_black",
                        )
                    }
                    SettingsInsetRule()
                    Box(Modifier.flashScrollTarget(highlightedId == "appearance_awake")) {
                        SettingsSwitchRow(
                            title = "Keep the screen awake",
                            hint = "Don't dim or lock while a notebook is open. Uses more battery.",
                            checked = settings.keepScreenOn,
                            onChange = repo::setKeepScreenOn,
                            highlighted = highlightedId == "appearance_awake",
                        )
                    }
                    SettingsInsetRule()
                    Box(Modifier.flashScrollTarget(highlightedId == "appearance_darken_pics")) {
                        SettingsSwitchRow(
                            title = "Darken pictures in night mode",
                            hint = "Off keeps inserted photos in true colours; imported PDFs always darken with the page.",
                            checked = settings.nightInvertPictures,
                            onChange = repo::setNightInvertPictures,
                            highlighted = highlightedId == "appearance_darken_pics",
                        )
                    }
                    SettingsInsetRule()
                    Box(Modifier.flashScrollTarget(highlightedId == "appearance_night_black")) {
                        SettingsSwitchRow(
                            title = "Black background in night mode",
                            hint = "Pure black pages instead of dark grey.",
                            checked = settings.nightBlackPaper,
                            onChange = repo::setNightBlackPaper,
                            highlighted = highlightedId == "appearance_night_black",
                        )
                    }
                }
            }
        }
        SettingsCategory.NOTEBOOKS -> {
            NotebooksCategoryContent(settings, repo, highlightedId)
        }
        SettingsCategory.HANDWRITING -> {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsSectionLabel("Recognition")
                Box(Modifier.flashScrollTarget(highlightedId?.startsWith("hw_") == true)) {
                    HandwritingSettingsCard(settings)
                }
                Text(
                    "Your writing is read on this tablet and never uploaded. Turning it on downloads Google's recognition model for your language, and ML Kit sends Google diagnostic data about itself.",
                    style = aiText(12f, lineHeight = 17f),
                    color = Oi.colors.textMuted,
                )
            }
        }
        SettingsCategory.AI -> {
            AiCategoryContent(
                settings = settings,
                repo = repo,
                wide = wide,
                liveListState = aiListState,
                liveModels = aiModels,
                listActions = aiListActions,
            )
        }
        SettingsCategory.DRIVE -> {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsSectionLabel("Sync & backup")
                Box(Modifier.flashScrollTarget(highlightedId?.startsWith("drive_") == true)) {
                    DriveSyncCard()
                }
            }
        }
        SettingsCategory.TODO -> {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsSectionLabel("Task sync")
                Box(Modifier.flashScrollTarget(highlightedId == "todo_sync")) {
                    TodoSyncSettings()
                }
            }
        }
        SettingsCategory.FOCUS -> {
            Box(Modifier.flashScrollTarget(highlightedId?.startsWith("focus_") == true)) {
                FocusSettingsWired()
            }
        }
        SettingsCategory.STORAGE_PRIVACY -> {
            StorageAndPrivacyContent(
                storageUi = storageUi,
                privacyServices = privacyServices,
                highlightedId = highlightedId,
                onNavigateCategory = onNavigateCategory,
                onClearCache = onClearCache,
                onOpenFocusLibrary = onOpenFocusLibrary,
                onOpenPrivacyPolicy = onOpenPrivacyPolicy,
            )
        }
        SettingsCategory.ABOUT -> {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsSectionLabel("Version & updates")
                    Box(Modifier.flashScrollTarget(highlightedId?.startsWith("about_update") == true)) {
                        AboutCard(settings, repo)
                    }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsSectionLabel("What's new & feedback")
                    Box(Modifier.flashScrollTarget(highlightedId?.startsWith("about_news") == true)) { NewsCard(highlightedId) }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsSectionLabel("Support")
                    Box(Modifier.flashScrollTarget(highlightedId == "about_support")) { SupportCard(highlightedId == "about_support") }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsSectionLabel("Credits & licences")
                    SettingsGroup {
                        Box(Modifier.flashScrollTarget(highlightedId == "about_credits")) {
                            SettingsValueChevronRow(
                                title = "Credits",
                                hint = "Focus sound recordings (CC0) and open-source libraries",
                                highlighted = highlightedId == "about_credits",
                                onClick = onOpenCredits,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.flashScrollTarget(active: Boolean): Modifier {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) {
        if (active) requester.bringIntoView()
    }
    return this.bringIntoViewRequester(requester)
}

@Composable
private fun NotebooksCategoryContent(
    settings: AppSettings,
    repo: SettingsRepository,
    highlightedId: String?,
) {
    val c = Oi.colors
    var posOpen by remember { mutableStateOf(false) }
    val shown = settings.toolOrder.count { it !in settings.hiddenTools }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("Toolbar")
            SettingsGroup {
                Box(Modifier.flashScrollTarget(highlightedId == "notebooks_position")) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(settingsHighlightBackground(highlightedId == "notebooks_position"))
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Position", style = aiText(14.5f, FontWeight.Medium), color = c.text)
                            Text("Where the editor toolbar sits on the screen.", style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
                        }
                        Box {
                            val shape = RoundedCornerShape(18.dp)
                            Row(
                                Modifier
                                    .height(36.dp)
                                    .clip(shape)
                                    .background(c.field)
                                    .border(1.dp, c.outline, shape)
                                    .clickable { posOpen = true }
                                    .padding(start = 14.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(settings.toolbarPosition.label, style = aiText(13.5f, FontWeight.SemiBold), color = c.text)
                                SymIcon(Sym.ExpandMore, size = 18.dp, tint = c.textMuted)
                            }
                            OiMenu(expanded = posOpen, onDismiss = { posOpen = false }) {
                                OiMenuLabel("Toolbar position")
                                ToolbarPosition.entries.forEach { p ->
                                    val sym = when (p) {
                                        ToolbarPosition.TOP -> Sym.ArrowUpward
                                        ToolbarPosition.BOTTOM -> Sym.ArrowDownward
                                        ToolbarPosition.LEFT -> Sym.ArrowBack
                                        ToolbarPosition.RIGHT -> Sym.ArrowForward
                                    }
                                    OiMenuItem(p.label, sym, onClick = { repo.setToolbarPosition(p); posOpen = false }, selected = p == settings.toolbarPosition)
                                }
                            }
                        }
                    }
                }
                SettingsInsetRule()
                Box(Modifier.flashScrollTarget(highlightedId == "notebooks_tools")) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(settingsHighlightBackground(highlightedId == "notebooks_tools"))
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Tools", style = aiText(14.5f, FontWeight.Medium), color = c.text)
                                Box(
                                    Modifier.height(22.dp).clip(RoundedCornerShape(11.dp)).background(c.primarySoft).padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("$shown of ${settings.toolOrder.size} shown", style = aiText(11.5f, FontWeight.SemiBold), color = c.onPrimarySoft)
                                }
                            }
                            Text("Drag the handle to reorder. Switch off to hide from the toolbar.", style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
                        }
                        val resetShape = RoundedCornerShape(17.dp)
                        Row(
                            Modifier
                                .height(34.dp)
                                .clip(resetShape)
                                .background(c.field)
                                .clickable(onClick = repo::resetToolbar)
                                .padding(start = 10.dp, end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SymIcon(Sym.RestartAlt, size = 16.dp, tint = c.textMuted)
                            Text("Reset", style = aiText(13f, FontWeight.SemiBold), color = c.text)
                        }
                    }
                }
                SettingsInsetRule()
                SettingsToolList(settings, repo)
            }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("Pen and eraser")
            SettingsGroup {
                Box(Modifier.flashScrollTarget(highlightedId == "notebooks_pressure")) {
                    SettingsSwitchRow(
                        title = "Pressure",
                        hint = "The pen draws thicker when you press harder. Off: always the width you picked.",
                        checked = settings.penPressure,
                        onChange = repo::setPenPressure,
                        highlighted = highlightedId == "notebooks_pressure",
                    )
                }
                SettingsInsetRule()
                Box(Modifier.flashScrollTarget(highlightedId == "notebooks_back_to_pen")) {
                    SettingsSwitchRow(
                        title = "Back to the pen after erasing",
                        hint = "Return to pen or highlighter after an eraser stroke. Pen buttons don't switch.",
                        checked = settings.eraserBackToPen,
                        onChange = repo::setEraserBackToPen,
                        highlighted = highlightedId == "notebooks_back_to_pen",
                    )
                }
                SettingsInsetRule()
                Box(Modifier.flashScrollTarget(highlightedId == "notebooks_scribble_erase")) {
                    SettingsSwitchRow(
                        title = "Scribble to erase",
                        hint = "Scribble back and forth over writing with the pen to erase strokes, words and shapes.",
                        checked = settings.scribbleToErase,
                        onChange = repo::setScribbleToErase,
                        highlighted = highlightedId == "notebooks_scribble_erase",
                    )
                }
                SettingsInsetRule()
                Box(Modifier.flashScrollTarget(highlightedId == "notebooks_hold_straight")) {
                    SettingsSwitchRow(
                        title = "Hold to straighten",
                        hint = "Draw a line and keep the pen still before lifting: it turns straight. Works for the pen and the highlighter.",
                        checked = settings.holdToStraighten,
                        onChange = repo::setHoldToStraighten,
                        highlighted = highlightedId == "notebooks_hold_straight",
                    )
                }
                SettingsInsetRule()
                Box(Modifier.flashScrollTarget(highlightedId == "notebooks_pdf_links")) {
                    SettingsSwitchRow(
                        title = "Open PDF links with the pen",
                        hint = "Tap a web address or a table of contents entry in an imported PDF to open it. Off: only fingers that scroll open links, and the pen in view only.",
                        checked = settings.penOpensLinks,
                        onChange = repo::setPenOpensLinks,
                        highlighted = highlightedId == "notebooks_pdf_links",
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("Finger taps")
            SettingsGroup {
                Box(Modifier.flashScrollTarget(highlightedId == "notebooks_finger_taps")) {
                    SettingsSwitchRow(
                        title = "Tap with two or three fingers",
                        hint = "A quick tap on the page, without moving the fingers. Pinching and scrolling work as before.",
                        checked = settings.fingerTaps,
                        onChange = repo::setFingerTaps,
                        highlighted = highlightedId == "notebooks_finger_taps",
                    )
                }
                if (settings.fingerTaps) {
                    SettingsInsetRule()
                    TapActionRow("Two fingers", settings.twoFingerTap, 20.dp, repo::setTwoFingerTap)
                    SettingsInsetRule()
                    TapActionRow("Three fingers", settings.threeFingerTap, 20.dp, repo::setThreeFingerTap, THREE_FINGER_HINT)
                }
            }
        }

        // Only there once something was marked "Not a link".
        if (settings.ignoredLinks.isNotEmpty()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("Links")
            SettingsGroup {
                SettingsValueChevronRow(
                    title = "Treat them as links again",
                    hint = "Marked \"Not a link\": " + settings.ignoredLinks.joinToString(", "),
                    onClick = repo::clearIgnoredLinks,
                )
            }
        }
    }
}

private fun notebookToolSym(id: ToolId): String = when (id) {
    ToolId.PEN -> Sym.InkPen
    ToolId.HIGHLIGHTER -> Sym.BorderColor
    ToolId.ERASER -> Sym.InkEraser
    ToolId.LASSO -> Sym.LassoSelect
    ToolId.SHAPE -> Sym.Category
    ToolId.TEXT -> Sym.TextFields
    ToolId.IMAGE -> Sym.AddPhotoAlternate
    ToolId.LASER -> Sym.Flare
    ToolId.STICKY -> Sym.StickyNote2
    ToolId.RULER -> Sym.Straighten
    ToolId.CLIPBOARD -> Sym.ContentPaste
    ToolId.TABLE -> Sym.TableChart
    ToolId.SPACE -> Sym.Expand
}

@Composable
private fun SettingsToolList(settings: AppSettings, repo: SettingsRepository) {
    val c = Oi.colors
    var order by remember(settings.toolOrder) { mutableStateOf(settings.toolOrder) }
    var dragging by remember { mutableStateOf<ToolId?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 53.dp.toPx() }
    val visibleCount = settings.toolOrder.count { it !in settings.hiddenTools }

    Column {
        order.forEachIndexed { index, tool ->
            key(tool) {
                val isDragged = dragging == tool
                val hidden = tool in settings.hiddenTools
                Column(
                    Modifier
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragged) dragOffset else 0f },
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .then(if (isDragged) Modifier.shadow(10.dp, RoundedCornerShape(12.dp)).background(c.card, RoundedCornerShape(12.dp)) else Modifier)
                            .padding(start = 16.dp, end = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SymIcon(
                            Sym.DragIndicator,
                            size = 18.dp,
                            tint = c.textMuted,
                            contentDescription = "Drag to reorder ${tool.label}",
                            modifier = Modifier.pointerInput(tool) {
                                detectDragGestures(
                                    onDragStart = { dragging = tool; dragOffset = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                        val i = order.indexOf(tool)
                                        if (dragOffset > rowPx / 2 && i < order.lastIndex) {
                                            order = order.toMutableList().apply { add(i + 1, removeAt(i)) }
                                            dragOffset -= rowPx
                                        } else if (dragOffset < -rowPx / 2 && i > 0) {
                                            order = order.toMutableList().apply { add(i - 1, removeAt(i)) }
                                            dragOffset += rowPx
                                        }
                                    },
                                    onDragEnd = { dragging = null; dragOffset = 0f; repo.setToolOrder(order) },
                                    onDragCancel = { dragging = null; dragOffset = 0f; repo.setToolOrder(order) },
                                )
                            },
                        )
                        Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(c.field), contentAlignment = Alignment.Center) {
                            SymIcon(notebookToolSym(tool), size = 18.dp, tint = if (hidden) c.textMuted else c.text)
                        }
                        Text(
                            tool.label,
                            style = aiText(14.5f, FontWeight.Medium),
                            color = if (hidden) c.textMuted else c.text,
                            modifier = Modifier.weight(1f),
                        )
                        PanelSwitch(
                            checked = !hidden,
                            onChange = { show -> repo.setToolHidden(tool, hidden = !show) },
                            enabled = hidden || visibleCount > 1,
                        )
                    }
                    if (index < order.lastIndex && !isDragged) {
                        SettingsInsetRule()
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageAndPrivacyContent(
    storageUi: SettingsStorageUi,
    privacyServices: List<PrivacyServiceUi>,
    highlightedId: String?,
    onNavigateCategory: (SettingsCategory) -> Unit,
    onClearCache: () -> Unit,
    onOpenFocusLibrary: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("Storage on this tablet")
            SettingsGroup {
                Box(Modifier.flashScrollTarget(highlightedId == "storage_cache")) {
                    StorageUsageSummaryRow(storage = storageUi, onClearCache = onClearCache)
                }
                storageUi.segments.forEach { seg ->
                    SettingsInsetRule()
                    val onClick: (() -> Unit)? = when {
                        seg.isFocusSounds -> onOpenFocusLibrary
                        seg.targetCategory != null -> ({ onNavigateCategory(seg.targetCategory) })
                        else -> null
                    }
                    StorageBreakdownRow(
                        segment = seg,
                        highlighted = seg.isCache && highlightedId == "storage_cache",
                        onAction = onClick,
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("Notes folder")
            Box(Modifier.flashScrollTarget(highlightedId == "notes_folder")) { NotesFolderCard(highlightedId == "notes_folder") }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("What leaves this tablet")
            SettingsGroup {
                privacyServices.forEachIndexed { idx, svc ->
                    PrivacyServiceRow(
                        service = svc,
                        highlighted = highlightedId == "privacy_services",
                        onOpenCategory = { onNavigateCategory(svc.targetCategory) },
                    )
                    SettingsInsetRule()
                    if (idx == privacyServices.lastIndex) {
                        Box(Modifier.flashScrollTarget(highlightedId == "privacy_policy")) {
                            SettingsPrivacyPolicyRow(
                                highlighted = highlightedId == "privacy_policy",
                                onClick = onOpenPrivacyPolicy,
                            )
                        }
                    }
                }
                if (privacyServices.isEmpty()) {
                    SettingsPrivacyPolicyRow(
                        highlighted = highlightedId == "privacy_policy",
                        onClick = onOpenPrivacyPolicy,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberCategoryMetas(settings: AppSettings): List<SettingsCategoryMeta> {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val drive by app.sync.status.collectAsState()
    val todoist by app.todoist.status.collectAsState()
    val focus by app.focus.settings.collectAsState()
    val focusLog by app.focus.log.collectAsState()
    val models by app.models.state.collectAsState()
    val cloud by app.cloud.state.collectAsState()
    val hwState by app.ai.state.collectAsState()
    val updateWaiting = rememberUpdateWaiting()

    val shownTools = settings.toolOrder.count { it !in settings.hiddenTools }
    val hwStatus = if (!settings.handwritingOn) "Off" else aiStatus(hwState, settings).let { if (it.failed) "Error" else if (it.ready) "Ready" else "Updating…" }
    val readyModels = ModelTask.entries.flatMap { app.models.entries(it, models) }.filter { app.models.isReady(it, models) }
    val aiStatus = buildList {
        if (readyModels.isNotEmpty()) add("Tablet: ${readyModels.first().name}")
        if (cloud.keys.isNotEmpty()) add("Cloud: ${cloud.keys.sortedBy { it.ordinal }.joinToString(", ") { it.title }}")
    }.joinToString(" · ").ifEmpty { "Off" }

    val driveStatus = when {
        !drive.enabled -> "Off"
        drive.running -> "Syncing…"
        drive.needsReconnect || drive.error != null -> "Needs attention"
        drive.lastSync > 0L -> "Synced " + relativeTime(drive.lastSync).replaceFirstChar { it.lowercase() }
        else -> "Connected"
    }
    val todoStatus = if (todoist.tokenSaved) "Todoist" else "Off"
    val today = focusLog.days[FocusManager.dayOf(FocusManager.now())] ?: (0 to 0)
    val focusStatus = "${focus.focusMinutes} / ${focus.shortBreakMinutes} min" + if (today.first > 0) " · ${today.first} today" else ""

    return listOf(
        SettingsCategoryMeta(SettingsCategory.APPEARANCE, status = "${settings.theme.label} theme"),
        SettingsCategoryMeta(SettingsCategory.NOTEBOOKS, status = "${settings.toolbarPosition.label} toolbar · $shownTools of ${settings.toolOrder.size} tools"),
        SettingsCategoryMeta(SettingsCategory.HANDWRITING, status = hwStatus),
        SettingsCategoryMeta(SettingsCategory.AI, status = aiStatus),
        SettingsCategoryMeta(SettingsCategory.DRIVE, status = driveStatus, statusGreen = drive.enabled && !drive.needsReconnect && drive.error == null),
        SettingsCategoryMeta(SettingsCategory.TODO, status = todoStatus, statusGreen = todoist.tokenSaved),
        SettingsCategoryMeta(SettingsCategory.FOCUS, status = focusStatus),
        SettingsCategoryMeta(SettingsCategory.STORAGE_PRIVACY, status = "This tablet & what leaves it"),
        SettingsCategoryMeta(
            SettingsCategory.ABOUT,
            status = if (updateWaiting) "Update available" else "Version & credits",
            showDot = updateWaiting,
            statusPrimary = updateWaiting,
        ),
    )
}

@Composable
private fun rememberPrivacyServices(settings: AppSettings, app: OpeninkApp): List<PrivacyServiceUi> {
    val drive by app.sync.status.collectAsState()
    val todoist by app.todoist.status.collectAsState()
    val cloud by app.cloud.state.collectAsState()
    return listOf(
        PrivacyServiceUi(
            id = "drive",
            name = "Google Drive",
            summary = "Backups and PDF copies in your Drive",
            statusLabel = if (drive.enabled) "On" else "Off",
            statusKind = if (drive.enabled) PrivacyStatusKind.ON else PrivacyStatusKind.OFF,
            targetCategory = SettingsCategory.DRIVE,
        ),
        PrivacyServiceUi(
            id = "todoist",
            name = "Todoist",
            summary = "Tasks and due dates",
            statusLabel = if (todoist.tokenSaved) "On" else "Off",
            statusKind = if (todoist.tokenSaved) PrivacyStatusKind.ON else PrivacyStatusKind.OFF,
            targetCategory = SettingsCategory.TODO,
        ),
        PrivacyServiceUi(
            id = "claude",
            name = "Claude (Anthropic)",
            summary = "Selected notes or pages when you ask",
            statusLabel = if (CloudProvider.CLAUDE in cloud.keys) "Only when you tap" else "Off",
            statusKind = if (CloudProvider.CLAUDE in cloud.keys) PrivacyStatusKind.ON_DEMAND else PrivacyStatusKind.OFF,
            targetCategory = SettingsCategory.AI,
        ),
        PrivacyServiceUi(
            id = "gemini",
            name = "Gemini (Google)",
            summary = "Selected notes or pages when you ask",
            statusLabel = if (CloudProvider.GEMINI in cloud.keys) "Only when you tap" else "Off",
            statusKind = if (CloudProvider.GEMINI in cloud.keys) PrivacyStatusKind.ON_DEMAND else PrivacyStatusKind.OFF,
            targetCategory = SettingsCategory.AI,
        ),
        PrivacyServiceUi(
            id = "huggingface",
            name = "Hugging Face",
            summary = "The model list and AI model files",
            statusLabel = "Only when you tap",
            statusKind = PrivacyStatusKind.ON_DEMAND,
            targetCategory = SettingsCategory.AI,
        ),
        PrivacyServiceUi(
            id = "github",
            name = "GitHub",
            summary = "App updates and downloadable focus sounds",
            statusLabel = if (settings.autoUpdateCheck) "Daily check" else "Only when you tap",
            statusKind = if (settings.autoUpdateCheck) PrivacyStatusKind.ON else PrivacyStatusKind.ON_DEMAND,
            targetCategory = SettingsCategory.ABOUT,
        ),
        PrivacyServiceUi(
            id = "mlkit",
            name = "Google ML Kit",
            summary = "Handwriting & PDF models plus diagnostic metrics",
            statusLabel = if (settings.handwritingOn) "On" else "Off",
            statusKind = if (settings.handwritingOn) PrivacyStatusKind.ON else PrivacyStatusKind.OFF,
            targetCategory = SettingsCategory.HANDWRITING,
        ),
    )
}

private fun settingsSearchIndex(): List<SettingsSearchEntry> = listOf(
    SettingsSearchEntry("appearance_theme", "Theme", "Appearance", SettingsCategory.APPEARANCE, "system light dark mode colour"),
    SettingsSearchEntry("appearance_pure_black", "Pure black", "Appearance", SettingsCategory.APPEARANCE, "amoled oled theme dark true black"),
    SettingsSearchEntry("appearance_awake", "Keep the screen awake", "Appearance", SettingsCategory.APPEARANCE, "dim lock battery"),
    SettingsSearchEntry("appearance_darken_pics", "Darken pictures in night mode", "Appearance", SettingsCategory.APPEARANCE, "dark paper invert images"),
    SettingsSearchEntry("appearance_night_black", "Black background in night mode", "Appearance", SettingsCategory.APPEARANCE, "dark paper amoled oled pure"),
    SettingsSearchEntry("notebooks_position", "Toolbar position", "Notebooks › Toolbar", SettingsCategory.NOTEBOOKS, "top bottom left right"),
    SettingsSearchEntry("notebooks_tools", "Tools order and visibility", "Notebooks › Toolbar", SettingsCategory.NOTEBOOKS, "pen highlighter eraser lasso shapes reset"),
    SettingsSearchEntry("notebooks_pressure", "Pressure", "Notebooks › Pen and eraser", SettingsCategory.NOTEBOOKS, "pen width thickness sensitivity force"),
    SettingsSearchEntry("notebooks_back_to_pen", "Back to the pen after erasing", "Notebooks › Pen and eraser", SettingsCategory.NOTEBOOKS, "eraser pen switch"),
    SettingsSearchEntry("notebooks_scribble_erase", "Scribble to erase", "Notebooks › Pen and eraser", SettingsCategory.NOTEBOOKS, "gesture scratch"),
    SettingsSearchEntry("notebooks_hold_straight", "Hold to straighten", "Notebooks › Pen and eraser", SettingsCategory.NOTEBOOKS, "straight line ruler shape"),
    SettingsSearchEntry("notebooks_pdf_links", "Open PDF links with the pen", "Notebooks › Pen and eraser", SettingsCategory.NOTEBOOKS, "hyperlink table of contents url tap web"),
    SettingsSearchEntry("notebooks_finger_taps", "Tap with two or three fingers", "Notebooks › Finger taps", SettingsCategory.NOTEBOOKS, "gesture undo redo two-finger three-finger last tool eraser night"),
    SettingsSearchEntry("hw_toggle", "Handwriting recognition and search", "Handwriting & search", SettingsCategory.HANDWRITING, "ml kit search convert"),
    SettingsSearchEntry("hw_lang", "Handwriting language", "Handwriting & search", SettingsCategory.HANDWRITING, "english hindi language"),
    SettingsSearchEntry("hw_pdf", "Search text in imported PDFs", "Handwriting & search", SettingsCategory.HANDWRITING, "latin ocr pdf"),
    SettingsSearchEntry("ai_mobile_data", "Download over mobile data too", "AI › On this tablet", SettingsCategory.AI, "hotspot wifi metered"),
    SettingsSearchEntry("ai_summary_model", "Summaries model", "AI › Summaries", SettingsCategory.AI, "gemma qwen speed test download import"),
    SettingsSearchEntry("ai_cloud", "Claude and Gemini API keys", "AI › Cloud AI", SettingsCategory.AI, "anthropic google key picture"),
    SettingsSearchEntry("drive_sync", "Google Drive backup", "Google Drive", SettingsCategory.DRIVE, "connect sync pdf copies quality template dpi audio recordings"),
    SettingsSearchEntry("todo_sync", "Sync tasks with Todoist", "To-do", SettingsCategory.TODO, "token project none disconnect"),
    SettingsSearchEntry("focus_length", "Focus length", "Focus › Durations", SettingsCategory.FOCUS, "timer minutes"),
    SettingsSearchEntry("focus_short_break", "Short break", "Focus › Durations", SettingsCategory.FOCUS, "timer minutes"),
    SettingsSearchEntry("focus_long_break", "Long break", "Focus › Durations", SettingsCategory.FOCUS, "timer minutes interval"),
    SettingsSearchEntry("focus_behaviour", "Auto-start breaks, screen awake, sound, vibrate, link tasks", "Focus › Behaviour & alerts", SettingsCategory.FOCUS, "notifications alarm end on time"),
    SettingsSearchEntry("storage_cache", "Storage used and clear cache", "Storage & privacy", SettingsCategory.STORAGE_PRIVACY, "space disk mb gb thumbnails"),
    SettingsSearchEntry("notes_folder", "Notes folder", "Storage & privacy", SettingsCategory.STORAGE_PRIVACY, "backup back up restore save location directory syncthing nas sd card files deleted trash bin"),
    SettingsSearchEntry("privacy_services", "What leaves this tablet", "Storage & privacy", SettingsCategory.STORAGE_PRIVACY, "drive todoist claude gemini huggingface github"),
    SettingsSearchEntry("privacy_policy", "Privacy policy", "Storage & privacy", SettingsCategory.STORAGE_PRIVACY, "data legal browser"),
    SettingsSearchEntry("about_update", "Check for updates", "About › Version & updates", SettingsCategory.ABOUT, "version gpl github install"),
    SettingsSearchEntry("about_news", "What's new", "About › What's new & feedback", SettingsCategory.ABOUT, "changelog changes version history release notes"),
    SettingsSearchEntry("about_news_feedback", "Send feedback", "About › What's new & feedback", SettingsCategory.ABOUT, "bug report issue idea github contact"),
    SettingsSearchEntry("about_support", "Support Openink on Ko-fi", "About › Support", SettingsCategory.ABOUT, "donate donation coffee tip kofi money"),
    SettingsSearchEntry("about_credits", "Credits", "About › Credits & licences", SettingsCategory.ABOUT, "freesound cc0 open source"),
)

// ---- Shared helper building blocks (kept internal for standalone AiModelsPage / legacy callers) ----

/**
 * The frame of standalone full-screen settings pages ([AiModelsPage]).
 */
@Composable
internal fun SettingsPageFrame(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.(wide: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Oi.colors.bg)) {
        val wide = maxWidth >= 1000.dp
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (wide) 32.dp else 28.dp, vertical = 32.dp),
        ) {
            SettingsTopBar(title, subtitle, onBack, trailing)
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) { content(wide) }
        }
    }
}

/** Two equal columns 28 dp apart, each with its blocks 20 dp apart. */
@Composable
internal fun SettingsColumns(left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp), content = left)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp), content = right)
    }
}

/** A section: the caps label in `primary` (with an optional muted explanation), then its content 10 dp below. */
@Composable
internal fun SettingsBlock(title: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionLabel(title = title, hint = hint)
        content()
    }
}

/**
 * The settings segmented pill: `field` track (42 dp, 4 dp inset), equal segments 34 dp tall.
 */
@Composable
internal fun SettingsSegmented(options: List<String>, selected: Int, fontSize: Float, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(21.dp)).background(c.field).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(17.dp))
                    .background(if (on) c.primarySoft else Color.Transparent)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = aiText(fontSize, if (on) FontWeight.SemiBold else FontWeight.Medium),
                    color = if (on) c.onPrimarySoft else c.textMuted,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A 1 dp `outline` rule between rows of a card. */
@Composable
internal fun SettingsRule() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Oi.colors.outline))
}
