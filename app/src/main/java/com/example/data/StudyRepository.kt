package com.example.data

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

class StudyRepository(private val context: Context) {

  private companion object {
    const val BINARY_CACHE_MAGIC = 0x47504643 // "GPFC"
    const val BINARY_CACHE_VERSION = 2
    const val PREFERRED_PAGE_SIZE = 150
    const val MAX_CONCURRENT_PAGE_FETCHES = 6
  }

  private data class CachedFeedEnvelope(
    val etag: String,
    val feedUpdated: String,
    val totalResults: Int,
    val isComplete: Boolean,
    val posts: List<StudyPost>,
  )

  private data class HttpFetchResponse(
    val notModified: Boolean,
    val body: String,
    val etag: String?,
  )

  private data class PageFetchResult(
    val startIndex: Int,
    val parsed: ParsedBloggerFeed,
    val usedPageSize: Int,
    val etag: String?,
  )

  private val httpClient =
    OkHttpClient.Builder()
      .dispatcher(
        Dispatcher().apply {
          maxRequests = 24
          maxRequestsPerHost = 12
        }
      )
      .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
      .connectTimeout(8, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .callTimeout(30, TimeUnit.SECONDS)
      .retryOnConnectionFailure(true)
      .build()

  private val binaryCacheFile: File
    get() = File(context.filesDir, "posts_cache_v2.bin")

  private val legacyFeedCacheFile: File
    get() = File(context.filesDir, "blogger_feed_cache.json")

  private val savedPostsCacheFile: File
    get() = File(context.filesDir, "saved_posts_cache.json")

  @Volatile private var memoryCachedEnvelope: CachedFeedEnvelope? = null

  suspend fun loadCachedOrBundledPosts(): List<StudyPost> =
    withContext(Dispatchers.IO) {
      val envelope = loadCachedEnvelope()
      val saved = loadSavedPostsSnapshot()
      if (envelope != null && envelope.posts.isNotEmpty()) {
        val merged = mergePosts(liveOrCached = envelope.posts, savedSnapshot = saved, bundled = emptyList())
        preWarmPostIndexes(merged)
        merged
      } else {
        val merged = mergePosts(liveOrCached = emptyList(), savedSnapshot = saved, bundled = BundledContent.fallbackPosts)
        preWarmPostIndexes(merged)
        merged
      }
    }

  suspend fun syncLiveFeed(
    autoCacheOffline: Boolean,
    onPostsReady: (suspend (List<StudyPost>, Boolean) -> Unit)? = null,
  ): Result<List<StudyPost>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val cachedEnvelope = loadCachedEnvelope()
        val cachedPosts = cachedEnvelope?.posts.orEmpty()
        val hasCompleteCache =
          cachedEnvelope != null &&
            cachedEnvelope.isComplete &&
            cachedEnvelope.totalResults > 0 &&
            cachedPosts.size >= cachedEnvelope.totalResults

        val saved = loadSavedPostsSnapshot()

        // 1. Fetch page 1 with conditional ETag when complete cache is already present
        val conditionalEtag = if (hasCompleteCache) cachedEnvelope?.etag?.takeIf { it.isNotBlank() } else null
        val firstFetch =
          fetchFirstPageWithConditional(
            preferredSize = PREFERRED_PAGE_SIZE,
            ifNoneMatch = conditionalEtag,
          )

        if (firstFetch == null && hasCompleteCache) {
          // HTTP 304 Not Modified: complete local cache is 100% up-to-date in a single lightweight round-trip
          val merged = mergePosts(liveOrCached = cachedPosts, savedSnapshot = saved, bundled = emptyList())
          onPostsReady?.invoke(merged, true)
          return@runCatching merged
        }

        val page1 = firstFetch ?: error("No response from gyanpetika.blogspot.com")
        val firstParsed = page1.parsed
        if (firstParsed.posts.isEmpty()) {
          error("No posts found on gyanpetika.blogspot.com")
        }

        // 2. Fast short-circuit if feed.updated and totalResults match complete cache
        if (
          hasCompleteCache &&
            cachedEnvelope != null &&
            firstParsed.feedUpdated.isNotBlank() &&
            firstParsed.feedUpdated == cachedEnvelope.feedUpdated &&
            firstParsed.totalResults == cachedEnvelope.totalResults
        ) {
          val updatedEtag = page1.etag ?: cachedEnvelope.etag
          if (autoCacheOffline && updatedEtag != cachedEnvelope.etag) {
            saveBinaryCache(
              cachedEnvelope.copy(etag = updatedEtag),
            )
          }
          val merged = mergePosts(liveOrCached = cachedPosts, savedSnapshot = saved, bundled = emptyList())
          onPostsReady?.invoke(merged, true)
          return@runCatching merged
        }

        val allLivePosts = ArrayList<StudyPost>(firstParsed.totalResults.coerceAtLeast(firstParsed.posts.size))
        val seenLiveKeys = HashSet<String>(firstParsed.totalResults.coerceAtLeast(firstParsed.posts.size) * 2)

        fun appendPosts(posts: List<StudyPost>): Int {
          var added = 0
          for (post in posts) {
            val key = post.id.ifBlank { post.postUrl.ifBlank { post.title } }
            if (seenLiveKeys.add(key)) {
              allLivePosts.add(post)
              added++
            }
          }
          return added
        }

        appendPosts(firstParsed.posts)

        var totalResults = firstParsed.totalResults
        val actualStep = firstParsed.posts.size.coerceAtLeast(1)
        val firstNextStart =
          computeNextStartIndex(
            currentStart = 1,
            parsed = firstParsed,
            totalResults = totalResults,
            loadedCount = allLivePosts.size,
          )

        // Emit page 1 + existing cached posts immediately so newly published posts appear in milliseconds
        // without shrinking the displayed list while remaining pages load in parallel
        if (firstNextStart != null) {
          val optimistic =
            mergePosts(
              liveOrCached = allLivePosts,
              savedSnapshot = cachedPosts,
              bundled = saved,
            )
          preWarmPostIndexes(optimistic)
          onPostsReady?.invoke(optimistic, false)
        }

        // 3. High-throughput bounded parallel wave for all remaining pages
        if (firstNextStart != null) {
          val pageStarts = mutableListOf<Int>()
          var cursor = firstNextStart
          val maxPlannedPages = 80
          while (cursor <= totalResults && pageStarts.size < maxPlannedPages) {
            pageStarts.add(cursor)
            cursor += actualStep
          }

          val semaphore = Semaphore(MAX_CONCURRENT_PAGE_FETCHES)
          val waveResults =
            coroutineScope {
              pageStarts.map { pageStart ->
                async(Dispatchers.IO) {
                  semaphore.withPermit {
                    runCatching {
                      fetchPageWithFallback(
                        startIndex = pageStart,
                        preferredSize = page1.usedPageSize,
                      )
                    }.getOrNull()
                  }
                }
              }.awaitAll()
            }

          var lastSuccessfulResult: PageFetchResult = page1
          var hadGapOrShortPage = false
          var gapRestartIndex: Int? = null

          for (idx in pageStarts.indices) {
            val plannedStart = pageStarts[idx]
            val res = waveResults[idx]
            if (res == null) {
              hadGapOrShortPage = true
              if (gapRestartIndex == null) gapRestartIndex = plannedStart
              continue
            }
            if (res.parsed.totalResults > totalResults) {
              totalResults = res.parsed.totalResults
            }
            if (res.parsed.posts.isNotEmpty()) {
              appendPosts(res.parsed.posts)
              lastSuccessfulResult = res
              val expectedNext = plannedStart + actualStep
              val actualNext = res.parsed.nextPageStartIndex ?: (plannedStart + res.parsed.posts.size)
              if (actualNext < expectedNext && idx < pageStarts.lastIndex) {
                hadGapOrShortPage = true
                if (gapRestartIndex == null) gapRestartIndex = actualNext
              }
            }
          }

          // 4. Tail / gap completion pass: guarantees 100% of posts even if Blogger truncated a heavy HTML page
          var tailNextStart =
            if (hadGapOrShortPage && gapRestartIndex != null) {
              gapRestartIndex
            } else {
              computeNextStartIndex(
                currentStart = lastSuccessfulResult.startIndex,
                parsed = lastSuccessfulResult.parsed,
                totalResults = totalResults,
                loadedCount = allLivePosts.size,
              )
            }

          var safetySteps = 0
          while (tailNextStart != null && allLivePosts.size < totalResults && safetySteps < 60) {
            safetySteps++
            val res =
              runCatching {
                fetchPageWithFallback(
                  startIndex = tailNextStart,
                  preferredSize = page1.usedPageSize.coerceAtMost(100),
                )
              }.getOrNull() ?: break
            if (res.parsed.totalResults > totalResults) {
              totalResults = res.parsed.totalResults
            }
            val added = appendPosts(res.parsed.posts)
            val next =
              computeNextStartIndex(
                currentStart = tailNextStart,
                parsed = res.parsed,
                totalResults = totalResults,
                loadedCount = allLivePosts.size,
              )
            if (next == null || next <= tailNextStart || (added == 0 && next >= totalResults)) {
              break
            }
            tailNextStart = next
          }
        }

        val merged = mergePosts(liveOrCached = allLivePosts, savedSnapshot = saved, bundled = emptyList())
        preWarmPostIndexes(merged)

        // Emit complete merged posts immediately before persisting binary cache to disk
        onPostsReady?.invoke(merged, true)

        if (autoCacheOffline) {
          val envelope =
            CachedFeedEnvelope(
              etag = page1.etag.orEmpty(),
              feedUpdated = firstParsed.feedUpdated,
              totalResults = totalResults.coerceAtLeast(allLivePosts.size),
              isComplete = allLivePosts.size >= totalResults,
              posts = allLivePosts,
            )
          saveBinaryCache(envelope)
          if (legacyFeedCacheFile.exists()) {
            runCatching { legacyFeedCacheFile.delete() }
          }
        }

        merged
      }
    }

  private suspend fun preWarmPostIndexes(posts: List<StudyPost>) =
    withContext(Dispatchers.Default) {
      for (post in posts) {
        post.normalizedLabels
        post.normalizedTitle
        post.searchableLower
      }
    }

  private suspend fun fetchFirstPageWithConditional(
    preferredSize: Int,
    ifNoneMatch: String?,
  ): PageFetchResult? {
    val sizes = listOf(preferredSize, 75, 40).distinct()
    var lastError: Exception? = null
    for ((index, size) in sizes.withIndex()) {
      try {
        val url = BundledContent.feedPageUrl(startIndex = 1, maxResults = size)
        val resp = fetchHttp(url = url, ifNoneMatch = if (index == 0) ifNoneMatch else null)
        if (resp.notModified) return null
        val parsed = withContext(Dispatchers.Default) { BloggerFeedParser.parseFeedWithMetadata(resp.body) }
        return PageFetchResult(
          startIndex = 1,
          parsed = parsed,
          usedPageSize = size,
          etag = resp.etag,
        )
      } catch (e: Exception) {
        lastError = e
      }
    }
    throw lastError ?: IllegalStateException("Failed to fetch feed")
  }

  private suspend fun fetchPageWithFallback(
    startIndex: Int,
    preferredSize: Int,
  ): PageFetchResult {
    val sizes = listOf(preferredSize, 75, 40).filter { it <= preferredSize }.distinct().ifEmpty { listOf(40) }
    var lastError: Exception? = null
    for (size in sizes) {
      try {
        val resp = fetchHttp(BundledContent.feedPageUrl(startIndex = startIndex, maxResults = size), null)
        val parsed = withContext(Dispatchers.Default) { BloggerFeedParser.parseFeedWithMetadata(resp.body) }
        return PageFetchResult(
          startIndex = startIndex,
          parsed = parsed,
          usedPageSize = size,
          etag = resp.etag,
        )
      } catch (e: Exception) {
        lastError = e
      }
    }
    throw lastError ?: IllegalStateException("Failed to fetch feed page $startIndex")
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

  private fun fetchHttp(url: String, ifNoneMatch: String?): HttpFetchResponse {
    val builder =
      Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("User-Agent", "GyanPetikaAndroid/1.0")
    if (!ifNoneMatch.isNullOrBlank()) {
      builder.header("If-None-Match", ifNoneMatch)
    }

    httpClient.newCall(builder.build()).execute().use { response ->
      if (response.code == 304) {
        return HttpFetchResponse(notModified = true, body = "", etag = response.header("ETag"))
      }
      if (!response.isSuccessful) {
        error("Feed returned HTTP ${response.code}")
      }
      val body = response.body?.string().orEmpty()
      if (body.isBlank()) {
        error("Empty response from Blogger feed")
      }
      return HttpFetchResponse(
        notModified = false,
        body = body,
        etag = response.header("ETag"),
      )
    }
  }

  private fun loadCachedEnvelope(): CachedFeedEnvelope? {
    memoryCachedEnvelope?.let { return it }

    val fromBinary = readBinaryCache()
    if (fromBinary != null) {
      memoryCachedEnvelope = fromBinary
      return fromBinary
    }

    // One-time seamless migration from legacy raw-JSON cache if present
    val legacyPosts =
      runCatching {
        if (legacyFeedCacheFile.exists()) {
          parseLegacyCachedFile(legacyFeedCacheFile.readText())
        } else {
          emptyList()
        }
      }.getOrDefault(emptyList())

    if (legacyPosts.isNotEmpty()) {
      val migrated =
        CachedFeedEnvelope(
          etag = "",
          feedUpdated = "",
          totalResults = legacyPosts.size,
          isComplete = false,
          posts = legacyPosts,
        )
      memoryCachedEnvelope = migrated
      return migrated
    }
    return null
  }

  private fun readBinaryCache(): CachedFeedEnvelope? {
    val file = binaryCacheFile
    if (!file.exists()) return null
    return runCatching {
      DataInputStream(BufferedInputStream(file.inputStream(), 64 * 1024)).use { input ->
        val magic = input.readInt()
        val version = input.readInt()
        if (magic != BINARY_CACHE_MAGIC || version != BINARY_CACHE_VERSION) {
          return null
        }
        val etag = readLongString(input)
        val feedUpdated = readLongString(input)
        val totalResults = input.readInt()
        val isComplete = input.readBoolean()
        val count = input.readInt().coerceAtLeast(0)
        val posts = ArrayList<StudyPost>(count)
        repeat(count) {
          val id = readLongString(input)
          val title = readLongString(input)
          val classTag = readLongString(input)
          val subjectTag = readLongString(input)
          val categoryLabel = readLongString(input)
          val subLabel = readLongString(input)
          val materialCategory = readLongString(input)
          val publishedDate = readLongString(input)
          val fullPublishedDate = readLongString(input)
          val estimatedReadTime = readLongString(input)
          val snippet = readLongString(input)
          val htmlContent = readLongString(input)
          val postUrl = readLongString(input)
          val labelCount = input.readInt().coerceAtLeast(0)
          val labels = List(labelCount) { readLongString(input) }
          val authorName = readLongString(input)
          val thumbRaw = readLongString(input)
          val commentCount = input.readInt()
          val isBundled = input.readBoolean()
          val publishedEpochMs = input.readLong()

          posts.add(
            StudyPost(
              id = id,
              title = title,
              classTag = classTag,
              subjectTag = subjectTag,
              categoryLabel = categoryLabel,
              subLabel = subLabel,
              materialCategory = materialCategory,
              publishedDate = publishedDate,
              fullPublishedDate = fullPublishedDate,
              estimatedReadTime = estimatedReadTime,
              snippet = snippet,
              htmlContent = htmlContent,
              postUrl = postUrl,
              labels = labels,
              authorName = authorName.ifBlank { "GYAN PETIKA" },
              thumbnailUrl = thumbRaw.ifBlank { null },
              commentCount = commentCount,
              banner = null,
              isBundled = isBundled,
              publishedEpochMs = publishedEpochMs,
            )
          )
        }
        CachedFeedEnvelope(
          etag = etag,
          feedUpdated = feedUpdated,
          totalResults = totalResults,
          isComplete = isComplete,
          posts = posts,
        )
      }
    }.getOrNull()
  }

  private fun saveBinaryCache(envelope: CachedFeedEnvelope) {
    memoryCachedEnvelope = envelope
    runCatching {
      val tmpFile = File(context.filesDir, "posts_cache_v2.bin.tmp")
      DataOutputStream(BufferedOutputStream(tmpFile.outputStream(), 64 * 1024)).use { out ->
        out.writeInt(BINARY_CACHE_MAGIC)
        out.writeInt(BINARY_CACHE_VERSION)
        writeLongString(out, envelope.etag)
        writeLongString(out, envelope.feedUpdated)
        out.writeInt(envelope.totalResults)
        out.writeBoolean(envelope.isComplete)
        out.writeInt(envelope.posts.size)
        for (post in envelope.posts) {
          writeLongString(out, post.id)
          writeLongString(out, post.title)
          writeLongString(out, post.classTag)
          writeLongString(out, post.subjectTag)
          writeLongString(out, post.categoryLabel)
          writeLongString(out, post.subLabel)
          writeLongString(out, post.materialCategory)
          writeLongString(out, post.publishedDate)
          writeLongString(out, post.fullPublishedDate)
          writeLongString(out, post.estimatedReadTime)
          writeLongString(out, post.snippet)
          writeLongString(out, post.htmlContent)
          writeLongString(out, post.postUrl)
          out.writeInt(post.labels.size)
          for (label in post.labels) {
            writeLongString(out, label)
          }
          writeLongString(out, post.authorName)
          writeLongString(out, post.thumbnailUrl.orEmpty())
          out.writeInt(post.commentCount)
          out.writeBoolean(post.isBundled)
          out.writeLong(post.publishedEpochMs)
        }
      }
      if (!tmpFile.renameTo(binaryCacheFile)) {
        tmpFile.copyTo(binaryCacheFile, overwrite = true)
        tmpFile.delete()
      }
    }
  }

  private fun writeLongString(out: DataOutputStream, value: String) {
    val bytes = value.toByteArray(Charsets.UTF_8)
    out.writeInt(bytes.size)
    if (bytes.isNotEmpty()) {
      out.write(bytes)
    }
  }

  private fun readLongString(input: DataInputStream): String {
    val len = input.readInt()
    if (len <= 0) return ""
    val bytes = ByteArray(len)
    input.readFully(bytes)
    return String(bytes, Charsets.UTF_8)
  }

  private fun parseLegacyCachedFile(content: String): List<StudyPost> {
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
      memoryCachedEnvelope = null
      runCatching {
        if (binaryCacheFile.exists()) binaryCacheFile.delete()
        if (legacyFeedCacheFile.exists()) legacyFeedCacheFile.delete()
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
    val result = ArrayList<StudyPost>(liveOrCached.size + savedSnapshot.size + bundled.size)
    val seenIds = HashSet<String>((liveOrCached.size + savedSnapshot.size).coerceAtLeast(16) * 2)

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
