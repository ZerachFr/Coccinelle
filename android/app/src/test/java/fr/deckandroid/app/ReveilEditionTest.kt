package fr.deckandroid.app

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ReveilEditionTest {
    private val today=LocalDate.of(2026,12,29)
    private val titles=listOf("Sciences. Un jardin imaginaire ouvre ses portes",
        "Culture. Des cartes dessinées pour un musée fictif",
        "Société. Un village invente une bibliothèque mobile",
        "Écologie. Un atelier fictif mesure les éclaircies",
        "Architecture. Un nouveau pavillon pédagogique",
        "Cuisine. Les légumes d'un festival imaginaire")
    private fun fixture(h1:String="Réveil Courrier du 29 décembre 2026",canonical:String="/reveil/2026-12-29",
                        dateControl:String="29 décembre - choisir une édition précédente"):String {
        // Invented titles, URLs and body. Never use live/publisher article content in tests.
        val anchors=titles.mapIndexed { i,title ->
            val href=if(i==2) "/article/une-source-inventee" else "#"+(i+1)
            "<a href=\"$href\">$title</a>"
        }.joinToString("")
        val sections=titles.mapIndexed { i,title -> "<section id=\""+(i+1)+"\"><h3>"+title+"</h3><p>Texte fictif à ne jamais extraire.</p></section>" }.joinToString("")
        return "<html><head><link rel=\"canonical\" href=\"$canonical\"></head><body><main><h1>$h1</h1><button>$dateControl</button><nav>$anchors</nav><nav>$anchors</nav>$sections</main></body></html>"
    }
    @Test fun exactOrderedSommaireOnlyAndExplicitVerifiedLinks() {
        val edition=ReveilParser.parse(fixture(),REVEIL_URL,today)!!
        assertEquals(today,edition.date)
        assertEquals(REVEIL_URL+"/2026-12-29",edition.pageUrl)
        assertEquals(titles,edition.headlines.map { it.title })
        assertEquals(edition.pageUrl+"#1",edition.headlines[0].url)
        assertEquals("https://www.courrierinternational.com/article/une-source-inventee",edition.headlines[2].url)
        assertFalse(edition.headlines.any { "Texte fictif" in it.title })
        assertEquals(6,edition.headlines.size)
    }
    @Test fun exactPublicArticleAndAnchorFromTitleSectionNotRelatedLinks() {
        val page=fixture().replace("<section id=\"1\"><h3>"+titles[0]+"</h3>",
            "<section><a id=\"1\"></a><h3>"+titles[0]+"</h3><a href=\"/article/related-fictitious\">Autre publication liée</a><a href=\"/article/original-fictitious\" aria-label=\""+titles[0]+"\">Voir la source</a>")
        val edition=ReveilParser.parse(page,REVEIL_URL,today)!!
        assertEquals("https://www.courrierinternational.com/article/original-fictitious",edition.headlines[0].url)
        val marker=fixture().replace("<section id=\"1\"><h3>","<section><a id=\"1\"></a><h3>")
        assertEquals(REVEIL_URL+"/2026-12-29#1",ReveilParser.parse(marker,REVEIL_URL,today)?.headlines?.first()?.url)
    }
    @Test fun onlyUniquePublicAssociatedEditorialPhotoAndSmallProvidedRendition() {
        val imageBase="https://images.courrierinternational.com/"
        val html=fixture().replace("<section id=\"1\"><h3>",
            "<section id=\"1\"><figure><picture><source srcset=\""+imageBase+"photo-wide.jpg 800w, "+imageBase+"photo-small.jpg 160w\"><img alt=\"Photo fictive du jardin\" src=\""+imageBase+"photo.jpg\"></picture></figure><h3>")
            .replace("<section id=\"2\"><h3>","<section id=\"2\"><figure><img alt=\"Photo non autorisée\" src=\"https://elsewhere.invalid/tracker.jpg\"></figure><h3>")
            .replace("<section id=\"4\"><h3>","<section id=\"4\"><figure hidden><img alt=\"Photo cachée\" src=\""+imageBase+"hidden.jpg\"></figure><h3>")
            .replace("<section id=\"5\"><h3>","<section id=\"5\"><figure><img alt=\"Photo A\" src=\""+imageBase+"one.jpg\"></figure><figure><img alt=\"Photo B\" src=\""+imageBase+"two.jpg\"></figure><h3>")
        val edition=ReveilParser.parse(html,REVEIL_URL,today)!!
        assertEquals(imageBase+"photo-small.jpg",edition.headlines[0].imageUrl)
        assertNull(edition.headlines[1].imageUrl)
        assertNull(edition.headlines[2].imageUrl)
        assertNull(edition.headlines[3].imageUrl)
        assertNull(edition.headlines[4].imageUrl)
        assertNull(ReveilLinks.image("https://images.courrierinternational.com.example.invalid/photo.jpg"))
        assertNull(ReveilLinks.image(imageBase+"photo.jpg?token=secret"))
        assertNull(ReveilLinks.image(imageBase+"logo.jpg"))
        assertNull(ReveilLinks.image("data:image/png;base64,abc"))
        assertNull(ReveilLinks.image("",REVEIL_URL))
        val shared=html.replace("<section id=\"3\"><h3>","<section id=\"3\"><figure><img alt=\"Même photo fictive\" src=\""+imageBase+"photo-small.jpg\"></figure><h3>")
        val rows=ReveilParser.parse(shared,REVEIL_URL,today)!!.headlines
        assertNull(rows[0].imageUrl);assertNull(rows[2].imageUrl)
        var requests=0
        assertNull(ReveilThumbnail.fetch("https://elsewhere.invalid/image.jpg"){requests++;ReveilThumbnail.Reply(200,"image/jpeg",byteArrayOf())}.tiny)
        assertEquals(0,requests)
        assertTrue(ReveilThumbnail.fetch(imageBase+"photo.jpg"){ReveilThumbnail.Reply(429,null,null,"120")}.limited)
    }
    @Test fun uniqueLeadBeforeHeadingFromVerifiedSommaireAnchor() {
        val domain="https://images.courrierinternational.com/"
        // Synthetic adaptation of publicly visible structure: numbered story containers,
        // a labelled photo button before H3, and an unrelated illustration after it.
        val html=(1..6).fold(fixture()) { doc,i ->
            doc.replace("href=\"#$i\"","href=\"#article-$i\"")
                .replace("<section id=\"$i\">","<div id=\"article-$i\">")
                .replace(titles[i-1]+"</h3><p>Texte fictif à ne jamais extraire.</p></section>",
                    titles[i-1]+"</h3><p>Texte fictif à ne jamais extraire.</p></div>")
        }
        fun lead(i:Int,markup:String)=html.replace("<div id=\"article-$i\"><h3>",
            "<div id=\"article-$i\">$markup<div><h3>")
            .replace(titles[i-1]+"</h3><p>",titles[i-1]+"</h3></div><p>")
        val publicLead="<div><button aria-label=\"Photo - Agrandir l’image\"><img alt=\"\" src=\""+domain+"lead.jpg\"></button><span>Crédit fictif</span></div>"
        val withBody=lead(1,publicLead).replace(titles[0]+"</h3></div><p>",
            titles[0]+"</h3></div><figure><img alt=\"image secondaire\" src=\""+domain+"body.jpg\"></figure><p>")
        val parsed=ReveilParser.parse(withBody,REVEIL_URL,today)!!
        assertEquals(parsed.pageUrl+"#article-1",parsed.headlines.first().url)
        assertEquals(domain+"lead.jpg",parsed.headlines.first().imageUrl)
        assertNull(ReveilParser.parse(lead(1,publicLead+publicLead.replace("lead.jpg","second.jpg")),REVEIL_URL,today)!!.headlines.first().imageUrl)
        assertNull(ReveilParser.parse(lead(1,publicLead.replace("Photo - Agrandir l’image","Ouvrir autre élément")),REVEIL_URL,today)!!.headlines.first().imageUrl)
        assertNull(ReveilParser.parse(lead(1,publicLead.replace(domain,"https://outside.invalid/")),REVEIL_URL,today)!!.headlines.first().imageUrl)
        assertNull(ReveilParser.parse(lead(1,publicLead.replace("lead.jpg","lead.jpg?token=private")),REVEIL_URL,today)!!.headlines.first().imageUrl)
        assertNull(ReveilParser.parse(lead(1,publicLead.replace("<div>","<div hidden>")),REVEIL_URL,today)!!.headlines.first().imageUrl)
        assertNull(ReveilParser.parse(html.replace(titles[0]+"</h3>",titles[0]+"</h3>"+publicLead),REVEIL_URL,today)!!.headlines.first().imageUrl)
        // The title and consulted state from the old v123 cache survive a fresh parse.
        val previous=ReveilParser.parse(html,REVEIL_URL,today)!!
        val key=previous.headlines.first().key(today)
        val refreshed=ReveilSchedulePolicy.apply(ReveilStored(edition=previous,consulted=setOf(key)),ReveilOutcome(parsed,ReveilStatus.OK))
        assertEquals(domain+"lead.jpg",refreshed.edition!!.headlines.first().imageUrl)
        assertEquals(setOf(key),refreshed.consulted)
    }

    @Test fun consultedStateStaysOnlyForIdenticalTitleAndEdition() {
        val old=ReveilParser.parse(fixture(),REVEIL_URL,today)!!
        val key=old.headlines.first().key(old.date)
        val cached=ReveilStored(edition=old,consulted=setOf(key))
        assertEquals(setOf(key),ReveilSchedulePolicy.apply(cached,ReveilOutcome(old,ReveilStatus.OK)).consulted)
        assertTrue(ReveilSchedulePolicy.apply(cached,ReveilOutcome(old.copy(date=today.plusDays(1)),ReveilStatus.OK)).consulted.isEmpty())
        val changed=old.copy(headlines=listOf(old.headlines.first().copy(title="Titre fictif modifié pour une autre nouvelle"))+old.headlines.drop(1))
        assertTrue(ReveilSchedulePolicy.apply(cached,ReveilOutcome(changed,ReveilStatus.OK)).consulted.isEmpty())
    }

    @Test fun noInventedAnchorsOrOtherHost() {
        val page=fixture().replace("href=\"#1\"","href=\"https://example.invalid/article/x\"").replace("id=\"2\"","id=\"autre\"")
        val edition=ReveilParser.parse(page,REVEIL_URL,today)!!
        assertEquals(edition.pageUrl,edition.headlines[0].url)
        assertEquals(edition.pageUrl,edition.headlines[1].url)
        assertNull(ReveilLinks.safeOpen("https://www.courrierinternational.com.example.invalid/reveil"))
        assertNull(ReveilLinks.safeOpen("http://www.courrierinternational.com/reveil"))
        assertNull(ReveilLinks.safeOpen("https://www.courrierinternational.com@elsewhere.invalid/reveil"))
        assertNull(ReveilLinks.safeOpen(REVEIL_URL+"?auth=x"))
        assertNull(ReveilLinks.safeOpen("javascript:alert(1)"))
        assertNull(ReveilLinks.safeOpen("https://www.courrierinternational.com/article/../login"))
        assertNull(ReveilLinks.safeOpen("https://www.courrierinternational.com/abonnement"))
        assertEquals(REVEIL_URL,ReveilLinks.target(ReveilHeadline("Titre fictif",REVEIL_URL+"#3"),today,today.plusDays(1)))
    }
    @Test fun datesFromHeaderOrCanonicalNotFromArticleAndCrossYear() {
        val generic=fixture(h1="Réveil Courrier",canonical="/reveil",dateControl="31 décembre - choisir une édition précédente")
        assertEquals(LocalDate.of(2026,12,31),ReveilParser.parse(generic,REVEIL_URL,LocalDate.of(2027,1,1))?.date)
        assertNull(ReveilParser.parse(generic,REVEIL_URL,LocalDate.of(2027,3,1)))
        assertNull(ReveilParser.parse(fixture(canonical="/reveil/2026-12-28"),REVEIL_URL,today))
        assertNull(ReveilParser.parse(fixture(h1="Réveil Courrier du 30 décembre 2026"),REVEIL_URL,today))
        val noDate=fixture(h1="Réveil Courrier",canonical="/reveil",dateControl="Choisir une édition précédente")
        assertNull(ReveilParser.parse(noDate,REVEIL_URL,today))
    }
    @Test fun failClosedOnUnknownStructureOrChallengeOrUnconfirmedTitles() {
        assertNull(ReveilParser.parse("<h1>Vérifiez votre navigateur</h1>",REVEIL_URL,today))
        assertNull(ReveilParser.parse(fixture().replace("<h1>Réveil Courrier du 29 décembre 2026</h1>","<h1>Les informations du jour</h1>"),REVEIL_URL,today))
        assertNull(ReveilParser.parse(fixture().replace("<h3>","<h2>").replace("</h3>","</h2>"),REVEIL_URL,today))
        assertNull(ReveilParser.parse(fixture().replace("<nav>","<nav hidden>"),REVEIL_URL,today))
        assertNull(ReveilParser.parse(fixture().replace("<section id=\"1\">","<section hidden id=\"1\">"),REVEIL_URL,today))
    }
    @Test fun fetchBlocksOrRedirectsWithoutGoingToOtherHosts() {
        val now=Instant.parse("2026-12-29T06:00:00Z")
        var requests=0
        val blocked=ReveilFetch.fetch(now,{ requests++;ReveilReply(403) },{})
        assertEquals(1,requests)
        assertEquals(ReveilStatus.LIMITED,blocked.status)
        assertTrue(blocked.blockedUntil>now.toEpochMilli())
        requests=0
        val external=ReveilFetch.fetch(now,{ requests++;ReveilReply(302,location="https://unrelated.invalid/reveil") },{})
        assertEquals(1,requests);assertNull(external.edition)
        requests=0
        var waits=0
        val redirected=ReveilFetch.fetch(now,{ url ->
            requests++
            if(url==REVEIL_URL) ReveilReply(302,location="/reveil/2026-12-29")
            else ReveilReply(200,fixture())
        },{waits++})
        assertEquals(2,requests);assertEquals(1,waits);assertEquals(today,redirected.edition?.date)
        val rateLimit=ReveilFetch.fetch(now,{ReveilReply(429,retryAfter="172800")},{})
        assertEquals(now.plusSeconds(172800).toEpochMilli(),rateLimit.blockedUntil)
    }
    @Test fun onceDailyParisCooldownAndPreserveLastKnownOnFailure() {
        val before=Instant.parse("2026-12-29T04:59:00Z") // 05:59 Paris
        val after=Instant.parse("2026-12-29T05:10:00Z") // 06:10 Paris
        val blank=ReveilStored()
        assertFalse(ReveilSchedulePolicy.eligible(blank,before,false))
        assertTrue(ReveilSchedulePolicy.eligible(blank,before,true))
        val claim=ReveilSchedulePolicy.claim(blank,after,false)!!
        assertFalse(ReveilSchedulePolicy.eligible(claim,after.plusSeconds(60),true))
        assertFalse(ReveilSchedulePolicy.eligible(claim,after.plusSeconds(1200),false))
        assertTrue(ReveilSchedulePolicy.eligible(claim,after.plusSeconds(600),true))
        assertTrue(ReveilSchedulePolicy.eligible(claim,after.plusSeconds(86400),false))
        val previous=ReveilParser.parse(fixture(),REVEIL_URL,today)!!
        val cached=claim.copy(edition=previous)
        val failed=ReveilSchedulePolicy.apply(cached,ReveilOutcome(null,ReveilStatus.UNCONFIRMED))
        assertEquals(previous,failed.edition)
        val older=ReveilSchedulePolicy.apply(cached,ReveilOutcome(previous.copy(date=today.minusDays(1)),ReveilStatus.OK))
        assertEquals(previous,older.edition)
        assertEquals(ReveilStatus.UNCONFIRMED,older.status)
    }
}
