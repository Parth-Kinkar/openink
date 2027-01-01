package io.github.parthkinkar.openink.ui

import androidx.compose.runtime.Immutable

/** Kind of dot rendered on the Graph canvas. */
enum class GraphNodeKind { NOTEBOOK, TAG, KEY_TERM, AI_TOPIC, FOLDER }

/** Kind of connection line rendered on the Graph canvas (distinguishable without colour alone). */
enum class GraphEdgeKind { MY_LINK, TAG, KEY_TERM, AI_TOPIC, FOLDER }

/** Progressive zoom tiers shown on the Graph zoom pill and used for label decluttering. */
enum class GraphZoomLevel(val label: String) {
    FAR("Far"),
    MEDIUM("Mid"),
    CLOSE("Close"),
}

/** Overall data/availability state for the Graph view. */
enum class GraphAvailability { READY, EMPTY_LIBRARY, NO_CONNECTIONS, ALL_FILTERS_OFF }

/** One dot in the Graph view. Layout coordinates (x, y) are supplied by the caller. */
@Immutable
data class GraphDotUi(
    val id: String,
    val label: String,
    val kind: GraphNodeKind,
    val colorArgb: Int? = null,
    val size: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
    val subtitle: String = "",
    val notebookId: String? = null,
    val suggested: Boolean = false,
    val tagExists: Boolean = false,
    val connectionCount: Int = 0,
    val isHub: Boolean = false,
)

/** One edge between two Graph dots. */
@Immutable
data class GraphLineUi(
    val from: String,
    val to: String,
    val kind: GraphEdgeKind,
    val strength: Float = 1f,
    val reason: String? = null,
    val fromLabel: String? = null,
    val toLabel: String? = null,
    val fromPage: Int? = null,
    val toPage: Int? = null,
    val fromNotebookId: String? = null,
    val toNotebookId: String? = null,
)

/** Filter bar and popover state for the Graph canvas. */
@Immutable
data class GraphFilterState(
    val showMyLinks: Boolean = true,
    val showTags: Boolean = true,
    val showKeyTerms: Boolean = true,
    val showAiTopics: Boolean = true,
    val showFolders: Boolean = false,
    val folderScopeId: String? = null,
    val folderScopeName: String = "All folders",
    /** Live 0f..1f slider ("fewer" .. "more" key terms). */
    val keyTermLevel: Float = 0.5f,
    val shownTermCount: Int = 0,
) {
    val activeKindCount: Int
        get() = listOf(showMyLinks, showTags, showKeyTerms, showAiTopics, showFolders).count { it }
}

/** One row in a selected notebook card or the Related notes panel. */
@Immutable
data class RelatedNoteItemUi(
    val id: String,
    val notebookId: String,
    val title: String,
    val folderName: String = "",
    val pageNumber: Int? = null,
    val reason: String = "",
    val isOutgoing: Boolean = false,
)

/** One shared key term chip shown in a selected notebook card. */
@Immutable
data class RelatedKeyTermUi(
    val term: String,
    val pagesLabel: String = "",
)

/** Suggested AI topic chip (Release 2) awaiting acceptance or dismissal. */
@Immutable
data class SuggestedTopicUi(
    val id: String,
    val name: String,
    val isExistingTag: Boolean = false,
    val existingColorArgb: Int? = null,
)

/** A tag of the selected notebook, how many notes have it, and its dot. */
@Immutable
data class GraphTagUi(val name: String, val notes: Int, val dotId: String, val colorArgb: Int?)

/** Details card when a notebook dot is selected in Graph. */
@Immutable
data class GraphSelectedNotebookUi(
    val notebookId: String,
    val title: String,
    val folderName: String,
    val pageSummary: String,
    val myLinks: List<RelatedNoteItemUi> = emptyList(),
    val tagConnections: List<GraphTagUi> = emptyList(),
    /** Ready to show ("Today 14:20"); null = unknown. */
    val created: String? = null,
    val changed: String? = null,
    val keyTerms: List<RelatedKeyTermUi> = emptyList(),
    val suggestedTopics: List<SuggestedTopicUi> = emptyList(),
)

