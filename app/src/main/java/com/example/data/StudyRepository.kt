package com.example.data

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

class StudyRepository(private val context: Context) {

  private val httpClient =
    OkHttpClient.Builder()
      .dispatcher(
        Dispatcher().apply {
          maxRequests = 16
          maxRequestsPerHost = 8
        }
      )
      .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .callTimeout(35, TimeUnit.SECONDS)
      .retryOnConnectionFailure(true)
      .build()

  private val feedCacheFile: File
    get() = File(context.filesDir, "blogger_feed_cache.json")

  private val savedPostsCacheFile: File
    get() = File(context.filesDir, "saved_posts_cache.json")

  suspend fun loadCachedOrBundledPosts(): List<StudyPost> =
    withContext(Dispatchers.IO) {
      val cached =
        runCatching {
          if (feedCacheFile.exists()) {
            parseCachedFile(feedCacheFile.readText())
          } else {
            emptyList()
          }
        }.getOrDefault(emptyList())

      val saved = loadSavedPostsSnapshot()
      if (cached.isNotEmpty()) {
        mergePosts(liveOrCached = cached, savedSnapshot = saved, bundled = emptyList())
      } else {
        mergePosts(liveOrCached = emptyList(), savedSnapshot = saved, bundled = BundledContent.fallbackPosts)
      }
    }

  suspend fun syncLiveFeed(
    autoCacheOffline: Boolean,
    onPostsReady: (suspend (List<StudyPost>, Boolean) -> Unit)? = null,
  ): Result<List<StudyPost>> =
    withContext(Dispatchers.IO) {
      runCatching {
        var activePageSize = 100
        val firstFetch = fetchPageWithFallback(startIndex = 1, preferredSize = activePageSize)
        val firstRaw = firstFetch.first
        val firstParsed = firstFetch.second
        activePageSize = firstFetch.third

        val allLivePosts = ArrayList<StudyPost>(firstParsed.totalResults.coerceAtLeast(firstParsed.posts.size))
        val seenLiveKeys = HashSet<String>(firstParsed.totalResults.coerceAtLeast(firstParsed.posts.size) * 2)
        val rawPages = mutableListOf<String>()

        fun appendPage(raw: String, parsed: ParsedBloggerFeed): Int {
          var added = 0
          if (parsed.posts.isNotEmpty()) {
            rawPages.add(raw)
            parsed.posts.forEach { post ->
              val key = post.id.ifBlank { post.postUrl.ifBlank { post.title } }
              if (seenLiveKeys.add(key)) {
                // Pre-warm lazy normalized fields on IO thread before emitting to UI
                post.normalizedLabels
                post.normalizedTitle
                allLivePosts.add(post)
                added++
              }
            }
          }
          return added
        }

        appendPage(firstRaw, firstParsed)

        if (allLivePosts.isEmpty()) {
          error("No posts found on gyanpetika.blogspot.com")
        }

        val saved = loadSavedPostsSnapshot()
        val totalResults = firstParsed.totalResults
        var nextStartIndex: Int? =
          computeNextStartIndex(
            currentStart = 1,
            parsed = firstParsed,
            totalResults = totalResults,
            loadedCount = allLivePosts.size,
          )

        if (nextStartIndex != null) {
          onPostsReady?.invoke(
            mergePosts(liveOrCached = allLivePosts, savedSnapshot = saved, bundled = emptyList()),
            false,
          )
        }

        var lastPageWasFull = firstParsed.posts.size >= activePageSize
        var pagesFetched = 1
        val maxPagesSafety = 100

        while (nextStartIndex != null && pagesFetched < maxPagesSafety) {
          val startA = nextStartIndex
          val remainingEstimate = (totalResults - allLivePosts.size).coerceAtLeast(0)

          if (lastPageWasFull && remainingEstimate > activePageSize && pagesFetched + 1 < maxPagesSafety) {
            val startB = startA + activePageSize
            val pairResults =
              coroutineScope {
                val deferredA =
                  async(Dispatchers.IO) { runCatching { fetchPageWithFallback(startA, activePageSize) } }
                val deferredB =
                  async(Dispatchers.IO) { runCatching { fetchPageWithFallback(startB, activePageSize) } }
                deferredA.await() to deferredB.await()
              }
            val resA = pairResults.first.getOrNull()
            if (resA == null) {
              // Single retry sequentially if parallel batch hit transient limit
              val retryA = runCatching { fetchPageWithFallback(startA, 40) }.getOrNull() ?: break
              val addedRetry = appendPage(retryA.first, retryA.second)
              pagesFetched++
              activePageSize = retryA.third
              lastPageWasFull = retryA.second.posts.size >= activePageSize
              if (addedRetry == 0) break
              nextStartIndex =
                computeNextStartIndex(
                  currentStart = startA,
                  parsed = retryA.second,
                  totalResults = maxOf(totalResults, retryA.second.totalResults),
                  loadedCount = allLivePosts.size,
                )
            } else {
              val addedA = appendPage(resA.first, resA.second)
              pagesFetched++
              val expectedAlignedNext = startA + resA.second.posts.size
              val resB = pairResults.second.getOrNull()
              val bAligned =
                resA.second.posts.size >= activePageSize &&
                  (resA.second.nextPageStartIndex == null || resA.second.nextPageStartIndex == startB)

              if (bAligned && resB != null) {
                val addedB = appendPage(resB.first, resB.second)
                pagesFetched++
                lastPageWasFull = resB.second.posts.size >= resB.third
                if (addedA == 0 && addedB == 0) break
                nextStartIndex =
                  computeNextStartIndex(
                    currentStart = startB,
                    parsed = resB.second,
                    totalResults = maxOf(totalResults, resB.second.totalResults),
                    loadedCount = allLivePosts.size,
                  )
              } else {
                lastPageWasFull = resA.second.posts.size >= resA.third
                if (addedA == 0) break
                nextStartIndex =
                  computeNextStartIndex(
                    currentStart = startA,
                    parsed = resA.second,
                    totalResults = maxOf(totalResults, resA.second.totalResults),
                    loadedCount = allLivePosts.size,
                  ) ?: if (expectedAlignedNext <= totalResults) expectedAlignedNext else null
              }
            }
          } else {
            val res = runCatching { fetchPageWithFallback(startA, activePageSize) }.getOrNull() ?: break
            val added = appendPage(res.first, res.second)
            pagesFetched++
            lastPageWasFull = res.second.posts.size >= res.third
            if (added == 0) break
            nextStartIndex =
              computeNextStartIndex(
                currentStart = startA,
                parsed = res.second,
                totalResults = maxOf(totalResults, res.second.totalResults),
                loadedCount = allLivePosts.size,
              )
          }

          if (nextStartIndex != null) {
            onPostsReady?.invoke(
              mergePosts(liveOrCached = allLivePosts, savedSnapshot = saved, bundled = emptyList()),
              false,
            )
          }
        }

        val merged = mergePosts(liveOrCached = allLivePosts, savedSnapshot = saved, bundled = emptyList())

        // Emit complete merged posts to UI immediately before persisting cache to disk
        onPostsReady?.invoke(merged, true)

        if (autoCacheOffline) {
          runCatching {
            val pagesJson = JSONArray(rawPages)
            feedCacheFile.writeText(pagesJson.toString())
          }
        }

        merged
      }
    }

