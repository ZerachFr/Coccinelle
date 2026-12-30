package fr.deckandroid.app

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val REVEIL_URL = "https://www.courrierinternational.com/reveil"
internal val PARIS = ZoneId.of("Europe/Paris")
internal const val REVEIL_MAX_ITEMS = 12

internal data class ReveilHeadline(val title: String, val url: String, val imageUrl:String? = null) {
    fun key(date:LocalDate):String = MessageDigest.getInstance("SHA-256").digest((date.toString()+"\n"+title).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
internal data class ReveilEdition(val date: LocalDate, val pageUrl: String, val headlines: List<ReveilHeadline>)

/** Strict publisher-only links. No access to other hosts, protocols, tracking queries or login paths. */
internal object ReveilLinks {
    private const val HOST = "www.courrierinternational.com"

    private fun checked(raw: String, base: String? = null): URI? = runCatching {
        val uri = if (base == null) URI(raw) else URI(base).resolve(raw)
        if (uri.scheme != "https" || uri.host != HOST || uri.userInfo != null || uri.port != -1 ||
            uri.rawQuery != null || uri.normalize() != uri || uri.rawPath.isNullOrEmpty() ||
            uri.path.split('/').any { it == ".." || it == "." } || uri.rawPath.contains("%2f",true) ||
            uri.rawPath.contains("%5c",true)) return null
        uri
    }.getOrNull()

    fun edition(raw: String, base: String? = null): String? {
        val uri = checked(raw,base) ?: return null
        if (uri.rawFragment != null) return null
        if (uri.path == "/reveil") return uri.toASCIIString()
        val date = Regex("^/reveil/(\\d{4}-\\d{2}-\\d{2})$").matchEntire(uri.path)?.groupValues?.get(1) ?: return null
        if (runCatching { LocalDate.parse(date) }.isFailure) return null
        return uri.toASCIIString()
    }

    fun dateOfEdition(raw: String): LocalDate? = edition(raw)?.let {
        runCatching { LocalDate.parse(URI(it).path.substringAfterLast('/')) }.getOrNull()
    }

    fun article(raw: String, base: String? = null): String? {
        val uri = checked(raw,base) ?: return null
        if (!uri.path.startsWith("/article/") || uri.path.length < 12 || uri.rawFragment != null) return null
        return uri.toASCIIString()
    }

    /** The fragment must already be present in the supplied, verified page; no invented anchor. */
    fun anchor(raw: String, base: String): Pair<String,String>? {
        val uri = checked(raw,base) ?: return null
        val frag = uri.fragment?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,60}")) } ?: return null
        val editionUrl = edition(uri.toASCIIString().substringBefore('#')) ?: return null
        return editionUrl to frag
    }

    fun safeOpen(raw: String?): String? {
        if (raw == null) return null
        return article(raw) ?: edition(raw) ?: anchor(raw, REVEIL_URL)?.let { it.first + "#" + it.second }
    }

    /** Public photo source only: publisher-controlled HTTPS domain, explicit path,
     * no signed/authenticated URLs, data URIs, third-party hosts or tracking queries. */
    fun image(raw:String,base:String?=null):String? = runCatching {
        if(raw.isBlank()) return null
        val uri=if(base==null) URI(raw) else URI(base).resolve(raw)
        val host=uri.host ?: return null
        if(uri.scheme!="https" || (host!="courrierinternational.com" && !host.endsWith(".courrierinternational.com")) ||
            uri.userInfo!=null || uri.port != -1 || uri.rawFragment!=null || uri.normalize()!=uri ||
            uri.path.isNullOrBlank() || uri.path.split('/').any { it==".." || it=="." } ||
            uri.rawPath.contains("%2f",true) || uri.rawPath.contains("%5c",true)) return null
        if(uri.path.startsWith("/reveil") || uri.path.startsWith("/article/") || uri.path.contains("logo",true)||uri.path.contains("avatar",true)||uri.path.contains("placeholder",true)) return null
        val allowed=setOf("w","h","width","height","format","quality","q","fit","crop","auto","resize","dpr")
        if(uri.rawQuery!=null && (uri.rawQuery.length>400 || uri.rawQuery.split("&").any { q ->
                q.substringBefore("=").lowercase(Locale.ROOT) !in allowed
            })) return null
        uri.toASCIIString().takeIf { it.length<=1200 }
    }.getOrNull()

    fun isDeepLink(url:String):Boolean = article(url)!=null || anchor(url,REVEIL_URL)!=null

    /** An undated anchor can point to a different article tomorrow; never reuse it on a stale title. */
    fun target(row: ReveilHeadline, date: LocalDate, today: LocalDate): String {
        val url = safeOpen(row.url) ?: REVEIL_URL
        if (date != today && url.startsWith(REVEIL_URL + "#")) return REVEIL_URL
        return url
    }
}

internal fun parisDate(now: Instant = Instant.now()): LocalDate = now.atZone(PARIS).toLocalDate()

internal fun formatEditionDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("d MMMM uuuu",Locale.FRENCH))

