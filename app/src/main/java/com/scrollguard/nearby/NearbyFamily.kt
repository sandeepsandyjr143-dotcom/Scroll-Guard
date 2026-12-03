package com.scrollguard.nearby

import android.content.Context
import android.os.Build
import android.util.Log
import com.scrollguard.ParentalControlState
import com.scrollguard.TimerState
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.parental.ParentalConfig
import com.scrollguard.icons.IconCodec
import com.scrollguard.parental.PolicyApplier
import com.scrollguard.parental.PolicySnapshot
import com.scrollguard.reporting.UsageHistoryStore
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.util.UUID

/* ═══════════════════════════════ CHILD ═══════════════════════════════ */

/**
 * Child side of Nearby Family Mode. No account and no Firebase: the pairing secret is created
 * here, shown once as a QR code, and wrapped by [SecretBox]. Enforcement always runs locally from
 * Room, so restrictions keep working with no link at all.
 */
object NearbyChild {
    private const val TAG = "NearbyChild"
    private const val PREFS = "mm_nearby_child"
    private var servers: List<Closeable> = emptyList()

    fun isPaired(context: Context) = prefs(context).getString("secret", null) != null

    /** Creates a pairing and returns the QR payload. Replaces any previous nearby pairing. */
    fun beginPairing(context: Context, childLabel: String = "${Build.MANUFACTURER} ${Build.MODEL}"): PairingPayload {
        val secret = NearbyCrypto.newSecret()
        val familyId = "nf-" + UUID.randomUUID().toString().replace("-", "").take(20)
        prefs(context).edit().clear()
            .putString("secret", SecretBox.wrap(secret))
            .putString("familyId", familyId)
            .apply()
        runBlocking {
            ScrollGuardDatabase.getDatabase(context).parentalDao().upsertConfig(
                ParentalConfig(role = "child", familyId = familyId, isPaired = false, childDeviceName = childLabel, configVersion = 0L)
            )
        }
        FamilyLinkStore.setMode(context, FamilyLinkMode.NEARBY_ONLY, remoteFallbackAuthorized = false)
        return PairingPayload(secret, familyId, childLabel)
    }

    private fun secret(context: Context): ByteArray? = prefs(context).getString("secret", null)?.let(SecretBox::unwrap)

    /** Starts listening on every available nearby transport (idempotent). */
    @Synchronized
    fun startHosting(context: Context) {
        stopHosting()
        val app = context.applicationContext
        val s = secret(app) ?: return
        val pid = NearbyCrypto.pairingId(s)
        servers = listOf(LanTransport, BluetoothTransport).filter { it.isAvailable(app) }.mapNotNull { t ->
            t.serve(app, pid) { link ->
                try {
                    val session = NearbySession.asChild(link) { id -> secret(app)?.takeIf { NearbyCrypto.pairingId(it) == id } }
                    NearbyExchange.runChild(session, Endpoint(app))
                    prefs(app).edit().putLong("lastSyncAt", System.currentTimeMillis())
                        .putString("lastTransport", link.kind.name).apply()
                } catch (e: SecurityException) {
                    Log.w(TAG, "rejected nearby connection: ${e.message}")
                } catch (e: Exception) {
                    Log.w(TAG, "nearby exchange failed", e)
                }
            }
        }
        Log.i(TAG, "hosting on ${servers.size} transport(s)")
    }

    @Synchronized
    fun stopHosting() { servers.forEach { runCatching { it.close() } }; servers = emptyList() }

    /** "Ask for more time" while in nearby mode; one pending request per app. */
    fun requestTime(context: Context, packageName: String, minutes: Int): String {
        val p = prefs(context)
        val list = JSONArray(p.getString("requests", "[]"))
        for (i in 0 until list.length()) {
            val r = list.getJSONObject(i)
            if (r.getString("pkg") == packageName) return r.getString("id")
        }
        val id = UUID.randomUUID().toString()
        list.put(JSONObject().put("id", id).put("pkg", packageName).put("minutes", minutes.coerceIn(1, 240))
            .put("at", System.currentTimeMillis()))
        p.edit().putString("requests", list.toString()).apply()
        return id
    }

