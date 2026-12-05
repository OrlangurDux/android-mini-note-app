package app.mininote.mininote.ui.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mininote.mininote.data.connectivity.ConnectivityObserver
import app.mininote.mininote.data.local.db.entity.CategoryEntity
import app.mininote.mininote.data.local.db.entity.NoteEntity
import app.mininote.mininote.data.local.prefs.SettingsDataStore
import app.mininote.mininote.data.remote.ApiResult
import app.mininote.mininote.data.repository.AuthRepository
import app.mininote.mininote.data.repository.CategoriesRepository
import app.mininote.mininote.data.repository.NotesRepository
import app.mininote.mininote.sync.SyncScheduler
import app.mininote.mininote.util.descendantsOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Комбинируемый фильтр (спека v2.1 §6.18): три независимых измерения — статус, категория
 * (с вложенными) и избранное — накладываются одновременно по AND. Все пустые = "Все". */
data class NotesFilter(
    val status: String? = null,
    val categoryLocalId: Long? = null,
    val starred: Boolean = false,
) {
    val isEmpty: Boolean get() = status == null && categoryLocalId == null && !starred
}

/** Формат для DataStore: активные части через "+" в фиксированном порядке —
 * "status:<apiValue>+category:<localId>+starred", отсутствующие измерения опускаются;
 * "all" — всё сброшено. Легаси-значения единого фильтра ("starred", "category:5", "status:draft")
 * декодируются тем же кодом — они просто части без "+". */
fun NotesFilter.encode(): String {
    val parts = mutableListOf<String>()
    status?.let { parts += "status:$it" }
    categoryLocalId?.let { parts += "category:$it" }
    if (starred) parts += "starred"
    return if (parts.isEmpty()) "all" else parts.joinToString("+")
}

fun decodeNotesFilter(raw: String?): NotesFilter {
    if (raw.isNullOrBlank() || raw == "all") return NotesFilter()
    var status: String? = null
    var categoryLocalId: Long? = null
    var starred = false
    raw.split("+").forEach { part ->
        when {
            part == "starred" -> starred = true
            part.startsWith("status:") -> status = part.removePrefix("status:")
            part.startsWith("category:") -> categoryLocalId = part.removePrefix("category:").toLongOrNull()
        }
    }
    return NotesFilter(status = status, categoryLocalId = categoryLocalId, starred = starred)
}

/** AND-комбинация измерений. Категория-фильтр включает заметки дочерних категорий — выбрав
 * родителя, пользователь ожидает увидеть всё поддерево, а не только заметки без вложенности. */
fun matchesNotesFilter(note: NoteEntity, filter: NotesFilter, categories: List<CategoryEntity>): Boolean {
    if (filter.status != null && note.status != filter.status) return false
    if (filter.starred && !note.isStarred) return false
    if (filter.categoryLocalId != null) {
        val inTree = note.categoryLocalId == filter.categoryLocalId ||
            note.categoryLocalId in descendantsOf(filter.categoryLocalId, categories)
        if (!inTree) return false
    }
    return true
}

data class NotesListUiState(
    val notes: List<NoteEntity> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val filter: NotesFilter = NotesFilter(),
    val searchQuery: String = "",
    val isSearchVisible: Boolean = false,
    val searchResults: List<NoteEntity>? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val isOffline: Boolean = false,
    val isSyncing: Boolean = false,
) {
    val displayedNotes: List<NoteEntity>
        get() = if (searchQuery.isNotBlank()) {
            searchResults.orEmpty()
        } else {
            notes.filter { note -> matchesNotesFilter(note, filter, categories) }
        }
}