/** No general scraping: only an edition header, linked sommaire titles and the matching H3 titles.
 * The HTML structure can change. If it does, fail closed instead of guessing at headlines or dates. */
internal object ReveilParser {
    private fun normalize(s: String) = s.replace('\u00a0',' ').replace('\u202f',' ').replace(Regex("\\s+")," ").trim()
    private fun key(s: String) = normalize(s).lowercase(Locale.ROOT).replace('’','\'')
    private fun noAccent(s: String) = Normalizer.normalize(key(s),Normalizer.Form.NFD).replace(Regex("\\p{M}+"),"")
    private val months = listOf("janvier","fevrier","mars","avril","mai","juin","juillet","aout","septembre","octobre","novembre","decembre")
    private val datePattern = Regex("^(1er|\\d{1,2})\\s+([a-z]+)(?:\\s+(\\d{4}))?$")
    private val choicePattern = Regex("\\s*[-–—]?\\s*choisir une edition precedente$")
    private fun hidden(e:Element) = e.tagName() in setOf("script","style","template","noscript") ||
        e.hasAttr("hidden") || e.attr("aria-hidden").equals("true",true) ||
        e.attr("style").replace(Regex("\\s+"),"").lowercase(Locale.ROOT).let { "display:none" in it || "visibility:hidden" in it }
    private fun visible(e:Element) = !hidden(e) && e.parents().none(::hidden)
    private fun text(e:Element):String {
        val copy=e.clone()
        copy.getAllElements().filter { it !== copy && hidden(it) }.forEach { it.remove() }
        return normalize(copy.text())
    }
    private fun parseDate(raw:String,today:LocalDate):LocalDate? {
        val clean=noAccent(raw).replace(choicePattern,"").trim()
        val m=datePattern.matchEntire(clean) ?: return null
        val day=m.groupValues[1].removeSuffix("er").toIntOrNull() ?: return null
        val month=months.indexOf(m.groupValues[2])+1
        if (month==0) return null
        val year=m.groupValues[3].toIntOrNull()
        if (year!=null) return runCatching { LocalDate.of(year,month,day) }.getOrNull()?.takeIf { !it.isAfter(today) }
        // A header without a year refers at most to a recent edition, not a random year.
        return listOf(today.year,today.year-1).mapNotNull { y -> runCatching { LocalDate.of(y,month,day) }.getOrNull() }
            .filter { !it.isAfter(today) && !it.isBefore(today.minusDays(14)) }.maxOrNull()
    }
    private fun pageLink(doc:Document, effective:String):String? {
        val canon = doc.select("link[rel=canonical][href]").mapNotNull { ReveilLinks.edition(it.attr("href"),effective) }.distinct()
        if (canon.size>1) return null
        val requestedDate=ReveilLinks.dateOfEdition(effective)
        val canonicalDate=canon.firstOrNull()?.let(ReveilLinks::dateOfEdition)
        if (requestedDate!=null && canonicalDate!=null && requestedDate!=canonicalDate) return null
        // Prefer a real dated URL over an undated route, not a fabricated edition URL.
        return if (canonicalDate!=null) canon.first() else effective
    }