  private fun computeNextStartIndex(
    currentStart: Int,
    parsed: ParsedBloggerFeed,
    totalResults: Int,
    loadedCount: Int,
  ): Int? {
    if (parsed.posts.isEmpty()) return null
    val explicitNext = parsed.nextPageStartIndex
    if (explicitNext != null && explicitNext > currentStart) {
      return explicitNext
    }
    val fallbackNext = currentStart + parsed.posts.size
    return if (loadedCount < totalResults && fallbackNext > currentStart) fallbackNext else null
  }

  private fun fetchPageWithFallback(
    startIndex: Int,
    preferredSize: Int,
  ): Triple<String, ParsedBloggerFeed, Int> {
    return try {
      val raw = fetchUrl(BundledContent.feedPageUrl(startIndex = startIndex, maxResults = preferredSize))
      Triple(raw, BloggerFeedParser.parseFeedWithMetadata(raw), preferredSize)
    } catch (firstErr: Exception) {
      if (preferredSize <= 40) throw firstErr
      val smallerSize = 40
      val raw = fetchUrl(BundledContent.feedPageUrl(startIndex = startIndex, maxResults = smallerSize))
      Triple(raw, BloggerFeedParser.parseFeedWithMetadata(raw), smallerSize)
    }
  }

  private fun fetchUrl(url: String): String {
    val request =
      Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("User-Agent", "GyanPetikaAndroid/1.0")
        .build()

    val body =
      httpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
          error("Feed returned HTTP ${response.code}")
        }
        response.body?.string().orEmpty()
      }

    if (body.isBlank()) {
      error("Empty response from Blogger feed")
    }
    return body
  }

  private fun parseCachedFile(content: String): List<StudyPost> {
    val trimmed = content.trim()
    return if (trimmed.startsWith("[")) {
      val array = JSONArray(trimmed)
      buildList {
        for (i in 0 until array.length()) {
          addAll(BloggerFeedParser.parseFeedJson(array.getString(i)))
        }
      }
    } else {
      BloggerFeedParser.parseFeedJson(trimmed)
    }
  }

  suspend fun rebuildCache(): Result<List<StudyPost>> =
    withContext(Dispatchers.IO) {
      runCatching {
        if (feedCacheFile.exists()) {
          feedCacheFile.delete()
        }
      }
      syncLiveFeed(autoCacheOffline = true)
    }

  suspend fun persistSavedPostsSnapshot(savedPosts: List<StudyPost>) =
    withContext(Dispatchers.IO) {
      runCatching {
        val array = JSONArray()
        savedPosts.forEach { post ->
          val obj =
            JSONObject().apply {
              put("id", post.id)
              put("title", post.title)
              put("classTag", post.classTag)
              put("subjectTag", post.subjectTag)
              put("categoryLabel", post.categoryLabel)
              put("subLabel", post.subLabel)
              put("materialCategory", post.materialCategory)
              put("publishedDate", post.publishedDate)
              put("fullPublishedDate", post.fullPublishedDate)
              put("estimatedReadTime", post.estimatedReadTime)
              put("snippet", post.snippet)
              put("htmlContent", post.htmlContent)
              put("postUrl", post.postUrl)
              put("labels", JSONArray(post.labels))
              put("authorName", post.authorName)
              put("thumbnailUrl", post.thumbnailUrl ?: "")
              put("commentCount", post.commentCount)
              put("isBundled", post.isBundled)
              put("publishedEpochMs", post.publishedEpochMs)
            }
          array.put(obj)
        }
        savedPostsCacheFile.writeText(array.toString())
      }
    }

  private fun loadSavedPostsSnapshot(): List<StudyPost> {
    if (!savedPostsCacheFile.exists()) return emptyList()
    return runCatching {
      val array = JSONArray(savedPostsCacheFile.readText())
      buildList {
        for (i in 0 until array.length()) {
          val obj = array.optJSONObject(i) ?: continue
          val labelsArray = obj.optJSONArray("labels")
          val labels =
            if (labelsArray != null) {
              List(labelsArray.length()) { idx -> labelsArray.optString(idx) }
            } else {
              emptyList()
            }
          val title = obj.optString("title")
          val classTag = SubjectMatcher.detectClassTag(labels, title)
          val subjectTag = SubjectMatcher.detectSubjectTag(labels, title)
          add(
            StudyPost(
              id = obj.optString("id"),
              title = title,
              classTag = classTag,
              subjectTag = subjectTag,
              categoryLabel = obj.optString("categoryLabel"),
              subLabel = obj.optString("subLabel"),
              materialCategory = obj.optString("materialCategory"),
              publishedDate = obj.optString("publishedDate"),
              fullPublishedDate = obj.optString("fullPublishedDate"),
              estimatedReadTime = obj.optString("estimatedReadTime"),
              snippet = obj.optString("snippet"),
              htmlContent = obj.optString("htmlContent"),
              postUrl = obj.optString("postUrl"),
              labels = labels,
              authorName = obj.optString("authorName").ifBlank { "GYAN PETIKA" },
              thumbnailUrl = obj.optString("thumbnailUrl").ifBlank { null },
              commentCount = obj.optInt("commentCount", 0),
              banner = null,
              isBundled = obj.optBoolean("isBundled", false),
              publishedEpochMs = obj.optLong("publishedEpochMs", 0L),
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  private fun mergePosts(
    liveOrCached: List<StudyPost>,
    savedSnapshot: List<StudyPost>,
    bundled: List<StudyPost>,
  ): List<StudyPost> {
    val result = ArrayList<StudyPost>(liveOrCached.size + savedSnapshot.size)
    val seenIds = HashSet<String>(liveOrCached.size * 2)

    fun addIfNew(post: StudyPost) {
      val key = post.id.ifBlank { post.postUrl.ifBlank { post.title } }
      if (seenIds.add(key)) {
        result.add(post)
      }
    }

    liveOrCached.forEach(::addIfNew)
    savedSnapshot.forEach(::addIfNew)
    bundled.forEach(::addIfNew)
    return result
  }
}
