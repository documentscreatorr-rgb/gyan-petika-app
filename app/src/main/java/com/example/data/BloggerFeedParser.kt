package com.example.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONObject

data class ParsedBloggerFeed(
  val posts: List<StudyPost>,
  val totalResults: Int,
  val nextPageStartIndex: Int? = null,
  val feedUpdated: String = "",
)

object SubjectMatcher {

  private val SEPARATOR_REGEX = Regex("[-_/|:.,()\\[\\]]+")
  private val WHITESPACE_REGEX = Regex("\\s+")
  private val COMPOUND_NON_GENERAL_SCIENCE_REGEX =
    Regex(
      "\\b(computer|comp|social|soc|political|pol|home|data|environmental|env|library|forensic|agricultural|life|food|physical|natural|earth|space|applied|pure)\\s*sciences?\\b"
    )

  private data class SubjectRule(
    val canonicalName: String,
    val exactAliases: Set<String>,
    val labelPatterns: List<Regex>,
    val titlePatterns: List<Regex>,
  )

  // Ordered from most specific (multi-word / compound) to general single-word subjects
  private val subjectRules: List<SubjectRule> =
    listOf(
      SubjectRule(
        canonicalName = "Computer Science",
        exactAliases =
          setOf(
            "computer science",
            "computerscience",
            "computer sci",
            "computer sc",
            "comp science",
            "comp sci",
            "comp sc",
            "computer applications",
            "computer application",
            "cs",
            "cs 083",
            "computer science 083",
            "code 083",
            "083",
          ),
        labelPatterns =
          listOf(
            Regex("\\bcomputer\\s*science\\b"),
            Regex("\\bcomputer\\s+sci\\b"),
            Regex("\\bcomputer\\s+sc\\b"),
            Regex("\\bcomp\\s+science\\b"),
            Regex("\\bcomp\\s+sci\\b"),
            Regex("\\bcomp\\s+sc\\b"),
            Regex("\\bcomputer\\s+applications?\\b"),
            Regex("\\bcs\\s*083\\b"),
            Regex("\\bcode\\s*083\\b"),
            Regex("\\b083\\b"),
            Regex("\\bcomputer\\b"),
            Regex("\\bcs\\b"),
          ),
        titlePatterns =
          listOf(
            Regex("\\bcomputer\\s*science\\b"),
            Regex("\\bcomputer\\s+sci\\b"),
            Regex("\\bcomputer\\s+sc\\b"),
            Regex("\\bcomp\\s+science\\b"),
            Regex("\\bcomp\\s+sci\\b"),
            Regex("\\bcomputer\\s+applications?\\b"),
            Regex("\\bcs\\s*083\\b"),
            Regex("\\bcode\\s*083\\b"),
          ),
      ),
      SubjectRule(
        canonicalName = "Social Science",
        exactAliases = setOf("social science", "social studies", "sst", "civics"),
        labelPatterns =
          listOf(
            Regex("\\bsocial\\s+science\\b"),
            Regex("\\bsocial\\s+studies\\b"),
            Regex("\\bsst\\b"),
            Regex("\\bcivics\\b"),
          ),
        titlePatterns =
          listOf(
            Regex("\\bsocial\\s+science\\b"),
            Regex("\\bsocial\\s+studies\\b"),
            Regex("\\bsst\\b"),
            Regex("\\bcivics\\b"),
          ),
      ),
      SubjectRule(
        canonicalName = "Political Science",
        exactAliases = setOf("political science", "pol science", "pol sci"),
        labelPatterns =
          listOf(
            Regex("\\bpolitical\\s+science\\b"),
            Regex("\\bpol\\s+science\\b"),
            Regex("\\bpol\\s+sci\\b"),
          ),
        titlePatterns =
          listOf(
            Regex("\\bpolitical\\s+science\\b"),
            Regex("\\bpol\\s+science\\b"),
            Regex("\\bpol\\s+sci\\b"),
          ),
      ),
      SubjectRule(
        canonicalName = "Information Technology",
        exactAliases =
          setOf(
            "information technology",
            "it",
            "it 402",
            "it (402)",
            "information technology 402",
            "information technology (402)",
            "code 402",
          ),
        labelPatterns =
          listOf(
            Regex("\\binformation\\s+technology\\b"),
            Regex("\\bit\\s*\\(?402\\)?\\b"),
            Regex("\\bcode\\s*402\\b"),
            Regex("\\b402\\b"),
            Regex("\\bit\\b"),
          ),
        titlePatterns =
          listOf(
            Regex("\\binformation\\s+technology\\b"),
            Regex("\\bit\\s*\\(?402\\)?\\b"),
            Regex("\\bcode\\s*402\\b"),
            Regex("\\b402\\b"),
            Regex("\\bemployability\\b"),
            Regex("\\bdigital\\s+documentation\\b"),
            Regex("\\bspreadsheet\\b"),
            Regex("\\bdatabase\\s+management\\b"),
            Regex("\\bentrepreneurship\\b"),
            Regex("\\bhealth,\\s*safety\\b"),
          ),
      ),
      SubjectRule(
        canonicalName = "Business Studies",
        exactAliases = setOf("business studies", "bst"),
        labelPatterns = listOf(Regex("\\bbusiness\\s+studies\\b"), Regex("\\bbst\\b")),
        titlePatterns = listOf(Regex("\\bbusiness\\s+studies\\b")),
      ),
      SubjectRule(
        canonicalName = "Mathematics",
        exactAliases = setOf("mathematics", "maths", "math"),
        labelPatterns = listOf(Regex("\\bmathematics\\b"), Regex("\\bmaths\\b"), Regex("\\bmath\\b")),
        titlePatterns = listOf(Regex("\\bmathematics\\b"), Regex("\\bmaths\\b"), Regex("\\bmath\\b")),
      ),
      SubjectRule(
        canonicalName = "Science",
        exactAliases = setOf("science", "general science"),
        labelPatterns = listOf(Regex("\\bscience\\b")),
        titlePatterns = listOf(Regex("\\bscience\\b")),
      ),
      SubjectRule(
        canonicalName = "English",
        exactAliases = setOf("english"),
        labelPatterns = listOf(Regex("\\benglish\\b")),
        titlePatterns = listOf(Regex("\\benglish\\b")),
      ),
      SubjectRule(
        canonicalName = "Hindi",
        exactAliases = setOf("hindi"),
        labelPatterns = listOf(Regex("\\bhindi\\b")),
        titlePatterns = listOf(Regex("\\bhindi\\b")),
      ),
      SubjectRule(
        canonicalName = "Sanskrit",
        exactAliases = setOf("sanskrit"),
        labelPatterns = listOf(Regex("\\bsanskrit\\b")),
        titlePatterns = listOf(Regex("\\bsanskrit\\b")),
      ),
      SubjectRule(
        canonicalName = "Physics",
        exactAliases = setOf("physics"),
        labelPatterns = listOf(Regex("\\bphysics\\b")),
        titlePatterns = listOf(Regex("\\bphysics\\b")),
      ),
      SubjectRule(
        canonicalName = "Chemistry",
        exactAliases = setOf("chemistry"),
        labelPatterns = listOf(Regex("\\bchemistry\\b")),
        titlePatterns = listOf(Regex("\\bchemistry\\b")),
      ),
      SubjectRule(
        canonicalName = "Biology",
        exactAliases = setOf("biology"),
        labelPatterns = listOf(Regex("\\bbiology\\b")),
        titlePatterns = listOf(Regex("\\bbiology\\b")),
      ),
      SubjectRule(
        canonicalName = "Accountancy",
        exactAliases = setOf("accountancy", "accounts"),
        labelPatterns = listOf(Regex("\\baccountancy\\b"), Regex("\\baccounts\\b")),
        titlePatterns = listOf(Regex("\\baccountancy\\b")),
      ),
      SubjectRule(
        canonicalName = "Economics",
        exactAliases = setOf("economics"),
        labelPatterns = listOf(Regex("\\beconomics\\b")),
        titlePatterns = listOf(Regex("\\beconomics\\b")),
      ),
      SubjectRule(
        canonicalName = "History",
        exactAliases = setOf("history"),
        labelPatterns = listOf(Regex("\\bhistory\\b")),
        titlePatterns = listOf(Regex("\\bhistory\\b")),
      ),
      SubjectRule(
        canonicalName = "Geography",
        exactAliases = setOf("geography"),
        labelPatterns = listOf(Regex("\\bgeography\\b")),
        titlePatterns = listOf(Regex("\\bgeography\\b")),
      ),
      SubjectRule(
        canonicalName = "Psychology",
        exactAliases = setOf("psychology"),
        labelPatterns = listOf(Regex("\\bpsychology\\b")),
        titlePatterns = listOf(Regex("\\bpsychology\\b")),
      ),
      SubjectRule(
        canonicalName = "Sociology",
        exactAliases = setOf("sociology"),
        labelPatterns = listOf(Regex("\\bsociology\\b")),
        titlePatterns = listOf(Regex("\\bsociology\\b")),
      ),
      SubjectRule(
        canonicalName = "Notice",
        exactAliases = setOf("notice", "notices", "board notice", "board notices"),
        labelPatterns = listOf(Regex("\\bboard\\s+notices?\\b"), Regex("\\bnotices?\\b")),
        titlePatterns = listOf(Regex("\\bboard\\s+notices?\\b"), Regex("\\bcbse\\s+notices?\\b")),
      ),
      SubjectRule(
        canonicalName = "Current Affairs",
        exactAliases = setOf("current affairs"),
        labelPatterns = listOf(Regex("\\bcurrent\\s+affairs\\b")),
        titlePatterns = listOf(Regex("\\bcurrent\\s+affairs\\b")),
      ),
    )

