package com.vasudevanmv.sharetts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.dankito.readability4j.Readability4J
import org.jsoup.HttpStatusException
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.SocketTimeoutException
import java.net.UnknownHostException

data class Article(
    val title: String,
    val paragraphs: List<String>
)

/** Thrown with a message safe to show directly to the user. */
class ArticleFetchException(message: String) : Exception(message)

/**
 * Extracts a URL from raw shared text. CapyReader / Chrome usually share
 * either a bare URL or "Title\nhttps://example.com/article".
 */
fun extractUrl(sharedText: String): String? {
    val regex = Regex("""https?://\S+""")
    return regex.find(sharedText)?.value?.trimEnd('.', ')', ']', ',')
}

object ArticleExtractor {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    suspend fun fetch(url: String): Article = withContext(Dispatchers.IO) {
        val html = fetchHtml(url)

        // Primary path: Mozilla's Readability algorithm (same family used by
        // Firefox/Chromium reader mode and most RSS readers). It scores by
        // text density across the whole tree, so it correctly reassembles
        // content that page builders (WPBakery, Elementor, etc.) split across
        // many sibling blocks — which is where our own container heuristic
        // used to fall short.
        val readabilityResult = runCatching {
            val article = Readability4J(url, html).parse()
            val contentHtml = article.content
            var paragraphs = if (contentHtml.isNullOrBlank()) {
                emptyList()
            } else {
                Jsoup.parse(contentHtml, url).select("p")
                    .map { it.text().trim() }
                    .filter { it.length > 20 }
            }
            if (paragraphs.isEmpty()) {
                // Some extracted content uses plain <div> blocks rather than <p>
                // tags; fall back to the plain text split on blank lines.
                paragraphs = article.textContent
                    ?.split(Regex("\n\\s*\n"))
                    ?.map { it.trim() }
                    ?.filter { it.length > 20 }
                    ?: emptyList()
            }
            Pair(article.title, paragraphs)
        }.getOrNull()

        if (readabilityResult != null && readabilityResult.second.isNotEmpty()) {
            val title = readabilityResult.first?.trim().takeUnless { it.isNullOrBlank() }
                ?: "Untitled article"
            return@withContext Article(title = title, paragraphs = readabilityResult.second)
        }

        // Fallback: our own density heuristic on the raw document, for the
        // rare page Readability itself can't find a good root for.
        val doc = Jsoup.parse(html, url)
        doc.select("script, style, nav, header, footer, aside, form, noscript, iframe").remove()
        doc.select("[class*=comment], [id*=comment], [class*=sidebar], [class*=advert], [class*=ad-]").remove()

        val title = doc.title().ifBlank { "Untitled article" }
        val container = pickBestContainer(doc)
        val paragraphs = container.select("p")
            .map { it.text().trim() }
            .filter { it.length > 40 }

        if (paragraphs.isEmpty()) {
            throw ArticleFetchException(
                "Fetched the page but found no article text — it may load content via JavaScript."
            )
        }

        Article(title = title, paragraphs = paragraphs)
    }

    private fun fetchHtml(url: String): String {
        try {
            return Jsoup.connect(url)
                .userAgent(USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .referrer("https://www.google.com/")
                .timeout(20000)
                .followRedirects(true)
                .maxBodySize(0)
                .execute()
                .body()
        } catch (e: HttpStatusException) {
            val reason = when (e.statusCode) {
                403 -> "blocked automated access (403 — likely bot protection)"
                404 -> "page not found (404)"
                else -> "returned HTTP ${e.statusCode}"
            }
            throw ArticleFetchException("This site $reason.")
        } catch (e: UnknownHostException) {
            throw ArticleFetchException("Couldn't resolve that domain. Check the link or your connection.")
        } catch (e: SocketTimeoutException) {
            throw ArticleFetchException("The site took too long to respond.")
        } catch (e: Exception) {
            throw ArticleFetchException("Fetch failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Fallback heuristic, only used if Readability4J can't find good content. */
    private fun pickBestContainer(doc: Document): Element {
        val candidates = doc.select("article, div, section, main")
        var best: Element = doc.body()
        var bestScore = 0

        for (candidate in candidates) {
            val score = candidate.select("p").text().length
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }

        return if (bestScore > 200) best else doc.body()
    }
}
