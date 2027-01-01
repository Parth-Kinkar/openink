package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.help.Feature
import io.github.parthkinkar.openink.help.FeatureSearch
import io.github.parthkinkar.openink.help.Place
import io.github.parthkinkar.openink.ai.cloud.CloudProvider
import io.github.parthkinkar.openink.ai.models.ModelTask
import io.github.parthkinkar.openink.focus.FocusManager
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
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
    // Opened from a found feature: its row lights up, a little longer as the page is new to the eye.
    val jumpedTo = remember { FeatureJump.takeSetting() }
    var highlightedId by remember { mutableStateOf(jumpedTo) }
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
            delay(if (highlightedId == jumpedTo) 2400L else 1100L)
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
    val (filteredEntries, otherFeatures) = rememberSettingsSearch(searchQuery)
    var shownFeature by remember { mutableStateOf<Feature?>(null) }
    shownFeature?.let { f -> FeatureDialog(f, onDismiss = { shownFeature = null }) }
    val onFeature: (Feature) -> Unit = { if (!goStraight(it)) shownFeature = it }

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
                    features = otherFeatures,
                    onFeature = onFeature,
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
                features = otherFeatures,
                onFeature = onFeature,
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
    features: List<Feature>,
    onFeature: (Feature) -> Unit,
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
                    if (features.isEmpty()) SettingsNoSearchResults(query)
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
                SettingsFoundFeatures(features, onFeature)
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
    features: List<Feature>,
    onFeature: (Feature) -> Unit,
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
                if (features.isEmpty()) SettingsNoSearchResults(query)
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
            SettingsFoundFeatures(features, onFeature)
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
    val focusLog by app.focus.history.collectAsState()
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
        in InNotebookCategories -> WritingSettings(category, settings, repo, highlightedId)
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
                SettingsSectionLabel("Settings of your devices")
                Box(Modifier.flashScrollTarget(highlightedId == "settings_sets")) { SettingsSetsCard(highlightedId == "settings_sets") }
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
                FocusSettingsWired(highlightStats = highlightedId == "focus_stats")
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
        else -> {}
    }
}