  private val rulesByName: Map<String, SubjectRule> =
    subjectRules.associateBy { it.canonicalName.lowercase(Locale.US) }

  private val classPatterns: Map<String, Regex> =
    mapOf(
      "class 9" to Regex("\\b(?:class|cbse|std|grade|ncert)\\s*(?:9(?:th)?|ix)\\b|\\b9th\\b"),
      "class 10" to Regex("\\b(?:class|cbse|std|grade|ncert)\\s*(?:10(?:th)?|x)\\b|\\b10th\\b"),
      "class 11" to Regex("\\b(?:class|cbse|std|grade|ncert)\\s*(?:11(?:th)?|xi)\\b|\\b11th\\b"),
      "class 12" to Regex("\\b(?:class|cbse|std|grade|ncert)\\s*(?:12(?:th)?|xii)\\b|\\b12th\\b"),
    )

  private val class10ItFallbackRegex =
    Regex("\\b402\\b|\\bemployability\\s+skills\\s*ii\\b")

  fun normalize(text: String): String =
    WHITESPACE_REGEX
      .replace(SEPARATOR_REGEX.replace(text.lowercase(Locale.US), " "), " ")
      .trim()

  private fun sanitizeForRule(normalizedText: String, canonicalName: String): String {
    if (canonicalName.equals("Science", ignoreCase = true)) {
      return COMPOUND_NON_GENERAL_SCIENCE_REGEX.replace(normalizedText, " ").trim()
    }
    if (canonicalName.equals("Computer Science", ignoreCase = true)) {
      // Do not steal a label explicitly tagged Information Technology unless it also explicitly says Computer Science
      if (
        normalizedText.contains("information technology") &&
          !normalizedText.contains("computer science")
      ) {
        return ""
      }
    }
    return normalizedText
  }

