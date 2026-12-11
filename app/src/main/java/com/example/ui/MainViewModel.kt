package com.example.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AiRepository
import com.example.data.BundledContent
import com.example.data.FeedSyncStatus
import com.example.data.ListDensity
import com.example.data.PreferencesRepository
import com.example.data.StandardTranslationRepository
import com.example.data.StudyPost
import com.example.data.StudyRepository
import com.example.data.SubjectMatcher
import com.example.data.TextSizePreset
import com.example.data.TranslationLanguage
import com.example.data.TranslationResult
import com.example.data.UserPreferences
import com.example.ui.theme.AppThemeMode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val TAG = "MainViewModel"

@Immutable
data class ThemeSettings(
  val themeMode: AppThemeMode = AppThemeMode.LIGHT,
  val eyeComfortPaperMode: Boolean = false,
)

@Immutable
sealed interface TranslateUiState {
  data object Idle : TranslateUiState

  data class Loading(val targetLanguage: TranslationLanguage) : TranslateUiState

  data class Success(val result: TranslationResult) : TranslateUiState

  data class Error(
    val targetLanguage: TranslationLanguage,
    val message: String,
  ) : TranslateUiState
}

@Immutable
data class MainUiState(
  val posts: List<StudyPost> = BundledContent.fallbackPosts,
  val selectedClassFilter: String = "All",
  val searchQuery: String = "",
  val searchClassFilter: String = "All",
  val preferences: UserPreferences = UserPreferences(),
  val syncStatus: FeedSyncStatus = FeedSyncStatus(cachedPostsCount = BundledContent.fallbackPosts.size),
  val statusBannerMessage: String? = null,
) {
  val postsById: Map<String, StudyPost> by lazy(LazyThreadSafetyMode.NONE) {
    posts.associateBy { it.id }
  }

  val recentFilteredPosts: List<StudyPost> by lazy(LazyThreadSafetyMode.NONE) {
    if (selectedClassFilter == "All") {
      posts
    } else {
      posts.filter { post -> matchesFilterPill(post, selectedClassFilter) }
    }
  }

  val searchResults: List<StudyPost> by lazy(LazyThreadSafetyMode.NONE) {
    val q = searchQuery.trim().lowercase()
    if (q.isBlank() && searchClassFilter == "All") {
      posts
    } else {
      posts.filter { post ->
        val classMatches =
          searchClassFilter == "All" || matchesFilterPill(post, searchClassFilter)
        val queryMatches = q.isBlank() || post.searchableLower.contains(q)
        classMatches && queryMatches
      }
    }
  }

  private val subjectQueryCache = ConcurrentHashMap<String, List<StudyPost>>()

  private fun matchesFilterPill(post: StudyPost, filter: String): Boolean {
    if (filter.equals("Study Material", ignoreCase = true)) {
      return post.labels.any {
        it.equals("Study Material", ignoreCase = true) ||
          it.contains("Study Material", ignoreCase = true)
      }
    }

    val labelOrTitleMatch =
      SubjectMatcher.postMatchesClass(post, filter) ||
        SubjectMatcher.postMatchesSubject(post, filter) ||
        post.materialCategory.equals(filter, ignoreCase = true)

    if (labelOrTitleMatch) return true

    return when {
      filter.equals("Notice", ignoreCase = true) || filter.equals("Board Notice", ignoreCase = true) ->
        post.classTag.equals("Notice", ignoreCase = true) ||
          post.classTag.equals("Board Notice", ignoreCase = true) ||
          post.labels.any { it.contains("notice", ignoreCase = true) || it.contains("circular", ignoreCase = true) } ||
          post.title.contains("board notice", ignoreCase = true) ||
          post.title.contains("cbse notice", ignoreCase = true) ||
          post.title.contains("date sheet", ignoreCase = true) ||
          NOTICE_WORD_REGEX.containsMatchIn(post.title)
      filter.equals("Question Papers", ignoreCase = true) ->
        post.materialCategory.contains("Question Paper", ignoreCase = true) ||
          post.labels.any {
            it.contains("question paper", ignoreCase = true) ||
              it.contains("pyq", ignoreCase = true) ||
              it.contains("sample paper", ignoreCase = true)
          } ||
          post.title.contains("question paper", ignoreCase = true) ||
          post.title.contains("sample paper", ignoreCase = true)
      filter.equals("Current Affairs", ignoreCase = true) ->
        post.title.contains("current affairs", ignoreCase = true)
      else -> false
    }
  }

  fun postsForSubject(
    className: String,
    subjectName: String,
    categoryTitle: String? = null,
  ): List<StudyPost> {
    val normalizedCategory =
      if (categoryTitle.isNullOrBlank() || categoryTitle.equals("All Posts", ignoreCase = true)) {
        ""
      } else {
        categoryTitle
      }
    val key = "$className|$subjectName|$normalizedCategory"
    return subjectQueryCache.getOrPut(key) {
      val exactSubject =
        if (normalizedCategory.isEmpty()) {
          posts.filter { post ->
            SubjectMatcher.postMatchesClass(post, className) &&
              SubjectMatcher.postMatchesSubject(post, subjectName)
          }
        } else {
          postsForSubject(className, subjectName, null)
        }
      if (normalizedCategory.isEmpty()) {
        exactSubject
      } else {
        exactSubject.filter { post -> SubjectMatcher.postMatchesCategory(post, normalizedCategory) }
      }
    }
  }

  val noticePosts: List<StudyPost> by lazy(LazyThreadSafetyMode.NONE) {
    posts.filter { post ->
      post.labels.any { label ->
        label.trim().equals("Notice", ignoreCase = true)
      }
    }
  }

  fun lastDayNotices(nowMs: Long = System.currentTimeMillis()): List<StudyPost> {
    val cutoffMs = nowMs - ONE_DAY_MILLIS
    return noticePosts
      .filter { post -> post.publishedEpochMs >= cutoffMs }
      .sortedByDescending { it.publishedEpochMs }
  }

  private companion object {
    const val ONE_DAY_MILLIS = 24L * 60L * 60L * 1000L
    val NOTICE_WORD_REGEX = Regex("\\bnotices?\\b", RegexOption.IGNORE_CASE)
  }

  val savedPosts: List<StudyPost> by lazy(LazyThreadSafetyMode.NONE) {
    posts.filter { it.id in preferences.savedPostIds }
  }

  fun countForClass(className: String): Int =
    posts.count { post -> SubjectMatcher.postMatchesClass(post, className) }

  val class10Count: Int
    get() {
      val actual = countForClass("Class 10")
      return if (syncStatus.isLiveConnected && actual > 0) actual else actual.coerceAtLeast(16)
    }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val studyRepository = StudyRepository(application)
  private val prefsRepository = PreferencesRepository(application)
  private val translationRepository: AiRepository = StandardTranslationRepository()

  private val _posts = MutableStateFlow(BundledContent.fallbackPosts)
  private val _selectedClassFilter = MutableStateFlow("All")
  private val _searchQuery = MutableStateFlow("")
  private val _searchClassFilter = MutableStateFlow("All")
  private val _syncStatus =
    MutableStateFlow(FeedSyncStatus(cachedPostsCount = BundledContent.fallbackPosts.size))
  private val _statusBannerMessage = MutableStateFlow<String?>(null)
  private val _translateUiState = MutableStateFlow<TranslateUiState>(TranslateUiState.Idle)
  val translateUiState: StateFlow<TranslateUiState> = _translateUiState.asStateFlow()
  private var translateJob: Job? = null
  private val translationCache = mutableMapOf<String, TranslationResult>()
  private val liveSyncApplied = AtomicBoolean(false)
  private val syncInFlight = AtomicBoolean(false)
  private var retrySyncJob: Job? = null
  private var autoRetryCount = 0
  @Volatile private var lastAutoSyncCompletedMs: Long = 0L

  private val connectivityManager =
    application.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
  private val networkCallback =
    object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) {
        if (!liveSyncApplied.get()) {
          syncFeed(silent = true)
        }
      }

      override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
        if (
          !liveSyncApplied.get() &&
            networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        ) {
          syncFeed(silent = true)
        }
      }
    }
  private var networkCallbackRegistered = false

  val preferences: StateFlow<UserPreferences> =
    prefsRepository.preferencesFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = UserPreferences(),
    )

  val themeSettings: StateFlow<ThemeSettings> =
    preferences
      .map { ThemeSettings(it.themeMode, it.eyeComfortPaperMode) }
      .distinctUntilChanged()
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ThemeSettings(),
      )

  val uiState: StateFlow<MainUiState> =
    combine(
      _posts,
      _selectedClassFilter,
      _searchQuery,
      _searchClassFilter,
      preferences,
      _syncStatus,
      _statusBannerMessage,
    ) { values ->
      @Suppress("UNCHECKED_CAST")
      val posts = values[0] as List<StudyPost>
      val classFilter = values[1] as String
      val searchQuery = values[2] as String
      val searchClassFilter = values[3] as String
      val prefs = values[4] as UserPreferences
      val sync = values[5] as FeedSyncStatus
      val banner = values[6] as String?

      MainUiState(
        posts = posts,
        selectedClassFilter = classFilter,
        searchQuery = searchQuery,
        searchClassFilter = searchClassFilter,
        preferences = prefs,
        syncStatus = sync.copy(cachedPostsCount = posts.size),
        statusBannerMessage = banner,
      )
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = MainUiState(),
    )

  init {
    runCatching {
      connectivityManager?.registerDefaultNetworkCallback(networkCallback)
      networkCallbackRegistered = true
    }
    // Launch instant cache read and silent live sync in parallel at t = 0ms
    viewModelScope.launch {
      val cached = studyRepository.loadCachedOrBundledPosts()
      if (!liveSyncApplied.get() && cached.isNotEmpty()) {
        _posts.value = cached
        _syncStatus.update { it.copy(cachedPostsCount = cached.size) }
      }
    }
    syncFeed(silent = true)
  }

  override fun onCleared() {
    if (networkCallbackRegistered) {
      runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
      networkCallbackRegistered = false
    }
    super.onCleared()
  }

  fun autoSyncIfStale(minIntervalMs: Long = 15_000L) {
    val now = System.currentTimeMillis()
    if (!liveSyncApplied.get() || now - lastAutoSyncCompletedMs >= minIntervalMs) {
      syncFeed(silent = true)
    }
  }

  fun selectClassFilter(classLabel: String) {
    _selectedClassFilter.value = classLabel
  }

  fun updateSearchQuery(query: String) {
    _searchQuery.value = query
  }

  fun updateSearchClassFilter(classLabel: String) {
    _searchClassFilter.value = classLabel
  }

  fun searchByLabel(label: String) {
    _searchClassFilter.value = "All"
    _searchQuery.value = label
  }

  fun toggleBookmark(postId: String) {
    viewModelScope.launch {
      prefsRepository.toggleBookmark(postId)
      val updatedIds = prefsRepository.preferencesFlow.first().savedPostIds
      val savedSnapshot = _posts.value.filter { it.id in updatedIds }
      studyRepository.persistSavedPostsSnapshot(savedSnapshot)
    }
  }

  fun findPostById(postId: String): StudyPost? =
    uiState.value.postsById[postId] ?: _posts.value.firstOrNull { it.id == postId }

  fun findPostByUrl(url: String): StudyPost? {
    fun normalizeUrl(raw: String): String =
      raw
        .replaceFirst("http://", "https://", ignoreCase = true)
        .substringBefore("?")
        .substringBefore("#")
        .trimEnd('/')
    val cleanTarget = normalizeUrl(url)
    return _posts.value.firstOrNull { post ->
      normalizeUrl(post.postUrl).equals(cleanTarget, ignoreCase = true)
    }
  }

  fun postsForSubject(className: String, subjectName: String, categoryTitle: String? = null): List<StudyPost> =
    uiState.value.postsForSubject(className, subjectName, categoryTitle)

  fun syncFeed(silent: Boolean = false) {
    if (!syncInFlight.compareAndSet(false, true)) return
    retrySyncJob?.cancel()
    viewModelScope.launch {
      try {
        if (!silent) {
          _syncStatus.update { it.copy(isSyncing = true, lastError = null) }
        }
        val autoCache = preferences.value.autoCacheOffline
        val result =
          studyRepository.syncLiveFeed(
            autoCacheOffline = autoCache,
            onPostsReady = { livePosts, isFinal ->
              // Avoid shrinking an already-loaded cache list with partial page 1 before remaining pages finish
              if (isFinal || livePosts.size >= _posts.value.size) {
                liveSyncApplied.set(true)
                autoRetryCount = 0
                if (postsDiffer(_posts.value, livePosts)) {
                  _posts.value = livePosts
                }
                _syncStatus.update { current ->
                  if (
                    !current.isSyncing &&
                      current.isLiveConnected &&
                      current.cachedPostsCount == livePosts.size &&
                      current.lastError == null
                  ) {
                    current
                  } else {
                    current.copy(
                      isSyncing = false,
                      isLiveConnected = true,
                      cachedPostsCount = livePosts.size,
                      lastError = null,
                    )
                  }
                }
              }
            },
          )
        result
          .onSuccess { livePosts ->
            lastAutoSyncCompletedMs = System.currentTimeMillis()
            prefsRepository.updateLastSync(lastAutoSyncCompletedMs)
            if (!silent) {
              _statusBannerMessage.value = "Synced ${livePosts.size} live posts from gyanpetika.blogspot.com."
            }
          }
          .onFailure { err ->
            _syncStatus.update {
              it.copy(
                isSyncing = false,
                isLiveConnected = false,
                lastError = err.message,
              )
            }
            if (!silent) {
              _statusBannerMessage.value = "Offline mode active — showing cached study notes."
            } else if (!liveSyncApplied.get() && autoRetryCount < 3) {
              val attemptDelayMs = (autoRetryCount + 1) * 2_000L
              autoRetryCount++
              retrySyncJob =
                viewModelScope.launch {
                  delay(attemptDelayMs)
                  retrySyncJob = null
                  if (!liveSyncApplied.get()) {
                    syncFeed(silent = true)
                  }
                }
            }
          }
      } finally {
        syncInFlight.set(false)
      }
    }
  }

  fun rebuildCache() {
    viewModelScope.launch {
      _syncStatus.update { it.copy(isSyncing = true, lastError = null) }
      val result = studyRepository.rebuildCache()
      result
        .onSuccess { livePosts ->
          _posts.value = livePosts
          prefsRepository.updateLastSync(System.currentTimeMillis())
          _syncStatus.update {
            it.copy(
              isSyncing = false,
              isLiveConnected = true,
              cachedPostsCount = livePosts.size,
              lastError = null,
            )
          }
          _statusBannerMessage.value = "Cache rebuilt with ${livePosts.size} live posts."
        }
        .onFailure {
          val fallback = studyRepository.loadCachedOrBundledPosts()
          _posts.value = fallback
          _syncStatus.update { it.copy(isSyncing = false, isLiveConnected = false) }
          _statusBannerMessage.value = "Unable to reach live blog. Kept offline study notes."
        }
    }
  }

  fun dismissStatusMessage() {
    _statusBannerMessage.value = null
  }

  fun setThemeMode(mode: AppThemeMode) {
    viewModelScope.launch { prefsRepository.setThemeMode(mode) }
  }

  fun setListDensity(density: ListDensity) {
    viewModelScope.launch { prefsRepository.setListDensity(density) }
  }

  fun setTextSizePreset(preset: TextSizePreset) {
    viewModelScope.launch { prefsRepository.setTextSizePreset(preset) }
  }

  fun stepReaderFontSize(deltaSp: Int) {
    viewModelScope.launch { prefsRepository.stepFontSize(deltaSp) }
  }

  fun setEyeComfortPaperMode(enabled: Boolean) {
    viewModelScope.launch { prefsRepository.setEyeComfortPaperMode(enabled) }
  }

  fun setAutoCacheOffline(enabled: Boolean) {
    viewModelScope.launch { prefsRepository.setAutoCacheOffline(enabled) }
  }

  fun translatePost(
    postId: String,
    modeKey: String,
    targetLanguage: TranslationLanguage,
    title: String,
    segments: List<String>,
    onTranslated: (TranslationResult) -> Unit,
  ) {
    val cacheKey = "$postId|$modeKey|${targetLanguage.code}|${segments.size}"
    translationCache[cacheKey]?.let { cached ->
      _translateUiState.value = TranslateUiState.Success(cached)
      onTranslated(cached)
      return
    }

    translateJob?.cancel()
    translateJob =
      viewModelScope.launch {
        _translateUiState.value = TranslateUiState.Loading(targetLanguage)
        try {
          val result =
            withTimeout(30_000L) {
              translationRepository.translatePostSegments(
                targetLanguage = targetLanguage,
                title = title,
                segments = segments,
              )
            }
          translationCache[cacheKey] = result
          _translateUiState.value = TranslateUiState.Success(result)
          onTranslated(result)
        } catch (e: TimeoutCancellationException) {
          Log.e(TAG, "Post translation timed out", e)
          _translateUiState.value =
            TranslateUiState.Error(
              targetLanguage = targetLanguage,
              message = "Translation timed out. Please check your connection and try again.",
            )
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Post translation failed", e)
          _translateUiState.value =
            TranslateUiState.Error(
              targetLanguage = targetLanguage,
              message = e.localizedMessage ?: "Failed to translate post. Please try again.",
            )
        }
      }
  }

  fun resetTranslation() {
    translateJob?.cancel()
    translateJob = null
    _translateUiState.value = TranslateUiState.Idle
  }

  fun resetDefaults() {
    viewModelScope.launch {
      prefsRepository.resetDefaults()
      _statusBannerMessage.value = "Preferences reset to defaults."
    }
  }

  private fun postsDiffer(oldList: List<StudyPost>, newList: List<StudyPost>): Boolean {
    if (oldList === newList) return false
    if (oldList.size != newList.size) return true
    for (i in oldList.indices) {
      val a = oldList[i]
      val b = newList[i]
      if (
        a.id != b.id ||
          a.title != b.title ||
          a.publishedEpochMs != b.publishedEpochMs ||
          a.htmlContent.length != b.htmlContent.length ||
          a.labels != b.labels ||
          a.isBundled != b.isBundled
      ) {
        return true
      }
    }
    return false
  }
}
