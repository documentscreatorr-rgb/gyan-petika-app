package com.example.ui.components

import androidx.compose.runtime.Immutable
import androidx.core.text.HtmlCompat
import com.example.data.ArticleBanner
import com.example.data.StudyPost

@Immutable
sealed interface ArticleBlock {
  @Immutable
  data class HeroBannerBlock(val banner: ArticleBanner) : ArticleBlock

  @Immutable
  data class SectionHeaderBlock(val number: String, val heading: String) : ArticleBlock

  @Immutable
  data class HeadingBlock(val level: Int, val text: String) : ArticleBlock

  @Immutable
  data class ParagraphBlock(val text: String) : ArticleBlock

  @Immutable
  data class BulletListBlock(val items: List<String>) : ArticleBlock

  @Immutable
  data class McqQuestionBlock(val text: String) : ArticleBlock

  @Immutable
  data class McqAnswerBlock(val text: String) : ArticleBlock

  @Immutable
  data class ImageBlock(val url: String, val alt: String) : ArticleBlock

  @Immutable
  data class TableBlock(val rows: List<List<String>>) : ArticleBlock
}

object ArticleHtmlParser {

  private val STYLE_REGEX = Regex("(?is)<style[^>]*>.*?</style>")
  private val SCRIPT_REGEX = Regex("(?is)<script[^>]*>.*?</script>")
  private val SECTION_REGEX =
    Regex("(?is)<div[^>]*class=[\"'][^\"']*gp-section[^\"']*[\"'][^>]*data-num=[\"']([^\"']+)[\"'][^>]*>(.*?)</div>")
  private val HEADER_TAG_REGEX = Regex("(?is)<h[1-4][^>]*>(.*?)</h[1-4]>")
  private val TOKEN_REGEX =
    Regex(
      "(?is)(<h([1-4])[^>]*>.*?</h\\2>|<ul[^>]*>.*?</ul>|<ol[^>]*>.*?</ol>|<table[^>]*>.*?</table>|<img[^>]*src=[\"']([^\"']+)[\"'][^>]*>|<p[^>]*>.*?</p>|<blockquote[^>]*>.*?</blockquote>)"
    )
  private val NUM_PREFIX_REGEX = Regex("^(\\d{1,2})[.:)\\s-]+(.+)$")
  private val LI_REGEX = Regex("(?is)<li[^>]*>(.*?)</li>")
  private val ALT_REGEX = Regex("(?i)alt=[\"']([^\"']*)[\"']")
  private val IMG_SRC_REGEX = Regex("(?is)<img[^>]*src=[\"']([^\"']+)[\"'][^>]*>")
  private val TR_REGEX = Regex("(?is)<tr[^>]*>(.*?)</tr>")
  private val CELL_REGEX = Regex("(?is)<t[dh][^>]*>(.*?)</t[dh]>")
  private val ANS_PREFIX_REGEX = Regex("^(Answer|Ans|Correct Answer)\\s*[:\\-]", RegexOption.IGNORE_CASE)
  private val Q_PREFIX_REGEX = Regex("^Q\\s*\\d*\\s*[.):]", RegexOption.IGNORE_CASE)
  private val BR_REGEX = Regex("(?i)<br\\s*/?>")
  private val BLOCK_END_REGEX = Regex("(?i)</(div|p|li|tr)>")
  private val WHITESPACE_REGEX = Regex("\\s+")

  fun parse(post: StudyPost): List<ArticleBlock> {
    val blocks = mutableListOf<ArticleBlock>()
    if (post.banner != null) {
      blocks.add(ArticleBlock.HeroBannerBlock(post.banner))
    }

    val html =
      post.htmlContent
        .replace(STYLE_REGEX, "")
        .replace(SCRIPT_REGEX, "")
        .trim()

    if (html.isBlank()) {
      blocks.add(ArticleBlock.ParagraphBlock(post.snippet))
      return blocks
    }

    // Extract section blocks if structured with gp-section, otherwise parse sequentially
    val sectionMatches = SECTION_REGEX.findAll(html).toList()

    if (sectionMatches.isNotEmpty()) {
      for (match in sectionMatches) {
        val secNum = match.groupValues[1].trim()
        val inner = match.groupValues[2]
        val h2Match = HEADER_TAG_REGEX.find(inner)
        if (h2Match != null) {
          val headingText = cleanHtmlText(h2Match.groupValues[1])
          if (headingText.isNotBlank()) {
            blocks.add(ArticleBlock.SectionHeaderBlock(secNum, headingText))
          }
          val remainder = inner.replaceFirst(h2Match.value, "")
          parseHtmlFragment(remainder, blocks, autoNumberSections = false)
        } else {
          parseHtmlFragment(inner, blocks, autoNumberSections = false)
        }
      }
    } else {
      parseHtmlFragment(html, blocks, autoNumberSections = true)
    }

    if (blocks.isEmpty() || (blocks.size == 1 && blocks[0] is ArticleBlock.HeroBannerBlock)) {
      blocks.add(ArticleBlock.ParagraphBlock(post.snippet))
    }

    return blocks
  }