/** One notebook + matching pages entry under a selected key term, tag, or AI topic. */
@Immutable
data class TermNotebookMatchUi(
    val notebookId: String,
    val title: String,
    val folderName: String,
    val pagesLabel: String,
    val firstPage: Int? = null,
    val colorArgb: Int? = null,
)

/** Details card when a key term, tag, or AI topic dot is selected in Graph. */
@Immutable
data class GraphSelectedTermUi(
    val nodeId: String,
    val title: String,
    val kind: GraphNodeKind,
    val subtitle: String,
    val colorArgb: Int? = null,
    val suggested: Boolean = false,
    val matches: List<TermNotebookMatchUi> = emptyList(),
)

/** Notebook with zero connections shown in the Unconnected list. */
@Immutable
data class UnconnectedNotebookUi(
    val notebookId: String,
    val title: String,
    val subtitle: String,
)

/** Hidden key term shown in the Hidden terms list. */
@Immutable
data class HiddenTermUi(
    val term: String,
    val noteCount: Int = 0,
)

// ---- AI Topics (Release 2) ----------------------------------------------------------------------

enum class AiTopicsScope(val label: String) {
    THIS_NOTE("This note"),
    FOLDER("A folder"),
    LIBRARY("Whole library"),
}

enum class AiTopicsProvider(val label: String) {
    THIS_TABLET("This tablet"),
    CLAUDE("Claude"),
    GEMINI("Gemini"),
}

enum class AiTopicsPhase { IDLE, RUNNING, NO_MODEL_OR_KEY, FAILED, REVIEW }

@Immutable
data class NotebookTopicSuggestionsUi(
    val notebookId: String,
    val title: String,
    val subtitle: String,
    val topics: List<SuggestedTopicUi>,
)

@Immutable
data class AiTopicsRunUi(
    val enabled: Boolean = false,
    val phase: AiTopicsPhase = AiTopicsPhase.IDLE,
    val scope: AiTopicsScope = AiTopicsScope.LIBRARY,
    val folderId: String? = null,
    val folderName: String = "Choose folder",
    val provider: AiTopicsProvider = AiTopicsProvider.THIS_TABLET,
    val readAllAgain: Boolean = false,
    val providerNotice: String? = null,
    val targetNoteCount: Int = 0,
    val readCount: Int = 0,
    val totalCount: Int = 0,
    val errorMessage: String? = null,
    val reviewGroups: List<NotebookTopicSuggestionsUi> = emptyList(),
)

/** Complete stateless UI model for [GraphPage]. */
@Immutable
data class GraphUiState(
    val availability: GraphAvailability = GraphAvailability.NO_CONNECTIONS,
    val searchQuery: String = "",
    val dots: List<GraphDotUi> = emptyList(),
    val lines: List<GraphLineUi> = emptyList(),
    val selectedDotId: String? = null,
    val selectedLine: GraphLineUi? = null,
    val selectedNotebook: GraphSelectedNotebookUi? = null,
    val selectedTerm: GraphSelectedTermUi? = null,
    val focusNotebookId: String? = null,
    val focusNotebookTitle: String? = null,
    val focusSteps: Int = 1,
    val filters: GraphFilterState = GraphFilterState(),
    val unconnectedNotes: List<UnconnectedNotebookUi> = emptyList(),
    val hiddenTerms: List<HiddenTermUi> = emptyList(),
    val recognitionOff: Boolean = false,
    val indexingProgress: Pair<Int, Int>? = null,
    val aiTopics: AiTopicsRunUi = AiTopicsRunUi(),
)