    /** Select the unique lead photo before this exact H3, never an illustration from the body
     * or another story. A publisher-labelled photo button may wrap the image instead of a figure. */
    private fun associatedImage(h:Element,section:Element?,base:String):String? {
        val images=mutableListOf<Element>()
        fun editorialPhoto(img:Element):Boolean {
            if(!visible(img) || img.parents().any { it.tagName()=="aside" }) return false
            val alt=img.attr("alt")
            if(alt.contains("logo",true)) return false
            if(img.parents().any { it.tagName() in setOf("figure","picture") }) return alt.isNotBlank()
            // Visible lead image exposed by the site's "Photo - Agrandir l’image" control.
            // Require explicit accessible labelling; arbitrary buttons/icons don't qualify.
            val labelled=img.parents().firstOrNull { it.tagName()=="button" || it.attr("role")=="button" }
            val labels=listOf(alt,img.attr("aria-label"),labelled?.attr("aria-label").orEmpty(),labelled?.attr("title").orEmpty())
            return labelled!=null && labels.any { noAccent(it).replace(Regex("[–—]"),"-") == "photo - agrandir l'image" }
        }
        if(section!=null) {
            // Document order is intentional: photos/embeds after the title are body content.
            images += section.getAllElements().takeWhile { it!==h }.filter { it.tagName()=="img" && editorialPhoto(it) }
        } else {
            // Outside an article wrapper, only an immediately preceding figure is safe.
            h.previousElementSibling()?.takeIf { it.tagName() in setOf("figure","picture") && visible(it) }
                ?.select("img")?.filter(::editorialPhoto)?.let(images::addAll)
        }
        val candidates=images.distinct()
        if(candidates.size!=1) return null
        val img=candidates.single()
        val srcsets=(listOf(img.attr("srcset"))+img.parents().firstOrNull { it.tagName()=="picture" }
            ?.select("source[srcset]")?.map { it.attr("srcset") }.orEmpty())
        val variants=srcsets.flatMap { it.split(',') }.mapNotNull { item ->
            val parts=item.trim().split(Regex("\\s+"))
            val width=parts.getOrNull(1)?.removeSuffix("w")?.toIntOrNull() ?: return@mapNotNull null
            val url=parts.firstOrNull()?.let { ReveilLinks.image(it,base) } ?: return@mapNotNull null
            if(width !in 64..480) null else width to url
        }.sortedBy { it.first }
        return variants.firstOrNull { it.first>=96 }?.second ?: variants.firstOrNull()?.second ?:
            ReveilLinks.image(img.attr("src"),base)
    }

