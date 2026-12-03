package com.scrollguard.nearby

import com.scrollguard.parental.PolicyApplier
import com.scrollguard.parental.PolicySnapshot
import org.json.JSONArray
import org.json.JSONObject

/** Child → parent usage summary: restricted apps only, aggregated per day (no per-second data). */
data class UsageReport(
    val day: Long,
    val consumedSeconds: Map<String, Long>,
    /** Finished days only, bounded by UsageHistory.RETENTION_DAYS. */
    val history: Map<Long, Map<String, Long>>,
    val protectionHealthy: Boolean,
    val sentAtWallMs: Long
)

/** Child app list for the parent's picker: names + icon fingerprints; icon bytes sent separately. */
data class CatalogEntry(val packageName: String, val label: String, val iconFp: String?)

data class TimeRequest(val id: String, val packageName: String, val minutes: Int, val createdAtWallMs: Long)
data class TimeDecision(val id: String, val approved: Boolean, val minutes: Int)

/** JSON wire format for nearby messages (every message travels inside an authenticated session). */
object NearbyProtocol {
    private const val MAX_APPS = 500
    private const val MAX_REQUESTS = 50

    fun toJson(v: Any?): Any = when (v) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().also { o -> v.forEach { (k, x) -> o.put(k.toString(), toJson(x)) } }
        is List<*> -> JSONArray().also { a -> v.forEach { a.put(toJson(it)) } }
        is Boolean, is String -> v
        is Int, is Long -> (v as Number).toLong()
        is Number -> v.toDouble()
        else -> v.toString()
    }

    fun fromJson(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> v.keys().asSequence().associateWith { fromJson(v.get(it)) }
        is JSONArray -> (0 until v.length()).map { fromJson(v.get(it)) }
        is Int -> v.toLong()
        else -> v
    }

    const val MAX_ICONS_PER_EXCHANGE = 60

    fun policy(p: PolicySnapshot, knownIconFps: Set<String> = emptySet()): JSONObject = JSONObject()
        .put("t", "policy").put("familyId", p.familyId).put("version", p.configVersion)
        .put("enabled", p.globalEnabled).put("apps", toJson(p.apps))
        .put("knownIconFps", JSONArray(knownIconFps.take(2000)))

    fun knownIconFps(o: JSONObject): Set<String> =
        o.optJSONArray("knownIconFps")?.let { a -> (0 until minOf(a.length(), 2000)).map { a.getString(it) }.toSet() } ?: emptySet()

    @Suppress("UNCHECKED_CAST")
    fun parsePolicy(o: JSONObject): PolicySnapshot {
        val apps = fromJson(o.getJSONObject("apps")) as Map<String, Any?>
        require(apps.size <= MAX_APPS) { "too many apps" }
        return PolicySnapshot(
            familyId = o.getString("familyId"),
            globalEnabled = o.getBoolean("enabled"),
            configVersion = o.getLong("version"),
            parentBound = true,
            parentUid = null,
            apps = apps.mapValues { (_, v) -> (v as? Map<String, Any?>) ?: emptyMap() }
        )
    }

    fun state(
        outcome: PolicyApplier.Outcome, appliedVersion: Long, usage: UsageReport, requests: List<TimeRequest>,
        catalog: List<CatalogEntry> = emptyList(), icons: Map<String, ByteArray> = emptyMap()
    ): JSONObject =
        JSONObject().put("t", "state")
            .put("catalog", JSONArray().also { a ->
                catalog.take(MAX_APPS).forEach { a.put(JSONObject().put("pkg", it.packageName).put("label", it.label).put("fp", it.iconFp ?: JSONObject.NULL)) }
            })
            .put("icons", JSONObject().also { o ->
                icons.entries.take(MAX_ICONS_PER_EXCHANGE).forEach { (fp, b) ->
                    o.put(fp, android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP))
                }
            })
            .put("outcome", outcome::class.simpleName)
            .put("appliedVersion", appliedVersion)
            .put("usage", JSONObject()
                .put("day", usage.day)
                .put("consumed", toJson(usage.consumedSeconds))
                .put("history", toJson(usage.history.mapKeys { it.key.toString() }))
                .put("healthy", usage.protectionHealthy)
                .put("sentAt", usage.sentAtWallMs))
            .put("requests", JSONArray().also { a ->
                requests.take(MAX_REQUESTS).forEach {
                    a.put(JSONObject().put("id", it.id).put("pkg", it.packageName).put("minutes", it.minutes).put("at", it.createdAtWallMs))
                }
            })

    data class ChildState(
        val outcome: String, val appliedVersion: Long, val usage: UsageReport, val requests: List<TimeRequest>,
        val catalog: List<CatalogEntry> = emptyList(), val icons: Map<String, ByteArray> = emptyMap()
    )

    fun parseState(o: JSONObject): ChildState {
        val u = o.getJSONObject("usage")
        fun secs(x: JSONObject) = x.keys().asSequence().associateWith { x.getLong(it).coerceAtLeast(0) }
        val hist = u.getJSONObject("history")
        val history = hist.keys().asSequence().mapNotNull { k -> k.toLongOrNull()?.let { it to secs(hist.getJSONObject(k)) } }.toMap()
        val req = o.getJSONArray("requests")
        val requests = (0 until minOf(req.length(), MAX_REQUESTS)).map { i ->
            val r = req.getJSONObject(i)
            TimeRequest(r.getString("id"), r.getString("pkg"), r.getInt("minutes").coerceIn(1, 240), r.optLong("at"))
        }
        val cat = o.optJSONArray("catalog") ?: JSONArray()
        val catalog = (0 until minOf(cat.length(), MAX_APPS)).map { i ->
            val c = cat.getJSONObject(i)
            CatalogEntry(c.getString("pkg"), c.getString("label").take(200), if (c.isNull("fp")) null else c.getString("fp").take(64))
        }
        val ic = o.optJSONObject("icons") ?: JSONObject()
        val icons = ic.keys().asSequence().take(MAX_ICONS_PER_EXCHANGE).mapNotNull { fp ->
            runCatching { android.util.Base64.decode(ic.getString(fp), android.util.Base64.NO_WRAP) }.getOrNull()
                ?.takeIf { it.size <= com.scrollguard.icons.IconCodec.MAX_ENCODED_BYTES }?.let { fp.take(64) to it }
        }.toMap()
        return ChildState(o.getString("outcome"), o.getLong("appliedVersion"),
            UsageReport(u.getLong("day"), secs(u.getJSONObject("consumed")), history, u.getBoolean("healthy"), u.getLong("sentAt")),
            requests, catalog, icons)
    }

    fun decisions(ds: List<TimeDecision>): JSONObject = JSONObject().put("t", "decisions").put("items", JSONArray().also { a ->
        ds.forEach { a.put(JSONObject().put("id", it.id).put("approved", it.approved).put("minutes", it.minutes)) }
    })

    fun parseDecisions(o: JSONObject): List<TimeDecision> {
        val a = o.getJSONArray("items")
        return (0 until minOf(a.length(), MAX_REQUESTS)).map { i ->
            val d = a.getJSONObject(i); TimeDecision(d.getString("id"), d.getBoolean("approved"), d.getInt("minutes"))
        }
    }
}