  private fun parseHtmlFragment(
    fragment: String,
    blocks: MutableList<ArticleBlock>,
    autoNumberSections: Boolean,
  ) {
    var sectionCounter = 1
    var lastIndex = 0
    val matches = TOKEN_REGEX.findAll(fragment).toList()

    if (matches.isEmpty()) {
      val lines = cleanHtmlLines(fragment)
      lines.forEach { line -> classifyLine(line, blocks) }
      return
    }

    for (m in matches) {
      if (m.range.first > lastIndex) {
        val gap = fragment.substring(lastIndex, m.range.first)
        cleanHtmlLines(gap).forEach { line -> classifyLine(line, blocks) }
      }
      lastIndex = m.range.last + 1

      val raw = m.value
      when {
        raw.startsWith("<h", ignoreCase = true) -> {
          val level = m.groupValues[2].toIntOrNull() ?: 2
          val text = cleanHtmlText(raw)
          if (text.isNotBlank()) {
            if (autoNumberSections && level <= 2 && sectionCounter <= 20) {
              val numMatch = NUM_PREFIX_REGEX.find(text)
              if (numMatch != null) {
                val n = numMatch.groupValues[1].padStart(2, '0')
                blocks.add(ArticleBlock.SectionHeaderBlock(n, numMatch.groupValues[2].trim()))
              } else {
                blocks.add(
                  ArticleBlock.SectionHeaderBlock(
                    sectionCounter.toString().padStart(2, '0'),
                    text,
                  )
                )
              }
              sectionCounter++
            } else {
              blocks.add(ArticleBlock.HeadingBlock(level, text))
            }
          }
        }

        raw.startsWith("<ul", ignoreCase = true) || raw.startsWith("<ol", ignoreCase = true) -> {
          val items =
            LI_REGEX.findAll(raw).map { cleanHtmlText(it.groupValues[1]) }.filter { it.isNotBlank() }.toList()
          if (items.isNotEmpty()) {
            blocks.add(ArticleBlock.BulletListBlock(items))
          }
        }

        raw.startsWith("<table", ignoreCase = true) -> {
          val rows = parseTable(raw)
          if (rows.isNotEmpty()) {
            blocks.add(ArticleBlock.TableBlock(rows))
          }
        }

        raw.startsWith("<img", ignoreCase = true) -> {
          val src = m.groupValues[3].trim()
          if (src.startsWith("http://") || src.startsWith("https://")) {
            val alt =
              ALT_REGEX.find(raw)?.groupValues?.getOrNull(1).orEmpty()
            blocks.add(ArticleBlock.ImageBlock(src, cleanHtmlText(alt)))
          }
        }

        else -> {
          // Check if paragraph contains an inline image
          val imgInside = IMG_SRC_REGEX.find(raw)
          if (imgInside != null) {
            val src = imgInside.groupValues[1].trim()
            if (src.startsWith("http://") || src.startsWith("https://")) {
              blocks.add(ArticleBlock.ImageBlock(src, ""))
            }
          }
          val text = cleanHtmlText(raw)
          if (text.isNotBlank()) {
            val isExplicitQuestion =
              raw.contains("mcq-q", ignoreCase = true) ||
                raw.contains("#D32F2F", ignoreCase = true) ||
                raw.contains("rgb(211, 47, 47)", ignoreCase = true)
            val isExplicitAnswer =
              raw.contains("mcq-a", ignoreCase = true) ||
                raw.contains("#2E7D32", ignoreCase = true) ||
                raw.contains("rgb(46, 125, 50)", ignoreCase = true)

            when {
              isExplicitQuestion -> blocks.add(ArticleBlock.McqQuestionBlock(text))
              isExplicitAnswer -> blocks.add(ArticleBlock.McqAnswerBlock(text))
              else -> classifyLine(text, blocks)
            }
          }
        }
      }
    }

    if (lastIndex < fragment.length) {
      val tail = fragment.substring(lastIndex)
      cleanHtmlLines(tail).forEach { line -> classifyLine(line, blocks) }
    }
  }

  private fun parseTable(rawTable: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    for (tr in TR_REGEX.findAll(rawTable)) {
      val cells = CELL_REGEX.findAll(tr.groupValues[1]).map { cleanHtmlText(it.groupValues[1]) }.toList()
      if (cells.any { it.isNotBlank() }) {
        rows.add(cells)
      }
    }
    return rows
  }

  private fun classifyLine(line: String, blocks: MutableList<ArticleBlock>) {
    val trimmed = line.trim()
    if (trimmed.isBlank()) return
    when {
      ANS_PREFIX_REGEX.containsMatchIn(trimmed) ->
        blocks.add(ArticleBlock.McqAnswerBlock(trimmed))
      Q_PREFIX_REGEX.containsMatchIn(trimmed) ->
        blocks.add(ArticleBlock.McqQuestionBlock(trimmed))
      else -> blocks.add(ArticleBlock.ParagraphBlock(trimmed))
    }
  }

  private fun cleanHtmlLines(raw: String): List<String> {
    val withBreaks =
      raw
        .replace(BR_REGEX, "\n")
        .replace(BLOCK_END_REGEX, "\n")
    val decoded = HtmlCompat.fromHtml(withBreaks, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
    return decoded
      .split("\n")
      .map { WHITESPACE_REGEX.replace(it.replace('\u00A0', ' '), " ").trim() }
      .filter { it.isNotBlank() }
  }

  fun cleanHtmlText(raw: String): String {
    if (raw.isBlank()) return ""
    val decoded = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
    return WHITESPACE_REGEX.replace(decoded.replace('\u00A0', ' '), " ").trim()
  }
}