    fun parse(html:String, effectiveUrl:String=REVEIL_URL, today:LocalDate):ReveilEdition? {
        val effective=ReveilLinks.edition(effectiveUrl) ?: return null
        if (html.length > 3_200_000) return null
        val doc=Jsoup.parse(html,effective)
        val h1s=doc.select("h1").filter(::visible)
        if (h1s.size!=1) return null
        val h1=h1s.single()
        val header=noAccent(text(h1))
        if (header!="reveil courrier" && !header.startsWith("reveil courrier du ")) return null
        val elements=doc.body().getAllElements().dropWhile { it !== h1 }
        val visibleHeadings=elements.filter { it.tagName()=="h3" && visible(it) }
        if (visibleHeadings.isEmpty()) return null
        val top=elements.takeWhile { it !== visibleHeadings.first() }.filter(::visible)
        // The visible title and top-date control are the only places to infer date;
        // never infer from article dates, which can predate the edition.
        val dates=mutableListOf<LocalDate>()
        if (header.startsWith("reveil courrier du ")) {
            dates += parseDate(header.removePrefix("reveil courrier du "),today) ?: return null
        }
        top.filter { it.tagName() in setOf("button","a","time","span","p","div") }.forEach { e ->
            val own=normalize(e.ownText())
            val compact=if (e.tagName() in setOf("button","a","time")) text(e) else own
            if (noAccent(compact).contains("choisir une edition precedente")) {
                parseDate(compact,today)?.let(dates::add)
            }
        }
        val page=pageLink(doc,effective) ?: return null
        ReveilLinks.dateOfEdition(page)?.let(dates::add)
        val date=dates.distinct().singleOrNull() ?: return null
        if (date.isAfter(today)) return null
        val headings=visibleHeadings.mapNotNull { h -> text(h).takeIf { it.length in 12..350 }?.let { it to h } }
        if (headings.isEmpty()) return null
        val headingKeys=headings.map { key(it.first) }
        val topLinks=top.filter { it.tagName()=="a" && it.hasAttr("href") }.mapNotNull { a ->
            text(a).takeIf { it.length in 12..350 }?.let { it to a }
        }
        // A visible, title-sized editorial link that points to an article or edition
        // anchor cannot silently disappear from the list when its corresponding heading
        // is missing/hidden. Only the exact sommaire is acceptable, not a partial list.
        if (topLinks.any { (title,a) ->
                key(title) !in headingKeys && (ReveilLinks.article(a.attr("href"),effective)!=null ||
                    ReveilLinks.anchor(a.attr("href"),effective)!=null)
            }) return null
        val nav=topLinks.filter { (title,_) -> key(title) in headingKeys }
        // Mobile/desktop duplicate links are harmless, but require one coherent ordered
        // selection of unique titles also present in the same edition's visible H3 headings.
        val ordered=nav.distinctBy { key(it.first) }
        if (ordered.size !in 3..REVEIL_MAX_ITEMS) return null
        val matches=ordered.map { key(it.first) }
        if (headingKeys.filter { it in matches } != matches) return null
        if (headingKeys.first() != matches.first()) return null
        val rows=ordered.map { (title,anchor) ->
            val h=headings.first { key(it.first)==key(title) }.second
            // The nearest article/section container must identify this single sommaire heading.
            // Never choose a link or image out of a different story, promo or related article.
            // Prefer the actual same-edition sommaire anchor's enclosing story (article-N).
            // This identifies a div wrapper even when its lead photo is a button preceding
            // the nested heading rather than a conventional figure.
            val anchoredSection=ReveilLinks.anchor(anchor.attr("href"),effective)?.let { (url,id) ->
                val candidate=doc.getElementById(id)
                if(id.matches(Regex("article-[1-9][0-9]*")) &&
                    (url==effective || url==page || ReveilLinks.dateOfEdition(url)==date) &&
                    candidate!=null && visible(candidate) && h.parents().any { it===candidate } &&
                    candidate.select("h3").filter(::visible).let { it.size==1 && it.single()===h }) candidate else null
            }
            val section=anchoredSection ?: h.parents().firstOrNull { candidate ->
                candidate.tagName() in setOf("article","section","div") &&
                    candidate.select("h3").filter(::visible).let { hs -> hs.size==1 && hs.single()===h } &&
                    (candidate.tagName() in setOf("article","section") ||
                        candidate.select("figure img, picture img").any(::visible))
            }
            val hLinks=h.select("a[href]").filter(::visible)
            val exactLinks=section?.select("a[href]")?.filter { a ->
                visible(a) && listOf(text(a),a.attr("aria-label"),a.attr("title")).any { t -> key(t)==key(title) }
            }.orEmpty()
            val direct=(listOf(anchor)+hLinks+exactLinks).firstNotNullOfOrNull { ReveilLinks.article(it.attr("href"),effective) }
            val fragment=(listOf(anchor)+hLinks+exactLinks).firstNotNullOfOrNull { link ->
                ReveilLinks.anchor(link.attr("href"),effective)?.let { (url,id) ->
                    val target=doc.getElementById(id)
                    // An explicit numeric/slug target may be a heading, enclosing section,
                    // or the immediately preceding anchor marker in that same story.
                    val belongs=target!=null && visible(target) && (target===h ||
                        h.parents().any { it===target && it.select("h3").filter(::visible).size==1 } ||
                        target.nextElementSibling()===h ||
                        (section!=null && (target===section || target.nextElementSibling()===section)))
                    val editionMatches=url==effective || url==page || ReveilLinks.dateOfEdition(url)==date
                    if(!belongs || !editionMatches) null else {
                        val anchoredPage=if(ReveilLinks.dateOfEdition(url)==date) url else page
                        anchoredPage + "#" + id
                    }
                }
            }
            ReveilHeadline(title,direct ?: fragment ?: page,associatedImage(h,section,effective))
        }
        val duplicatePhotos=rows.mapNotNull { it.imageUrl }.groupingBy { it }.eachCount().filterValues { it>1 }.keys
        return ReveilEdition(date,page,rows.map { if(it.imageUrl in duplicatePhotos) it.copy(imageUrl=null) else it })
    }
}