    fun lastSyncAt(context: Context) = prefs(context).getLong("lastSyncAt", 0L)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private class Endpoint(private val ctx: Context) : ChildEndpoint {
        private val dao = ScrollGuardDatabase.getDatabase(ctx).parentalDao()

        override fun applyPolicy(p: PolicySnapshot) = runBlocking { PolicyApplier.apply(ctx, p) }
        override fun appliedVersion() = runBlocking { dao.getConfig()?.configVersion ?: 0L }

        override fun usage(): UsageReport {
            val today = ParentalControlState.todayProvider()
            val rows = runBlocking { dao.getAllRestrictions() }
            return UsageReport(
                day = today,
                consumedSeconds = rows.filter { it.consumedEpochDay == today }.associate { it.packageName to it.consumedSeconds },
                history = UsageHistoryStore.read(ctx).filterKeys { it < today },
                protectionHealthy = TimerState.accessibilityHealthy,
                sentAtWallMs = System.currentTimeMillis()
            )
        }

        override fun pendingRequests(): List<TimeRequest> {
            val a = JSONArray(prefs(ctx).getString("requests", "[]"))
            return (0 until a.length()).map { i ->
                a.getJSONObject(i).let { TimeRequest(it.getString("id"), it.getString("pkg"), it.getInt("minutes"), it.optLong("at")) }
            }
        }

        override fun onDecisions(ds: List<TimeDecision>) {
            if (ds.isEmpty()) return
            val ids = ds.map { it.id }.toSet()
            val p = prefs(ctx)
            val a = JSONArray(p.getString("requests", "[]"))
            val kept = JSONArray()
            for (i in 0 until a.length()) a.getJSONObject(i).let { if (it.getString("id") !in ids) kept.put(it) }
            // The extra time itself arrives inside the versioned policy (bonusSeconds), so a
            // decision delivered twice can never grant twice; this only clears the pending ask.
            p.edit().putString("requests", kept.toString()).apply()
        }

        override fun onUnpaired() {
            runBlocking {
                dao.clearConfig(); dao.clearAllRestrictions()
            }
            ParentalControlState.clear()
            UsageHistoryStore.clear(ctx)
            prefs(ctx).edit().clear().apply()
            stopHosting()
        }

        override fun catalog(knownIconFps: Set<String>): Pair<List<CatalogEntry>, Map<String, ByteArray>> = runBlocking {
            val icons = HashMap<String, ByteArray>()
            val entries = InstalledAppRepository.getEligibleApps(ctx).map { app ->
                val bytes = InstalledAppRepository.loadIcon(ctx, app.packageName)?.let(IconCodec::encode)
                val fp = bytes?.let(IconCodec::fingerprint)
                if (bytes != null && fp != null && fp !in knownIconFps && icons.size < NearbyProtocol.MAX_ICONS_PER_EXCHANGE) icons[fp] = bytes
                CatalogEntry(app.packageName, app.label, fp)
            }
            entries to icons
        }
    }
}

/* ═══════════════════════════════ PARENT ══════════════════════════════ */

/**
 * Parent side: one JSON file per nearby child (app-private storage; the secret is wrapped by the
 * Keystore). Holds the authoritative policy and its monotonic version — every edit bumps it, so
 * any transport delivering an older copy is ignored by the child.
 */