  private fun matchesRuleText(
    normalizedText: String,
    rule: SubjectRule,
    isTitle: Boolean,
  ): Boolean {
    if (normalizedText.isBlank()) return false
    val candidate = sanitizeForRule(normalizedText, rule.canonicalName)
    if (candidate.isBlank()) return false
    if (!isTitle && candidate in rule.exactAliases) return true
    val patterns = if (isTitle) rule.titlePatterns else rule.labelPatterns
    return patterns.any { it.containsMatchIn(candidate) }
  }

  fun detectSubjectTag(labels: List<String>, title: String): String {
    val normalizedLabels = labels.map(::normalize).filter { it.isNotBlank() }
    val normalizedTitle = normalize(title)
    return detectSubjectTagNormalized(labels, normalizedLabels, normalizedTitle)
  }

  internal fun detectSubjectTagNormalized(
    rawLabels: List<String>,
    normalizedLabels: List<String>,
    normalizedTitle: String,
  ): String {
    // 1. Exact single-subject Blogger label always wins (e.g., "Computer Science", "Science")
    for (rule in subjectRules) {
      if (normalizedLabels.any { it in rule.exactAliases }) {
        return rule.canonicalName
      }
    }

    // 2. Compound Blogger labels (e.g., "Class 10 Computer Science", "Class 12 CS Notes")
    for (rule in subjectRules) {
      if (normalizedLabels.any { matchesRuleText(it, rule, isTitle = false) }) {
        return rule.canonicalName
      }
    }

    // 3. Fallback to post title only when labels don't specify a known subject
    for (rule in subjectRules) {
      if (matchesRuleText(normalizedTitle, rule, isTitle = true)) {
        return rule.canonicalName
      }
    }

    return rawLabels.firstOrNull() ?: "General"
  }