/** Under the settings that match: features that aren't settings. */
@Composable
internal fun SettingsFoundFeatures(features: List<Feature>, onFeature: (Feature) -> Unit) {
    if (features.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("FEATURES", style = OiType.Caps.copy(fontSize = 11.5.sp), color = Oi.colors.textMuted, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        features.forEach { f -> FeatureRow(f) { onFeature(f) } }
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
            SettingsSectionLabel("PDF files")
            Box(Modifier.flashScrollTarget(highlightedId == "original_pdfs")) { OriginalPdfsCard(highlightedId == "original_pdfs") }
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
    val focusLog by app.focus.history.collectAsState()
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
        SettingsCategoryMeta(SettingsCategory.TOOLBAR, status = "${settings.toolbarPosition.label} · $shownTools of ${settings.toolOrder.size} tools"),
        SettingsCategoryMeta(SettingsCategory.PEN_ERASER, status = "Pressure, scribble to erase, straight lines"),
        SettingsCategoryMeta(SettingsCategory.HOVER_TAPS, status = "Hovering pen and finger taps"),
        SettingsCategoryMeta(SettingsCategory.TABS_SCROLLING, status = "Notebook tabs and the fast-scroll handle"),
        SettingsCategoryMeta(SettingsCategory.FONTS, status = ownFonts().size.let { if (it == 0) "Add your own" else if (it == 1) "1 font of yours" else "$it fonts of yours" }),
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
            id = "googlefonts",
            name = "Google Fonts",
            summary = "Font previews and downloads when you browse them",
            statusLabel = "Only when you tap",
            statusKind = PrivacyStatusKind.ON_DEMAND,
            targetCategory = SettingsCategory.FONTS,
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

/** 500 → "0.5 s". */
internal fun hoverDelayLabel(ms: Int) = "%.1f s".format(java.util.Locale.ROOT, ms / 1000f)

/** What the settings search finds: settings, and features that aren't settings but were maybe meant. */
@Composable
internal fun rememberSettingsSearch(query: String): Pair<List<SettingsSearchEntry>, List<Feature>> {
    val index = remember { settingsSearchIndex() }
    val asked = query.trim()
    return remember(asked) {
        if (asked.isEmpty()) return@remember emptyList<SettingsSearchEntry>() to emptyList<Feature>()
        val features = FeatureSearch.find(asked).found
        val plain = index.filter { e -> listOf(e.title, e.path, e.keywords).any { it.contains(asked, ignoreCase = true) } }
        // Settings people call something else ("black background", or with a typo).
        val called = features.mapNotNull { f -> (f.place as? Place.InSettings)?.let { p -> index.firstOrNull { it.id == p.entry } } }
        (plain + called).distinctBy { it.id } to features.filter { it.place !is Place.InSettings }.take(4)
    }
}

internal fun settingsSearchIndex(): List<SettingsSearchEntry> = listOf(
    SettingsSearchEntry("appearance_theme", "Theme", "Appearance", SettingsCategory.APPEARANCE, "system light dark mode colour"),
    SettingsSearchEntry("appearance_pure_black", "Pure black", "Appearance", SettingsCategory.APPEARANCE, "amoled oled theme dark true black"),
    SettingsSearchEntry("appearance_awake", "Keep the screen awake", "Appearance", SettingsCategory.APPEARANCE, "dim lock battery"),
    SettingsSearchEntry("appearance_hover_dot", "Dot under the pen", "Hover and taps › Hovering pen", SettingsCategory.HOVER_TAPS, "hover stylus s pen cursor pointer ink colour width eraser size"),
    SettingsSearchEntry("appearance_hover_tools", "Tool settings", "Hover and taps › Hovering pen", SettingsCategory.HOVER_TAPS, "hover stylus s pen toolbar options bar"),
    SettingsSearchEntry("appearance_hover_notebooks", "Notebooks on the Back button", "Hover and taps › Hovering pen", SettingsCategory.HOVER_TAPS, "hover stylus s pen recent all library switch"),
    SettingsSearchEntry("appearance_hover_previews", "Previews of notebooks and pages", "Hover and taps › Hovering pen", SettingsCategory.HOVER_TAPS, "hover stylus s pen preview peek thumbnail"),
    SettingsSearchEntry("appearance_hover_delay", "Wait before something opens", "Hover and taps › Hovering pen", SettingsCategory.HOVER_TAPS, "hover stylus s pen delay time seconds"),
    SettingsSearchEntry("appearance_darken_pics", "Darken pictures in night mode", "Appearance", SettingsCategory.APPEARANCE, "dark paper invert images"),
    SettingsSearchEntry("appearance_night_black", "Pure black night mode", "Appearance", SettingsCategory.APPEARANCE, "dark paper amoled oled black background pages grey gray"),
    SettingsSearchEntry("notebooks_tabs", "Notebook tabs", "Tabs and scrolling", SettingsCategory.TABS_SCROLLING, "tab strip open switch several multiple"),
    SettingsSearchEntry("notebooks_fast_scroll", "Fast-scroll handle", "Tabs and scrolling", SettingsCategory.TABS_SCROLLING, "scrollbar scroll bar thumb long pdf left right side"),
    SettingsSearchEntry("notebooks_position", "Toolbar position", "Toolbar", SettingsCategory.TOOLBAR, "top bottom left right"),
    SettingsSearchEntry("notebooks_tools", "Tools order and visibility", "Toolbar", SettingsCategory.TOOLBAR, "pen highlighter eraser lasso shapes reset"),
    SettingsSearchEntry("notebooks_pressure", "Pressure", "Pen and eraser", SettingsCategory.PEN_ERASER, "pen width thickness sensitivity force"),
    SettingsSearchEntry("notebooks_back_to_pen", "Back to the pen after erasing", "Pen and eraser", SettingsCategory.PEN_ERASER, "eraser pen switch"),
    SettingsSearchEntry("notebooks_eraser_grows", "Eraser grows when moving fast", "Pen and eraser", SettingsCategory.PEN_ERASER, "eraser size speed bigger dynamic"),
    SettingsSearchEntry("notebooks_scribble_erase", "Scribble to erase", "Pen and eraser", SettingsCategory.PEN_ERASER, "gesture scratch"),
    SettingsSearchEntry("notebooks_hold_straight", "Hold to draw shapes", "Pen and eraser", SettingsCategory.PEN_ERASER, "hold to straighten straight line ruler shape circle rectangle square triangle arrow angle degrees"),
    SettingsSearchEntry("notebooks_tap_links", "Open your links with one tap", "Pen and eraser", SettingsCategory.PEN_ERASER, "hyperlink url tap hold badge jump web page"),
    SettingsSearchEntry("notebooks_pdf_links", "Open PDF links with the pen", "Pen and eraser", SettingsCategory.PEN_ERASER, "hyperlink table of contents url tap web"),
    SettingsSearchEntry("notebooks_double_tap", "Double tap to zoom", "Hover and taps › Finger taps", SettingsCategory.HOVER_TAPS, "gesture fit page content width margins whole page crop"),
    SettingsSearchEntry("notebooks_finger_taps", "Tap with two or three fingers", "Hover and taps › Finger taps", SettingsCategory.HOVER_TAPS, "gesture undo redo two-finger three-finger last tool eraser night"),
    SettingsSearchEntry("fonts_google", "Browse Google Fonts", "Fonts", SettingsCategory.FONTS, "font typeface download handwriting serif lettering preview"),
    SettingsSearchEntry("fonts_file", "Add a font file", "Fonts", SettingsCategory.FONTS, "font typeface ttf otf import install custom own"),
    SettingsSearchEntry("hw_toggle", "Handwriting recognition and search", "Handwriting & search", SettingsCategory.HANDWRITING, "ml kit search convert"),
    SettingsSearchEntry("hw_lang", "Handwriting language", "Handwriting & search", SettingsCategory.HANDWRITING, "english hindi language"),
    SettingsSearchEntry("hw_pdf", "Search text in imported PDFs", "Handwriting & search", SettingsCategory.HANDWRITING, "latin ocr pdf"),
    SettingsSearchEntry("ai_mobile_data", "Download over mobile data too", "AI › On this tablet", SettingsCategory.AI, "hotspot wifi metered"),
    SettingsSearchEntry("ai_summary_model", "Summaries model", "AI › Summaries", SettingsCategory.AI, "gemma qwen speed test download import"),
    SettingsSearchEntry("ai_cloud", "Claude and Gemini API keys", "AI › Cloud AI", SettingsCategory.AI, "anthropic google key picture"),
    SettingsSearchEntry("settings_sets", "Save this device's settings", "Google Drive", SettingsCategory.DRIVE, "backup restore settings pens toolbar palettes copy other device tablet phone new reinstall file export import preferences"),
    SettingsSearchEntry("drive_sync", "Google Drive backup", "Google Drive", SettingsCategory.DRIVE, "connect sync pdf copies quality template dpi audio recordings"),
    SettingsSearchEntry("todo_sync", "Sync tasks with Todoist", "To-do", SettingsCategory.TODO, "token project none disconnect"),
    SettingsSearchEntry("focus_stats", "Focus stats", "Focus", SettingsCategory.FOCUS, "study time calendar streak daily goal history chart"),
    SettingsSearchEntry("focus_length", "Focus length", "Focus › Durations", SettingsCategory.FOCUS, "timer minutes"),
    SettingsSearchEntry("focus_short_break", "Short break", "Focus › Durations", SettingsCategory.FOCUS, "timer minutes"),
    SettingsSearchEntry("focus_long_break", "Long break", "Focus › Durations", SettingsCategory.FOCUS, "timer minutes interval"),
    SettingsSearchEntry("focus_behaviour", "Auto-start breaks, screen awake, sound, vibrate, link tasks", "Focus › Behaviour & alerts", SettingsCategory.FOCUS, "notifications alarm end on time"),
    SettingsSearchEntry("storage_cache", "Storage used and clear cache", "Storage & privacy", SettingsCategory.STORAGE_PRIVACY, "space disk mb gb thumbnails"),
    SettingsSearchEntry("notes_folder", "Notes folder", "Storage & privacy", SettingsCategory.STORAGE_PRIVACY, "backup back up restore save location directory syncthing nas sd card files deleted trash bin"),
    SettingsSearchEntry("original_pdfs", "Edit PDFs in their original file", "Storage & privacy › PDF files", SettingsCategory.STORAGE_PRIVACY, "write into pdf save back without importing exporting source file same file annotate in place"),
    SettingsSearchEntry("privacy_services", "What leaves this tablet", "Storage & privacy", SettingsCategory.STORAGE_PRIVACY, "drive todoist claude gemini huggingface github google fonts"),
    SettingsSearchEntry("privacy_policy", "Privacy policy", "Storage & privacy", SettingsCategory.STORAGE_PRIVACY, "data legal browser"),
    SettingsSearchEntry("about_update", "Check for updates", "About › Version & updates", SettingsCategory.ABOUT, "version gpl github install"),
    SettingsSearchEntry("about_news", "What's new", "About › What's new & feedback", SettingsCategory.ABOUT, "changelog changes version history release notes"),
    SettingsSearchEntry("about_news_features", "Find a feature", "About › What's new & feedback", SettingsCategory.ABOUT, "help how to guide manual tutorial list where"),
    SettingsSearchEntry("about_news_feedback", "Report a bug", "About › What's new & feedback", SettingsCategory.ABOUT, "feedback problem issue github contact"),
    SettingsSearchEntry("about_news_suggest", "Suggest a feature", "About › What's new & feedback", SettingsCategory.ABOUT, "feedback request idea wish github contact"),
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