private data class LocalUiState(
    val filter: NotesFilter = NotesFilter(),
    val searchQuery: String = "",
    val isSearchVisible: Boolean = false,
    val searchResults: List<NoteEntity>? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

@OptIn(FlowPreview::class)
@HiltViewModel
class NotesListViewModel @Inject constructor(
    private val notesRepository: NotesRepository,
    private val categoriesRepository: CategoriesRepository,
    private val authRepository: AuthRepository,
    private val connectivityObserver: ConnectivityObserver,
    private val syncScheduler: SyncScheduler,
    private val settingsDataStore: SettingsDataStore,
) : ViewModel() {

    private val localState = MutableStateFlow(LocalUiState())
    private val searchQueryState = MutableStateFlow("")

    private val _sessionExpired = Channel<Unit>(Channel.CONFLATED)
    val sessionExpired = _sessionExpired.receiveAsFlow()

    val uiState: StateFlow<NotesListUiState> = combine(
        notesRepository.observeNotes(),
        categoriesRepository.observeCategories(),
        localState,
        connectivityObserver.observe(),
        syncScheduler.observeSyncing(),
    ) { notes, categories, local, isOnline, isSyncing ->
        NotesListUiState(
            notes = notes,
            categories = categories,
            // Сохранённая категория могла быть удалена — тогда снимается только измерение
            // категории, остальные измерения комбинации сохраняются (спека §6.18).
            filter = local.filter.let { f ->
                if (f.categoryLocalId != null && categories.none { it.localId == f.categoryLocalId }) {
                    f.copy(categoryLocalId = null)
                } else {
                    f
                }
            },
            searchQuery = local.searchQuery,
            isSearchVisible = local.isSearchVisible,
            searchResults = local.searchResults,
            isLoading = local.isLoading,
            errorMessage = local.errorMessage,
            isOffline = !isOnline,
            isSyncing = isSyncing,
        )
        // Eagerly, не WhileSubscribed: этот экран — постоянный "хаб" (список переживает визиты в
        // NoteDetailScreen на той же backstack-записи). WhileSubscribed отписывается от Room-Flow,
        // пока список не виден, и при возврате первый кадр показывает устаревшее значение из кэша
        // StateFlow, пока апстрим не перезапустится и не догонит — на практике это выглядело как
        // "новая заметка не появилась в списке после сохранения". Eagerly держит подписку живой
        // всё время жизни ViewModel, так что .value всегда актуален к моменту возврата на экран.
    }.stateIn(viewModelScope, SharingStarted.Eagerly, NotesListUiState())

    init {
        refresh()
        // Фильтр живёт в DataStore: переживает закрытие приложения, и его же выставляет вкладка
        // "Категории". Смена фильтра закрывает поиск — иначе результаты поиска перекрыли бы фильтр.
        viewModelScope.launch {
            settingsDataStore.notesFilter.distinctUntilChanged().collect { raw ->
                val filter = decodeNotesFilter(raw)
                localState.update {
                    if (it.filter == filter) it else it.copy(filter = filter, searchQuery = "", isSearchVisible = false, searchResults = null)
                }
                searchQueryState.value = localState.value.searchQuery
            }
        }
        viewModelScope.launch {
            searchQueryState
                .debounce(350)
                .distinctUntilChanged()
                .collect { query ->
                    if (query.isBlank()) {
                        localState.update { it.copy(searchResults = null) }
                        return@collect
                    }
                    val results = notesRepository.search(query)
                    localState.update { it.copy(searchResults = results) }
                }
        }
        // Периодическая проверка истечения токена, пока пользователь находится в приложении
        // (см. план: без сети переавторизоваться всё равно нельзя — refresh-эндпоинта нет).
        viewModelScope.launch {
            while (isActive) {
                delay(SESSION_CHECK_INTERVAL_MS)
                if (!authRepository.isLoggedIn()) {
                    _sessionExpired.send(Unit)
                    break
                }
            }
        }
    }

    /** Пул (не пуш — та половина уходит в outbox) серверного состояния. Ошибку показываем только
     * если она не объясняется банальным отсутствием сети (для офлайна есть отдельный баннер). */
    fun refresh() {
        viewModelScope.launch {
            localState.update { it.copy(isLoading = true, errorMessage = null) }
            val categoriesResult = categoriesRepository.refresh()
            val notesResult = notesRepository.refresh()
            val error = (categoriesResult as? ApiResult.Failure)?.message
                ?: (notesResult as? ApiResult.Failure)?.message
            val showError = error != null && connectivityObserver.isOnlineNow()
            localState.update { it.copy(isLoading = false, errorMessage = if (showError) error else null) }
        }
    }

    /** Ручная синхронизация: push очереди + pull (то же, что делает фоновый воркер). */
    fun onSyncNow() {
        syncScheduler.enqueueOneTime()
    }

    /** Чип "Все" — не измерение, а сброс: очищает все измерения сразу. */
    fun onResetFilters() = applyFilter(NotesFilter())

    /** Повторный тап по активному чипу статуса снимает именно его, не трогая остальные измерения. */
    fun onStatusToggle(status: String) {
        val current = localState.value.filter
        applyFilter(current.copy(status = if (current.status == status) null else status))
    }

    /** Выбор категории в листе; повторный тап по уже активной снимает измерение (null — тоже снятие). */
    fun onCategorySelected(localId: Long?) {
        val current = localState.value.filter
        val newCategory = when {
            localId == null -> null
            current.categoryLocalId == localId -> null
            else -> localId
        }
        applyFilter(current.copy(categoryLocalId = newCategory))
    }

    /** Звезда — самостоятельный переключатель, независимый от статуса и категории. */
    fun onStarredChange(enabled: Boolean) {
        applyFilter(localState.value.filter.copy(starred = enabled))
    }

    private fun applyFilter(filter: NotesFilter) {
        localState.update { it.copy(filter = filter) }
        viewModelScope.launch { settingsDataStore.setNotesFilter(filter.encode()) }
    }

    fun onSearchQueryChange(query: String) {
        localState.update { it.copy(searchQuery = query) }
        searchQueryState.value = query
    }

    fun onToggleSearchVisible() {
        localState.update {
            val visible = !it.isSearchVisible
            it.copy(
                isSearchVisible = visible,
                searchQuery = if (visible) it.searchQuery else "",
                searchResults = if (visible) it.searchResults else null,
            )
        }
        if (!localState.value.isSearchVisible) searchQueryState.value = ""
    }

    fun onToggleStar(note: NoteEntity) {
        viewModelScope.launch { notesRepository.toggleStarred(note.localId, note) }
    }

    private companion object {
        const val SESSION_CHECK_INTERVAL_MS = 60_000L
    }
}