  fun detectClassTag(labels: List<String>, title: String): String {
    val normalizedLabels = labels.map(::normalize).filter { it.isNotBlank() }
    val normalizedTitle = normalize(title)
    return detectClassTagNormalized(normalizedLabels, normalizedTitle)
  }

  internal fun detectClassTagNormalized(
    normalizedLabels: List<String>,
    normalizedTitle: String,
  ): String {
    for (label in normalizedLabels) {
      when {
        classPatterns.getValue("class 10").containsMatchIn(label) -> return "Class 10"
        classPatterns.getValue("class 9").containsMatchIn(label) -> return "Class 9"
        classPatterns.getValue("class 11").containsMatchIn(label) -> return "Class 11"
        classPatterns.getValue("class 12").containsMatchIn(label) -> return "Class 12"
      }
    }

    when {
      classPatterns.getValue("class 10").containsMatchIn(normalizedTitle) ||
        class10ItFallbackRegex.containsMatchIn(normalizedTitle) ||
        normalizedLabels.any { class10ItFallbackRegex.containsMatchIn(it) } -> return "Class 10"
      classPatterns.getValue("class 9").containsMatchIn(normalizedTitle) -> return "Class 9"
      classPatterns.getValue("class 11").containsMatchIn(normalizedTitle) -> return "Class 11"
      classPatterns.getValue("class 12").containsMatchIn(normalizedTitle) -> return "Class 12"
    }

    val combined = (normalizedLabels.joinToString(" ") + " " + normalizedTitle).trim()
    return when {
      combined.contains("board notice") || normalizedLabels.any { it.contains("notice") } -> "Notice"
      combined.contains("current affairs") -> "Current Affairs"
      combined.contains("question paper") -> "Question Papers"
      normalizedLabels.any { it.contains("study material") } -> "Study Material"
      else -> "General"
    }
  }

  fun postMatchesClass(post: StudyPost, className: String): Boolean {
    if (post.classTag.equals(className, ignoreCase = true)) return true
    val key = normalize(className)
    val pattern = classPatterns[key]
    if (pattern != null) {
      if (post.normalizedLabels.any { pattern.containsMatchIn(it) }) return true
      if (pattern.containsMatchIn(post.normalizedTitle)) return true
      return false
    }
    return post.normalizedLabels.any { it.contains(key) }
  }

  fun postMatchesSubject(post: StudyPost, subjectName: String): Boolean {
    if (post.subjectTag.equals(subjectName, ignoreCase = true)) return true
    val targetKey = normalize(subjectName)
    val rule = rulesByName[targetKey]
    if (rule != null) {
      val normalizedLabels = post.normalizedLabels
      // Never let generic "computer" label steal a post explicitly labelled Information Technology unless also explicitly Computer Science
      if (
        rule.canonicalName.equals("Computer Science", ignoreCase = true) &&
          normalizedLabels.any { it.contains("information technology") || it == "it" || it.contains("402") } &&
          normalizedLabels.none {
            it.contains("computer science") ||
              it.contains("computerscience") ||
              it.contains("comp sci") ||
              it.contains("comp science") ||
              it == "cs" ||
              it.contains("083")
          }
      ) {
        return false
      }
      if (normalizedLabels.any { matchesRuleText(it, rule, isTitle = false) }) {
        return true
      }
      // Only allow title match if the post wasn't explicitly assigned to another distinct subject
      val knownOtherSubject =
        post.subjectTag.isNotBlank() &&
          !post.subjectTag.equals("General", ignoreCase = true) &&
          rulesByName.containsKey(normalize(post.subjectTag))
      if (!knownOtherSubject && matchesRuleText(post.normalizedTitle, rule, isTitle = true)) {
        return true
      }
      return false
    }
    return post.labels.any { it.equals(subjectName, ignoreCase = true) }
  }

