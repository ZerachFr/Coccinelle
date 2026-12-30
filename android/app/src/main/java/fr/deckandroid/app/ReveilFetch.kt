package fr.deckandroid.app

import org.jsoup.Jsoup
import java.net.CookieManager
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal enum class ReveilStatus { EMPTY, CHECKING, OK, UNCONFIRMED, UNAVAILABLE, LIMITED }
internal data class ReveilReply(
    val status: Int,
    val html: String? = null,
    val location: String? = null,
    val retryAfter: String? = null
)
internal data class ReveilOutcome(val edition: ReveilEdition?, val status: ReveilStatus, val blockedUntil: Long = 0L)

/** One fixed public endpoint and at most one same-origin edition redirect. No AI, proxy,
 * external article fetch, auth, stored cookies, HTML logging or access-control workaround. */
internal object ReveilFetch {
    private const val AGENT = "Coccinelle/0.3 (personal Android home-screen widget; public headlines only)"

    private fun request(url: String): ReveilReply {
        // Fresh isolated memory-only cookie store on every request, including redirects.
        // Never load browser cookies or transmit credentials. Do not follow redirects automatically.
        val response = Jsoup.connect(url)
            .userAgent(AGENT)
            .header("Accept","text/html,application/xhtml+xml")
            .cookieStore(CookieManager().cookieStore)
            .timeout(15_000)
            .maxBodySize(3_000_000)
            .ignoreHttpErrors(true)
            .ignoreContentType(true)
            .followRedirects(false)
            .execute()
        val type = response.contentType()?.lowercase(java.util.Locale.ROOT).orEmpty()
        val html = if (response.statusCode()==200 && (type.startsWith("text/html") || type.startsWith("application/xhtml+xml")))
            response.body() else null
        return ReveilReply(response.statusCode(),html,response.header("Location"),response.header("Retry-After"))
    }

    private fun tomorrow6(now:Instant):Long = now.atZone(PARIS).toLocalDate().plusDays(1)
        .atTime(6,0).atZone(PARIS).toInstant().toEpochMilli()

    internal fun retryDeadline(value:String?, now:Instant):Long {
        if (value==null) return 0
        val parsed=runCatching {
            val secs=value.trim().toLongOrNull()
            if (secs!=null && secs>=0) now.plusSeconds(secs).toEpochMilli()
            else ZonedDateTime.parse(value,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: return 0
        return parsed.coerceAtLeast(now.toEpochMilli())
    }

    internal fun fetch(
        now: Instant,
        get:(String)->ReveilReply = ::request,
        waitForRedirect:()->Unit = { Thread.sleep(10_000) }
    ):ReveilOutcome {
        var url=REVEIL_URL
        for (hop in 0..1) {
            val reply = runCatching { get(url) }.getOrElse { return ReveilOutcome(null,ReveilStatus.UNAVAILABLE) }
            if (reply.status in setOf(301,302,303,307,308)) {
                if (hop!=0) return ReveilOutcome(null,ReveilStatus.UNAVAILABLE)
                val safe=reply.location?.let { ReveilLinks.edition(it,url) }
                if(safe==null || safe==url) return ReveilOutcome(null,ReveilStatus.UNAVAILABLE)
                // Respect the publisher's documented minimum interval even across a redirect.
                if (runCatching { waitForRedirect() }.isFailure) return ReveilOutcome(null,ReveilStatus.UNAVAILABLE)
                url=safe
                continue
            }
            if (reply.status in setOf(401,403,429,451)) {
                return ReveilOutcome(null,ReveilStatus.LIMITED,maxOf(tomorrow6(now),retryDeadline(reply.retryAfter,now)))
            }
            if (reply.status!=200 || reply.html==null) {
                val deadline=retryDeadline(reply.retryAfter,now)
                return ReveilOutcome(null,ReveilStatus.UNAVAILABLE,deadline)
            }
            val edition=runCatching { ReveilParser.parse(reply.html,url,parisDate(now)) }.getOrNull()
            return if (edition==null) ReveilOutcome(null,ReveilStatus.UNCONFIRMED) else ReveilOutcome(edition,ReveilStatus.OK)
        }
        return ReveilOutcome(null,ReveilStatus.UNAVAILABLE)
    }
}

internal data class ReveilStored(
    val edition: ReveilEdition? = null,
    val lastAttempt: Long = 0L,
    val lastDaily: String? = null,
    val blockedUntil: Long = 0L,
    val status: ReveilStatus = ReveilStatus.EMPTY,
    val consulted: Set<String> = emptySet()
)

internal object ReveilSchedulePolicy {
    private const val MIN_REFRESH_MS=10*60*1000L
    fun eligible(state:ReveilStored,now:Instant,manual:Boolean):Boolean {
        val ms=now.toEpochMilli()
        if (ms<state.blockedUntil) return false
        if (state.lastAttempt>0 && (ms<state.lastAttempt || ms-state.lastAttempt<MIN_REFRESH_MS)) return false
        val local=now.atZone(PARIS)
        if (!manual && (local.toLocalTime()<LocalTime.of(6,0) || state.lastDaily==local.toLocalDate().toString())) return false
        return true
    }
    fun claim(state:ReveilStored,now:Instant,manual:Boolean):ReveilStored? {
        if(!eligible(state,now,manual)) return null
        val local=now.atZone(PARIS)
        return state.copy(lastAttempt=now.toEpochMilli(),
            lastDaily=if(local.toLocalTime()>=LocalTime.of(6,0)) local.toLocalDate().toString() else state.lastDaily,
            status=ReveilStatus.CHECKING)
    }
    fun apply(state:ReveilStored,outcome:ReveilOutcome):ReveilStored {
        // Never replace a newer edition by an older one after a successful network response.
        val valid=outcome.edition?.takeIf { old -> state.edition==null || !old.date.isBefore(state.edition.date) }
        val current=valid ?: state.edition
        val keys=current?.headlines?.map { it.key(current.date) }?.toSet().orEmpty()
        return state.copy(edition=current,status=if(outcome.edition!=null && valid==null) ReveilStatus.UNCONFIRMED else outcome.status,
            blockedUntil=maxOf(state.blockedUntil,outcome.blockedUntil), consulted=state.consulted.intersect(keys))
    }
    fun initialDelay(now:Instant):Long {
        val local=now.atZone(PARIS)
        val morning=local.toLocalDate().atTime(6,0).atZone(PARIS).toInstant()
        return Duration.between(now,morning).toMillis().coerceAtLeast(0)
    }
}