class NearbyParentStore(private val context: Context, val familyId: String) {
    private val file = File(File(context.filesDir, "nearby_parent"), "$familyId.json")
    private fun load(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    private fun save(o: JSONObject) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$familyId.tmp")
        tmp.writeText(o.toString()); if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    @Synchronized fun exists() = file.exists()
    @Synchronized fun secret(): ByteArray? = load().optString("secret").takeIf { it.isNotEmpty() }?.let(SecretBox::unwrap)
    @Synchronized fun label(): String = load().optString("label")

    @Synchronized fun policy(): PolicySnapshot? {
        val o = load(); if (o.optBoolean("unpair")) return null
        @Suppress("UNCHECKED_CAST")
        val apps = NearbyProtocol.fromJson(o.optJSONObject("apps") ?: JSONObject()) as Map<String, Any?>
        return PolicySnapshot(familyId, o.optBoolean("enabled", true), o.optLong("version", 1), true, null,
            apps.mapValues { (_, v) -> (v as? Map<String, Any?>) ?: emptyMap() })
    }

    private fun mutate(block: (JSONObject) -> Boolean) {
        val o = load()
        if (block(o)) { o.put("version", o.optLong("version", 1) + 1); save(o) }
    }

    /** Sets one app's parent policy (same fields as Firestore apps docs); bumps the version. */
    @Synchronized fun setAppPolicy(packageName: String, fields: Map<String, Any?>) = mutate { o ->
        val apps = o.optJSONObject("apps") ?: JSONObject().also { o.put("apps", it) }
        val prev = apps.optJSONObject(packageName)
        val next = NearbyProtocol.toJson(fields) as JSONObject
        // Keep today's approved bonus when the parent edits limits.
        prev?.let { listOf("bonusSeconds", "bonusEpochDay").forEach { k -> if (it.has(k) && !next.has(k)) next.put(k, it.get(k)) } }
        apps.put(packageName, next); true
    }

    @Synchronized fun removeApp(packageName: String) = mutate { o -> o.optJSONObject("apps")?.remove(packageName) != null }
    @Synchronized fun setEnabled(enabled: Boolean) = mutate { o -> (o.optBoolean("enabled", true) != enabled).also { o.put("enabled", enabled) } }

    /** Pending child requests, newest first. */
    @Synchronized fun requests(): List<TimeRequest> {
        val r = load().optJSONObject("requests") ?: return emptyList()
        return r.keys().asSequence().map { id -> r.getJSONObject(id) }.filter { it.optString("status") == "PENDING" }
            .map { TimeRequest(it.getString("id"), it.getString("pkg"), it.getInt("minutes"), it.optLong("at")) }
            .sortedByDescending { it.createdAtWallMs }.toList()
    }

    /**
     * Approves or denies a request exactly once. Approval adds the minutes to that app's bonus for
     * the child's current day inside the versioned policy; repeating the call is a no-op.
     */
    @Synchronized fun decide(requestId: String, approve: Boolean, minutes: Int? = null): Boolean {
        var changed = false
        mutate { o ->
            val reqs = o.optJSONObject("requests") ?: return@mutate false
            val r = reqs.optJSONObject(requestId) ?: return@mutate false
            if (r.optString("status") != "PENDING") return@mutate false
            val grant = (minutes ?: r.getInt("minutes")).coerceIn(1, 240)
            r.put("status", if (approve) "APPROVED" else "DENIED").put("decidedMinutes", grant)
            val decisions = o.optJSONObject("decisions") ?: JSONObject().also { o.put("decisions", it) }
            decisions.put(requestId, JSONObject().put("approved", approve).put("minutes", grant).put("delivered", false))
            if (approve) {
                val day = o.optJSONObject("lastUsage")?.optLong("day") ?: ParentalControlState.todayProvider()
                val apps = o.optJSONObject("apps") ?: JSONObject().also { o.put("apps", it) }
                val app = apps.optJSONObject(r.getString("pkg")) ?: JSONObject().also { apps.put(r.getString("pkg"), it) }
                val existing = if (app.optLong("bonusEpochDay") == day) app.optLong("bonusSeconds") else 0L
                app.put("bonusSeconds", (existing + grant * 60L).coerceAtMost(24 * 3600L)).put("bonusEpochDay", day)
            }
            changed = true; true
        }
        return changed
    }

    @Synchronized fun requestUnpair() { val o = load(); o.put("unpair", true); save(o) }

    @Synchronized fun lastUsage(): UsageReport? = load().optJSONObject("lastUsage")?.let { u ->
        fun secs(x: JSONObject?) = x?.keys()?.asSequence()?.associateWith { x.getLong(it) } ?: emptyMap()
        val h = u.optJSONObject("history")
        UsageReport(u.getLong("day"), secs(u.optJSONObject("consumed")),
            h?.keys()?.asSequence()?.mapNotNull { k -> k.toLongOrNull()?.let { it to secs(h.getJSONObject(k)) } }?.toMap() ?: emptyMap(),
            u.optBoolean("healthy", true), u.optLong("sentAt"))
    }

    @Synchronized fun lastSeen(): Pair<Long, TransportKind?> = load().let {
        it.optLong("lastSeen") to it.optString("lastTransport").let { k -> runCatching { TransportKind.valueOf(k) }.getOrNull() }
    }

    @Synchronized fun catalog(): List<CatalogEntry> {
        val a = load().optJSONArray("catalog") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it).let { c -> CatalogEntry(c.getString("pkg"), c.getString("label"), c.optString("fp").ifEmpty { null }) } }
    }

    val endpoint: ParentEndpoint get() = object : ParentEndpoint {
        override fun policy() = this@NearbyParentStore.policy()
        override fun knownIconFps(): Set<String> = synchronized(this@NearbyParentStore) {
            load().optJSONObject("iconFps")?.let { o -> o.keys().asSequence().map { o.getString(it) }.toSet() } ?: emptySet()
        }
        override fun onChildState(state: NearbyProtocol.ChildState, transport: TransportKind) = synchronized(this@NearbyParentStore) {
            val o = load()
            // Usage is per-day totals: replace, never add, so re-delivery cannot double count.
            o.put("lastUsage", JSONObject().put("day", state.usage.day)
                .put("consumed", NearbyProtocol.toJson(state.usage.consumedSeconds))
                .put("history", NearbyProtocol.toJson(state.usage.history.mapKeys { it.key.toString() }))
                .put("healthy", state.usage.protectionHealthy).put("sentAt", state.usage.sentAtWallMs))
            o.put("lastSeen", System.currentTimeMillis()).put("lastTransport", transport.name)
            val reqs = o.optJSONObject("requests") ?: JSONObject().also { o.put("requests", it) }
            state.requests.forEach { r ->
                if (!reqs.has(r.id)) reqs.put(r.id, JSONObject().put("id", r.id).put("pkg", r.packageName)
                    .put("minutes", r.minutes).put("at", r.createdAtWallMs).put("status", "PENDING"))
            }
            if (state.catalog.isNotEmpty()) {
                o.put("catalog", JSONArray().also { a -> state.catalog.forEach {
                    a.put(JSONObject().put("pkg", it.packageName).put("label", it.label).put("fp", it.iconFp ?: ""))
                } })
            }
            // Icons land in AppIconLoader's disk cache for this family, keyed by package.
            val iconFps = o.optJSONObject("iconFps") ?: JSONObject().also { o.put("iconFps", it) }
            val dir = File(File(context.cacheDir, "remote_icons"), familyId).apply { mkdirs() }
            state.catalog.forEach { c ->
                val bytes = c.iconFp?.let { state.icons[it] } ?: return@forEach
                if (IconCodec.decode(bytes) != null) { File(dir, "${c.packageName}.png").writeBytes(bytes); iconFps.put(c.packageName, c.iconFp) }
            }
            save(o)
        }
        override fun decisionsToDeliver(): List<TimeDecision> = synchronized(this@NearbyParentStore) {
            val d = load().optJSONObject("decisions") ?: return emptyList()
            d.keys().asSequence().map { id -> id to d.getJSONObject(id) }.filter { !it.second.optBoolean("delivered") }
                .map { (id, x) -> TimeDecision(id, x.getBoolean("approved"), x.getInt("minutes")) }.toList()
        }
        override fun onDecisionsAcknowledged(ids: List<String>) = synchronized(this@NearbyParentStore) {
            val o = load(); val d = o.optJSONObject("decisions") ?: return
            ids.forEach { d.optJSONObject(it)?.put("delivered", true) }
            save(o)
        }
        override fun onUnpairDelivered() = synchronized(this@NearbyParentStore) {
            file.delete(); File(File(context.cacheDir, "remote_icons"), familyId).deleteRecursively(); Unit
        }
    }

    companion object {
        /** Parent scans/enters the child's QR payload. */
        fun accept(context: Context, payload: PairingPayload, mode: FamilyLinkMode = FamilyLinkMode.NEARBY_ONLY): NearbyParentStore {
            val store = NearbyParentStore(context, payload.familyId)
            synchronized(store) {
                store.save(JSONObject().put("secret", SecretBox.wrap(payload.secret)).put("label", payload.childLabel)
                    .put("version", 1).put("enabled", true).put("apps", JSONObject()))
            }
            FamilyLinkStore.setMode(context, mode, remoteFallbackAuthorized = false)
            NearbySyncWorker.schedule(context)
            return store
        }

        fun all(context: Context): List<NearbyParentStore> =
            File(context.filesDir, "nearby_parent").listFiles { f -> f.extension == "json" }.orEmpty()
                .map { NearbyParentStore(context, it.nameWithoutExtension) }
    }
}

