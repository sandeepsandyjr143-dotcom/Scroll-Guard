package com.scrollguard.icons

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.drawable.toBitmap
import com.google.firebase.firestore.FirebaseFirestore
import com.scrollguard.apps.InstalledAppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Stable icon-loading interface for parental screens (shared with the UI layer):
 * [bind] shows the genuine app icon for a child-device package, falling back to the monogram.
 *
 * Resolution order: memory cache → the app's own icon if it is installed on THIS device
 * (no network) → disk cache (≤ 7 days) → families/{familyId}/icons/{pkg} (bounded PNG written by
 * the child, see SyncEngine.pushIconsIfChanged) → monogram. Recycling-safe: a late result is
 * applied only if the view still shows the same package.
 */
object AppIconLoader {
    private const val DISK_TTL_MS = 7L * 24 * 60 * 60_000L
    private const val DIR = "remote_icons"

    private val memory = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun bind(icon: ImageView, monogram: TextView, familyId: String?, packageName: String, label: String) {
        monogram.text = label.firstOrNull()?.uppercase(Locale.getDefault()) ?: "?"
        icon.tag = packageName
        icon.contentDescription = label
        val key = "${familyId.orEmpty()}/$packageName"
        val cached = memory.get(key)
        if (cached != null) { show(icon, monogram, cached); return }
        icon.setImageDrawable(null)
        icon.visibility = View.GONE
        monogram.visibility = View.VISIBLE
        val ctx = icon.context.applicationContext
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { load(ctx, familyId, packageName) } ?: return@launch
            memory.put(key, bmp)
            if (icon.tag == packageName) show(icon, monogram, bmp)
        }
    }

    private fun show(icon: ImageView, monogram: TextView, bmp: Bitmap) {
        icon.setImageBitmap(bmp)
        icon.visibility = View.VISIBLE
        monogram.visibility = View.INVISIBLE
    }

    private suspend fun load(ctx: Context, familyId: String?, pkg: String): Bitmap? {
        InstalledAppRepository.loadIcon(ctx, pkg)?.let { d ->
            return runCatching { d.toBitmap(96, 96) }.getOrNull()
        }
        if (familyId.isNullOrBlank() || !safeName(familyId) || !safeName(pkg)) return null
        val file = File(File(File(ctx.cacheDir, DIR), familyId), "$pkg.png")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < DISK_TTL_MS
        if (fresh) IconCodec.decode(runCatching { file.readBytes() }.getOrNull())?.let { return it }
        // DEC22 §8E: the disk cache is filled by both transports (Firestore fetch below and the
        // nearby exchange, NearbyParentStore). It used to be read only when Firebase was allowed,
        // so nearby-only parents never saw the genuine thumbnails they had already received.
        // Only the network fetch is gated; offline, a stale genuine icon beats a monogram.
        if (!com.scrollguard.parental.FirebaseGate.remoteAllowed(ctx)) {
            return IconCodec.decode(runCatching { file.readBytes() }.getOrNull())
        }
        val bytes = try {
            com.scrollguard.parental.FirebaseGate.firestore().collection("families").document(familyId)
                .collection("icons").document(pkg).get().await()
                .getBlob("png")?.toBytes()
        } catch (e: Exception) {
            null // offline / not uploaded yet: fall back to a stale copy if we have one
        }
        val bmp = IconCodec.decode(bytes)
        if (bmp != null && bytes != null) {
            runCatching { file.parentFile?.mkdirs(); file.writeBytes(bytes) }
            return bmp
        }
        return IconCodec.decode(runCatching { file.readBytes() }.getOrNull())
    }

    /** Package names / Firestore ids only — never path separators. */
    private fun safeName(s: String) = s.length in 1..255 && s.none { it == '/' || it == '\\' } && s != ".." && s != "."

    /** Called on sign-out, unpair and account deletion. */
    fun clear(context: Context) {
        memory.evictAll()
        runCatching { File(context.cacheDir, DIR).deleteRecursively() }
    }
}