  fun postMatchesCategory(post: StudyPost, categoryTitle: String): Boolean {
    if (categoryTitle.isBlank() || categoryTitle.equals("All Posts", ignoreCase = true)) return true
    if (post.materialCategory.equals(categoryTitle, ignoreCase = true)) return true
    val target = normalize(categoryTitle)
    return post.normalizedLabels.any { norm ->
      norm.contains(target) ||
        when (target) {
          "mcqs practice" -> norm.contains("mcq") || norm.contains("quiz")
          "previous year question papers" ->
            norm.contains("previous year") || norm.contains("pyq") || norm.contains("question paper") || norm.contains("sample paper")
          "ncert book and solutions" -> norm.contains("ncert")
          "important questions" -> norm.contains("important question") || norm.contains("imp question")
          "chapter wise notes" -> norm.contains("notes") || norm.contains("chapter wise")
          else -> false
        }
    }
  }
}

object BloggerFeedParser {

  private val TAG_REGEX = Regex("(?s)<[^>]+>")
  private val ENTITY_REGEX = Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);")
  private val UNIT_REGEX =
    Regex("(Part\\s*[AB]\\s*[-—:]*\\s*Unit\\s*\\d+|Unit\\s*\\d+|Session\\s*[:\\s]*\\d+)", RegexOption.IGNORE_CASE)
  private val ISO_DATE_REGEX =
    Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d{1,3})\\d*)?(Z|[+-]\\d{2}:?\\d{2})?$")
  private val WHITESPACE_REGEX = Regex("\\s+")

  private val shortDateFormatter =
    ThreadLocal.withInitial { SimpleDateFormat("MMM d, yyyy", Locale.US) }
  private val longDateFormatter =
    ThreadLocal.withInitial { SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US) }

  private val NAMED_ENTITIES =
    mapOf(
      "amp" to "&",
      "lt" to "<",
      "gt" to ">",
      "quot" to "\"",
      "apos" to "'",
      "nbsp" to " ",
      "mdash" to "—",
      "ndash" to "–",
      "bull" to "•",
      "hellip" to "…",
      "lsquo" to "‘",
      "rsquo" to "’",
      "ldquo" to "“",
      "rdquo" to "”",
      "copy" to "©",
      "reg" to "®",
      "trade" to "™",
      "times" to "×",
      "divide" to "÷",
      "rarr" to "→",
      "larr" to "←",
      "deg" to "°",
      "plusmn" to "±",
    )

  private val START_INDEX_QUERY_REGEX = Regex("[?&]start-index=(\\d+)", RegexOption.IGNORE_CASE)

  fun parseFeedWithMetadata(rawJson: String): ParsedBloggerFeed {
    val root = JSONObject(rawJson)
    val feed = root.optJSONObject("feed") ?: return ParsedBloggerFeed(emptyList(), 0, null, "")
    val totalResults =
      feed.optJSONObject("openSearch\$totalResults")?.optString("\$t")?.toIntOrNull() ?: 0
    val feedUpdated = feed.optJSONObject("updated")?.optString("\$t").orEmpty().trim()
    var nextStartIndex: Int? = null
    val feedLinks = feed.optJSONArray("link")
    if (feedLinks != null) {
      for (i in 0 until feedLinks.length()) {
        val linkObj = feedLinks.optJSONObject(i) ?: continue
        if (linkObj.optString("rel") == "next") {
          val href = linkObj.optString("href")
          nextStartIndex = START_INDEX_QUERY_REGEX.find(href)?.groupValues?.getOrNull(1)?.toIntOrNull()
          break
        }
      }
    }
    val entries =
      feed.optJSONArray("entry")
        ?: return ParsedBloggerFeed(emptyList(), totalResults, nextStartIndex, feedUpdated)

    val posts = ArrayList<StudyPost>(entries.length())
    for (i in 0 until entries.length()) {
      val entry = entries.optJSONObject(i) ?: continue
      val post = parseEntry(entry)
      if (post != null) {
        posts.add(post)
      }
    }
    return ParsedBloggerFeed(
      posts = posts,
      totalResults = totalResults.coerceAtLeast(posts.size),
      nextPageStartIndex = nextStartIndex,
      feedUpdated = feedUpdated,
    )
  }

  fun parseFeedJson(rawJson: String): List<StudyPost> = parseFeedWithMetadata(rawJson).posts

  private fun parseEntry(entry: JSONObject): StudyPost? {
    val rawTitle = entry.optJSONObject("title")?.optString("\$t").orEmpty()
    val title = cleanText(rawTitle).ifBlank { return null }

    val id =
      entry.optJSONObject("id")?.optString("\$t")?.ifBlank { title.hashCode().toString() }
        ?: title.hashCode().toString()

    val htmlContent =
      entry.optJSONObject("content")?.optString("\$t")?.takeIf { it.isNotBlank() }
        ?: entry.optJSONObject("summary")?.optString("\$t").orEmpty()

    val publishedRaw = entry.optJSONObject("published")?.optString("\$t").orEmpty()
    val publishedEpochMs = parsePublishedEpochMs(publishedRaw)
    val (shortDate, longDate) = formatPublishedDate(publishedEpochMs)

    val authorName =
      entry
        .optJSONArray("author")
        ?.optJSONObject(0)
        ?.optJSONObject("name")
        ?.optString("\$t")
        ?.trim()
        ?.takeIf { it.isNotBlank() } ?: "GYAN PETIKA"

    val commentCount =
      entry.optJSONObject("thr\$total")?.optString("\$t")?.toIntOrNull() ?: 0

    var alternateUrl = BundledContent.BLOG_BASE_URL
    val links = entry.optJSONArray("link")
    if (links != null) {
      for (j in 0 until links.length()) {
        val linkObj = links.optJSONObject(j) ?: continue
        if (linkObj.optString("rel") == "alternate") {
          val href = linkObj.optString("href")
          if (href.isNotBlank()) {
            alternateUrl = href
            break
          }
        }
      }
    }

    val mediaThumb =
      entry
        .optJSONObject("media\$thumbnail")
        ?.optString("url")
        ?.takeIf { it.startsWith("http") }
        ?.replace("/s72-c/", "/s400/")
    val firstImgThumb = if (mediaThumb == null) extractFirstImageUrl(htmlContent) else null
    val thumbnailUrl = mediaThumb ?: firstImgThumb

    val labels = mutableListOf<String>()
    val categories = entry.optJSONArray("category")
    if (categories != null) {
      for (j in 0 until categories.length()) {
        val term = categories.optJSONObject(j)?.optString("term").orEmpty().trim()
        if (term.isNotBlank()) labels.add(term)
      }
    }

    val normalizedLabels = labels.map(SubjectMatcher::normalize).filter { it.isNotBlank() }
    val normalizedTitle = SubjectMatcher.normalize(title)
    val classTag = SubjectMatcher.detectClassTagNormalized(normalizedLabels, normalizedTitle)
    val subjectTag = SubjectMatcher.detectSubjectTagNormalized(labels, normalizedLabels, normalizedTitle)
    val materialCategory = detectMaterialCategory(labels, title)
    val subLabel = detectSubLabel(labels, title, materialCategory)
    val categoryLabel = buildCategoryLabel(classTag, subjectTag)

    val (rawSnippet, wordCount) = extractSnippetAndWordCount(htmlContent, maxSnippetChars = 260)
    val decodedSnippet =
      if ('&' in rawSnippet) {
        WHITESPACE_REGEX.replace(decodeHtmlEntities(rawSnippet).replace('\u00A0', ' '), " ").trim()
      } else {
        rawSnippet
      }
    val snippet =
      if (decodedSnippet.length > 180) {
        decodedSnippet.take(177).trimEnd() + "…"
      } else {
        decodedSnippet.ifBlank { "$classTag • $subjectTag study notes and revision material." }
      }

    val minutes = (wordCount / 180).coerceAtLeast(3)
    val readTime = "$minutes min read"

    return StudyPost(
      id = id,
      title = title,
      classTag = classTag,
      subjectTag = subjectTag,
      categoryLabel = categoryLabel,
      subLabel = subLabel,
      materialCategory = materialCategory,
      publishedDate = shortDate,
      fullPublishedDate = longDate,
      estimatedReadTime = readTime,
      snippet = snippet,
      htmlContent = htmlContent.ifBlank { "<p>$snippet</p>" },
      postUrl = alternateUrl,
      labels = labels,
      authorName = authorName,
      thumbnailUrl = thumbnailUrl,
      commentCount = commentCount,
      banner = null,
      isBundled = false,
      publishedEpochMs = publishedEpochMs,
    )
  }

  fun cleanText(input: String): String {
    if (input.isBlank()) return ""
    val noTags = if ('<' in input) TAG_REGEX.replace(input, " ") else input
    val decoded = if ('&' in noTags) decodeHtmlEntities(noTags) else noTags
    return WHITESPACE_REGEX.replace(decoded.replace('\u00A0', ' '), " ").trim()
  }

  private fun extractFirstImageUrl(html: String): String? {
    var searchFrom = 0
    while (searchFrom < html.length) {
      val imgIdx = html.indexOf("<img", startIndex = searchFrom, ignoreCase = true)
      if (imgIdx < 0) return null
      val afterName = imgIdx + 4
      if (afterName < html.length && !html[afterName].isWhitespace() && html[afterName] != '>') {
        searchFrom = afterName
        continue
      }
      val tagEnd = html.indexOf('>', startIndex = afterName)
      if (tagEnd < 0) return null
      val srcIdx = html.indexOf("src=", startIndex = afterName, ignoreCase = true)
      if (srcIdx in afterName until tagEnd) {
        val quoteIdx = srcIdx + 4
        if (quoteIdx < tagEnd) {
          val quote = html[quoteIdx]
          if (quote == '"' || quote == '\'') {
            val endQuote = html.indexOf(quote, startIndex = quoteIdx + 1)
            if (endQuote in (quoteIdx + 1)..tagEnd) {
              val url = html.substring(quoteIdx + 1, endQuote).trim()
              if (url.startsWith("http://") || url.startsWith("https://")) {
                return url
              }
            }
          }
        }
      }
      searchFrom = tagEnd + 1
    }
    return null
  }

  private fun extractSnippetAndWordCount(
    html: String,
    maxSnippetChars: Int,
  ): Pair<String, Int> {
    if (html.isBlank()) return "" to 0
    val len = html.length
    val snippet = StringBuilder(maxSnippetChars + 16)
    var i = 0
    var words = 0
    var inWord = false
    var lastWasSpace = true

    while (i < len) {
      val c = html[i]
      if (c == '<') {
        if (i + 3 < len && html[i + 1] == '!' && html[i + 2] == '-' && html[i + 3] == '-') {
          val endComment = html.indexOf("-->", i + 4)
          i = if (endComment >= 0) endComment + 3 else len
          inWord = false
          continue
        }
        val tagEnd = html.indexOf('>', i + 1)
        if (tagEnd < 0) break

        // Detect <script ...> or <style ...> and skip entire block without regex allocations
        if (matchesTagName(html, i + 1, "script")) {
          val closeIdx = indexOfClosingTag(html, tagEnd + 1, "</script")
          i = if (closeIdx >= 0) closeIdx else len
          inWord = false
          continue
        }
        if (matchesTagName(html, i + 1, "style")) {
          val closeIdx = indexOfClosingTag(html, tagEnd + 1, "</style")
          i = if (closeIdx >= 0) closeIdx else len
          inWord = false
          continue
        }

        if (inWord) {
          inWord = false
        }
        if (snippet.length < maxSnippetChars && !lastWasSpace) {
          snippet.append(' ')
          lastWasSpace = true
        }
        i = tagEnd + 1
        continue
      }

      val isWs = c.isWhitespace() || c == '\u00A0'
      if (isWs) {
        inWord = false
        if (snippet.length < maxSnippetChars && !lastWasSpace) {
          snippet.append(' ')
          lastWasSpace = true
        }
      } else {
        if (!inWord) {
          words++
          inWord = true
        }
        if (snippet.length < maxSnippetChars) {
          snippet.append(c)
          lastWasSpace = false
        }
      }
      i++
    }

    return snippet.toString().trim() to words
  }

  private fun matchesTagName(html: String, start: Int, tagName: String): Boolean {
    val end = start + tagName.length
    if (end > html.length) return false
    for (k in tagName.indices) {
      if (html[start + k].lowercaseChar() != tagName[k]) return false
    }
    if (end == html.length) return true
    val next = html[end]
    return next == '>' || next == '/' || next.isWhitespace()
  }

  private fun indexOfClosingTag(html: String, fromIndex: Int, closingPrefix: String): Int {
    val idx = html.indexOf(closingPrefix, startIndex = fromIndex, ignoreCase = true)
    if (idx < 0) return -1
    val closeAngle = html.indexOf('>', idx + closingPrefix.length)
    return if (closeAngle >= 0) closeAngle + 1 else html.length
  }

  private fun decodeHtmlEntities(text: String): String =
    ENTITY_REGEX.replace(text) { match ->
      val token = match.groupValues[1]
      when {
        token.startsWith("#x", ignoreCase = true) -> {
          val cp = token.substring(2).toIntOrNull(16)
          if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else match.value
        }
        token.startsWith("#") -> {
          val cp = token.substring(1).toIntOrNull(10)
          if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else match.value
        }
        else -> NAMED_ENTITIES[token.lowercase(Locale.US)] ?: match.value
      }
    }

  private fun parsePublishedEpochMs(raw: String): Long {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return 0L
    val match = ISO_DATE_REGEX.matchEntire(trimmed) ?: return 0L
    val year = match.groupValues[1].toIntOrNull() ?: return 0L
    val month = match.groupValues[2].toIntOrNull() ?: return 0L
    val day = match.groupValues[3].toIntOrNull() ?: return 0L
    val hour = match.groupValues[4].toIntOrNull() ?: return 0L
    val minute = match.groupValues[5].toIntOrNull() ?: return 0L
    val second = match.groupValues[6].toIntOrNull() ?: return 0L
    val millisRaw = match.groupValues[7]
    val millis =
      if (millisRaw.isEmpty()) 0
      else millisRaw.padEnd(3, '0').toIntOrNull() ?: 0

    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    cal.clear()
    cal.set(year, month - 1, day, hour, minute, second)
    cal.set(Calendar.MILLISECOND, millis)
    var epoch = cal.timeInMillis

    val tz = match.groupValues[8]
    if (tz.isNotEmpty() && tz != "Z" && tz != "z") {
      val sign = if (tz[0] == '-') -1 else 1
      val digits = tz.substring(1).replace(":", "")
      if (digits.length == 4) {
        val tzHours = digits.substring(0, 2).toIntOrNull() ?: 0
        val tzMins = digits.substring(2, 4).toIntOrNull() ?: 0
        val offsetMs = sign * ((tzHours * 60L + tzMins) * 60_000L)
        epoch -= offsetMs
      }
    }
    return epoch
  }

  private fun formatPublishedDate(epochMs: Long): Pair<String, String> {
    if (epochMs > 0L) {
      val date = Date(epochMs)
      val shortText = shortDateFormatter.get()?.format(date) ?: "Nov 13, 2026"
      val longText = longDateFormatter.get()?.format(date) ?: "Friday, November 13, 2026"
      return shortText to longText
    }
    return "Nov 13, 2026" to "Friday, November 13, 2026"
  }

  private fun detectMaterialCategory(labels: List<String>, title: String): String {
    val labelText = labels.joinToString(" ").lowercase(Locale.US)
    val fromLabel =
      when {
        labelText.contains("mcq") || labelText.contains("quiz") -> "MCQs Practice"
        labelText.contains("previous year") ||
          labelText.contains("question paper") ||
          labelText.contains("pyq") ||
          labelText.contains("sample paper") -> "Previous Year Question Papers"
        labelText.contains("ncert") -> "NCERT Book and Solutions"
        labelText.contains("important question") || labelText.contains("imp question") ->
          "Important Questions"
        labelText.contains("chapter-wise") || labelText.contains("chapter wise") || labelText.contains("notes") ->
          "Chapter-wise Notes"
        else -> null
      }
    if (fromLabel != null) return fromLabel

    val titleLower = title.lowercase(Locale.US)
    return when {
      titleLower.contains("mcq") || titleLower.contains("quiz") -> "MCQs Practice"
      titleLower.contains("previous year") ||
        titleLower.contains("question paper") ||
        titleLower.contains("pyq") ||
        titleLower.contains("sample paper") -> "Previous Year Question Papers"
      titleLower.contains("ncert") -> "NCERT Book and Solutions"
      titleLower.contains("important question") -> "Important Questions"
      else -> "Chapter-wise Notes"
    }
  }

  private fun detectSubLabel(labels: List<String>, title: String, fallback: String): String {
    val unitMatch = UNIT_REGEX.find(title)
    if (unitMatch != null) return WHITESPACE_REGEX.replace(unitMatch.value, " ").trim()
    val conciseLabel = labels.firstOrNull { !it.startsWith("Class ", ignoreCase = true) }
    return conciseLabel ?: fallback
  }

  private fun buildCategoryLabel(classTag: String, subjectTag: String): String {
    return if (classTag == "Class 10" && subjectTag == "Information Technology") {
      "CBSE Class 10 IT (402)"
    } else if (classTag == subjectTag) {
      "GYAN PETIKA • $subjectTag"
    } else {
      "CBSE $classTag • $subjectTag"
    }
  }
}
