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
          maxRequestsPerHost = 10
        }
      )
      .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(12, TimeUnit.SECONDS)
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
        val pageSize = 500
        val firstRaw = fetchUrl(BundledContent.feedPageUrl(startIndex = 1, maxResults = pageSize))
        val firstParsed = BloggerFeedParser.parseFeedWithMetadata(firstRaw)
        val allLivePosts = mutableListOf<StudyPost>()
        val rawPages = mutableListOf<String>()

        allLivePosts.addAll(firstParsed.posts)
        rawPages.add(firstRaw)

        val saved = loadSavedPostsSnapshot()

        // Fetch any additional pages in parallel using actual returned page size (Blogger often caps at 150)
        if (firstParsed.totalResults > allLivePosts.size && firstParsed.posts.isNotEmpty()) {
          // Immediately show first page posts while remaining pages fetch in parallel
          onPostsReady?.invoke(
            mergePosts(liveOrCached = allLivePosts, savedSnapshot = saved, bundled = emptyList()),
            false,
          )
          val actualPageStep = firstParsed.posts.size.coerceAtLeast(1)
          val pageStarts = mutableListOf<Int>()
          var start = allLivePosts.size + 1
          while (start <= firstParsed.totalResults && pageStarts.size < 10) {
            pageStarts.add(start)
            start += actualPageStep
          }
          val extraPages =
            coroutineScope {
              pageStarts.map { pageStart ->
                async(Dispatchers.IO) {
                  val raw = fetchUrl(BundledContent.feedPageUrl(startIndex = pageStart, maxResults = pageSize))
                  raw to BloggerFeedParser.parseFeedWithMetadata(raw)
                }
              }.awaitAll()
            }
          extraPages.forEach { (raw, parsed) ->
            if (parsed.posts.isNotEmpty()) {
              rawPages.add(raw)
              allLivePosts.addAll(parsed.posts)
            }
          }
        }

        if (allLivePosts.isEmpty()) {
          error("No posts found on gyanpetika.blogspot.com")
        }

        val merged = mergePosts(liveOrCached = allLivePosts, savedSnapshot = saved, bundled = emptyList())

        // Emit merged posts to UI immediately before persisting cache to disk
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