/** Callbacks invoked by [GraphPage]. Left as lambdas for backend wiring. */
@Immutable
data class GraphActions(
    val onSearchQuery: (String) -> Unit = {},
    val onSelectDot: (String?) -> Unit = {},
    val onDragDot: (String, Float, Float) -> Unit = { _, _, _ -> },
    val onSelectLine: (GraphLineUi?) -> Unit = {},
    val onOpenNotebook: (String, Int?) -> Unit = { _, _ -> },
    val onFocusNotebook: (String) -> Unit = {},
    val onFocusSteps: (Int) -> Unit = {},
    val onExitFocus: () -> Unit = {},
    val onFilterChange: (GraphFilterState) -> Unit = {},
    val onResetFilters: () -> Unit = {},
    val onMakeTermTag: (String) -> Unit = {},
    val onHideTerm: (String) -> Unit = {},
    val onShowHiddenTerm: (String) -> Unit = {},
    val onAddTagToUnconnected: (String) -> Unit = {},
    val onLinkFromUnconnected: (String) -> Unit = {},
    val onFindTopicsConfigChange: (AiTopicsScope, String?, AiTopicsProvider, Boolean) -> Unit = { _, _, _, _ -> },
    val onStartFindTopics: () -> Unit = {},
    val onCancelFindTopics: () -> Unit = {},
    val onAcceptTopic: (String, String) -> Unit = { _, _ -> },
    val onRejectTopic: (String, String) -> Unit = { _, _ -> },
    val onAcceptAllTopics: (String?) -> Unit = {},
)

// ---- Editor Links & Related Notes Panel ---------------------------------------------------------

@Immutable
data class RelatedNotesUiState(
    val linksFromHere: List<RelatedNoteItemUi> = emptyList(),
    val linkedFrom: List<RelatedNoteItemUi> = emptyList(),
    val related: List<RelatedNoteItemUi> = emptyList(),
    val suggestedTopics: List<SuggestedTopicUi> = emptyList(),
    val recognitionOff: Boolean = false,
    val canLinkCurrentPage: Boolean = true,
)

@Immutable
data class RelatedNotesActions(
    val onOpenNote: (String, Int?) -> Unit = { _, _ -> },
    val onLinkToNote: (RelatedNoteItemUi) -> Unit = {},
    val onShowInGraph: () -> Unit = {},
    val onAcceptTopic: (String) -> Unit = {},
    val onRejectTopic: (String) -> Unit = {},
    val onAcceptAllTopics: () -> Unit = {},
)

@Immutable
data class LinkPickerFolderUi(
    val id: String,
    val name: String,
    val count: Int,
    val colorArgb: Int? = null,
)

@Immutable
data class NoteLinkTargetUi(
    val notebookId: String,
    val title: String,
    val folderName: String,
    val isCanvas: Boolean,
    val pageCount: Int,
)

@Immutable
data class LinkPickerPageUi(
    val pageIndex: Int,
    val label: String,
    val isCurrentPage: Boolean = false,
)

@Immutable
data class LinkPickerState(
    val open: Boolean = false,
    val query: String = "",
    val recentNotebooks: List<NoteLinkTargetUi> = emptyList(),
    val folders: List<LinkPickerFolderUi> = emptyList(),
    val activeFolderName: String? = null,
    val notebooksInFolder: List<NoteLinkTargetUi> = emptyList(),
    val selectedNotebook: NoteLinkTargetUi? = null,
    val pages: List<LinkPickerPageUi> = emptyList(),
    val selectedPageIndex: Int? = null,
    /** A picked canvas: whether the place it was last left at is known, and picked. */
    val hasLastPlace: Boolean = false,
    val atLastPlace: Boolean = false,
)

@Immutable
data class LinkPickerActions(
    val onQueryChange: (String) -> Unit = {},
    val onOpenFolder: (String?) -> Unit = {},
    val onSelectNotebook: (String) -> Unit = {},
    val onBackToNotebooks: () -> Unit = {},
    val onSelectPage: (Int?) -> Unit = {},
    val onConfirm: (notebookId: String, pageIndex: Int?) -> Unit = { _, _ -> },
    val onDismiss: () -> Unit = {},
)

@Immutable
data class OnPageLinkPopoverUi(
    val linkId: String,
    val targetNotebookId: String?,
    val targetTitle: String,
    val targetSubtitle: String,
    val targetMissing: Boolean = false,
    /** A web or email address, not a note. */
    val web: Boolean = false,
)

@Immutable
data class OnPageLinkPopoverActions(
    val onOpen: () -> Unit = {},
    val onChange: () -> Unit = {},
    val onRemove: () -> Unit = {},
)

@Immutable
data class BackJumpUi(
    /** 1-based; null on a canvas. */
    val page: Int?,
    /** The other notebook it's in, or null. */
    val notebook: String? = null,
)