/** Parent-side sync over the best authenticated route (see [RoutePlanner]). */
object NearbyParentClient {
    private const val TAG = "NearbyParentClient"
    private val transports: Map<TransportKind, NearbyTransport> =
        mapOf(TransportKind.LAN to LanTransport, TransportKind.BLUETOOTH to BluetoothTransport)

    sealed class SyncResult {
        data class Synced(val kind: TransportKind) : SyncResult()
        /** No nearby route reached the child; Remote may be used only if the plan included it. */
        data class Unreachable(val remoteAllowed: Boolean) : SyncResult()
        object NotPaired : SyncResult()
    }

    suspend fun sync(context: Context, store: NearbyParentStore, manual: TransportKind? = FamilyLinkStore.manualTransport(context)): SyncResult {
        val secret = store.secret() ?: return SyncResult.NotPaired
        val available = transports.filter { it.value.isAvailable(context) }.keys
        val plan = RoutePlanner.plan(FamilyLinkStore.mode(context), FamilyLinkStore.remoteFallbackAuthorized(context), available, manual)
        val pid = NearbyCrypto.pairingId(secret)
        for (route in plan) {
            val kind = (route as? Route.Nearby)?.kind ?: continue
            val link = transports[kind]?.connect(context, pid, timeoutMs = 8_000) ?: continue
            try {
                NearbySession.asParent(link, secret).use { NearbyExchange.runParent(it, store.endpoint) }
                return SyncResult.Synced(kind)
            } catch (e: Exception) {
                Log.w(TAG, "sync over $kind failed: ${e.message}")
            } finally { runCatching { link.close() } }
        }
        return SyncResult.Unreachable(plan.any { it is Route.Remote })
    }
}