/** Child-side effects of one exchange (implemented over Room / prefs on device, fakes in tests). */
interface ChildEndpoint {
    fun applyPolicy(p: PolicySnapshot): PolicyApplier.Outcome
    fun appliedVersion(): Long
    fun usage(): UsageReport
    fun pendingRequests(): List<TimeRequest>
    /** Must be idempotent per decision id. */
    fun onDecisions(ds: List<TimeDecision>)
    fun onUnpaired()
    /** App list for the parent's picker plus icons the parent does not have yet (bounded). */
    fun catalog(knownIconFps: Set<String>): Pair<List<CatalogEntry>, Map<String, ByteArray>> = emptyList<CatalogEntry>() to emptyMap()
}

/** Parent-side state for one nearby child (persistent store on device, fakes in tests). */
interface ParentEndpoint {
    /** null = parent has unpaired this child; the exchange delivers an unpair instead. */
    fun policy(): PolicySnapshot?
    fun onChildState(state: NearbyProtocol.ChildState, transport: TransportKind)
    /** Decisions to deliver now (new and not yet acknowledged ones). */
    fun decisionsToDeliver(): List<TimeDecision>
    fun onDecisionsAcknowledged(ids: List<String>)
    fun onUnpairDelivered()
    fun knownIconFps(): Set<String> = emptySet()
}

/**
 * One sync exchange per connection. Every step is idempotent so a dropped link and a retry —
 * over the same or a different transport — never applies anything twice:
 * policies are full snapshots gated by version, decisions are keyed by request id, usage is
 * per-day totals (replace, not add).
 */
object NearbyExchange {
    fun runParent(session: NearbySession, parent: ParentEndpoint): NearbyProtocol.ChildState? {
        val policy = parent.policy()
        if (policy == null) {
            session.send(JSONObject().put("t", "unpair"))
            val ack = session.receive()
            if (ack.optString("t") == "unpaired") parent.onUnpairDelivered()
            return null
        }
        session.send(NearbyProtocol.policy(policy, parent.knownIconFps()))
        val state = NearbyProtocol.parseState(session.receive().also { require(it.optString("t") == "state") { "expected state" } })
        parent.onChildState(state, session.kind)
        session.send(NearbyProtocol.decisions(parent.decisionsToDeliver()))
        val ack = session.receive()
        require(ack.optString("t") == "ack") { "expected ack" }
        val ids = ack.getJSONArray("ids").let { a -> (0 until a.length()).map { a.getString(it) } }
        parent.onDecisionsAcknowledged(ids)
        session.send(JSONObject().put("t", "bye"))
        return state
    }

    fun runChild(session: NearbySession, child: ChildEndpoint) {
        val first = session.receive()
        when (first.optString("t")) {
            "unpair" -> {
                child.onUnpaired()
                session.send(JSONObject().put("t", "unpaired"))
                return
            }
            "policy" -> Unit
            else -> throw SecurityException("unexpected message")
        }
        val outcome = child.applyPolicy(NearbyProtocol.parsePolicy(first))
        val (catalog, icons) = child.catalog(NearbyProtocol.knownIconFps(first))
        session.send(NearbyProtocol.state(outcome, child.appliedVersion(), child.usage(), child.pendingRequests(), catalog, icons))
        val decisions = NearbyProtocol.parseDecisions(session.receive().also { require(it.optString("t") == "decisions") })
        child.onDecisions(decisions)
        session.send(JSONObject().put("t", "ack").put("ids", JSONArray(decisions.map { it.id })))
        runCatching { session.receive() } // bye (or link closed)
    }
}
