package com.kasem.receive_sharing_intent

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
import android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import io.flutter.plugin.common.PluginRegistry.NewIntentListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLConnection
import java.util.UUID
import java.util.concurrent.Executors

private const val MESSAGES_CHANNEL = "receive_sharing_intent/messages"
private const val EVENTS_CHANNEL_MEDIA = "receive_sharing_intent/events-media"
private const val EVENTS_CHANNEL_TEXT = "receive_sharing_intent/events-text"

class ReceiveSharingIntentPlugin : FlutterPlugin, ActivityAware, MethodCallHandler,
        EventChannel.StreamHandler, NewIntentListener {

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
        const val THUMBNAIL_SIZE = 360
        const val THUMBNAIL_QUALITY = 100
    }

    private val main = Handler(Looper.getMainLooper())
    private var inbox = ShareInbox()
    // Shares whose files are still being copied. Accessed on the main thread.
    private var copying = 0
    private var eventSinkMedia: EventChannel.EventSink? = null
    private var eventSinkText: EventChannel.EventSink? = null

    private var binding: ActivityPluginBinding? = null
    private lateinit var applicationContext: Context

    private fun setupCallbackChannels(binaryMessenger: BinaryMessenger) {
        val mChannel = MethodChannel(binaryMessenger, MESSAGES_CHANNEL)
        mChannel.setMethodCallHandler(this)

        val eChannelMedia = EventChannel(binaryMessenger, EVENTS_CHANNEL_MEDIA)
        eChannelMedia.setStreamHandler(this)

        val eChannelText = EventChannel(binaryMessenger, EVENTS_CHANNEL_TEXT)
        eChannelText.setStreamHandler(this)
    }

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        applicationContext = binding.applicationContext
        setupCallbackChannels(binding.binaryMessenger)
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        eventSinkMedia = null
        eventSinkText = null
        inbox.close()
        inbox = ShareInbox()
    }

    override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
        when (arguments) {
            "media" -> eventSinkMedia = events
            "text" -> eventSinkText = events
        }
    }

    override fun onCancel(arguments: Any?) {
        when (arguments) {
            "media" -> eventSinkMedia = null
            "text" -> eventSinkText = null
        }
    }

    override fun onMethodCall(call: MethodCall, result: Result) {
        when (call.method) {
            "getInitialMedia" -> inbox.read(ShareInbox.Kind.MEDIA, result::success)
            "getInitialText" -> inbox.read(ShareInbox.Kind.TEXT, result::success)
            "reset" -> {
                inbox.reset()
                result.success(null)
            }
            else -> result.notImplemented()
        }
    }

    private fun sink(kind: ShareInbox.Kind) = when (kind) {
        ShareInbox.Kind.MEDIA -> eventSinkMedia
        ShareInbox.Kind.TEXT -> eventSinkText
    }

    private fun handleIntent(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE &&
            action != Intent.ACTION_VIEW) return

        val snapshot = Intent(intent)
        val kind = try {
            if (action == Intent.ACTION_SEND && (
                    !snapshot.hasExtra(Intent.EXTRA_STREAM) ||
                        hasTextWithoutStream(snapshot.parcelable<Uri>(Intent.EXTRA_STREAM), readText(snapshot))
                    )) {
                ShareInbox.Kind.TEXT
            } else {
                ShareInbox.Kind.MEDIA
            }
        } catch (_: Exception) {
            ShareInbox.Kind.MEDIA
        }
        val owner = inbox
        val ticket = owner.begin(kind, sink(kind) != null)
        val ready = if (kind == ShareInbox.Kind.TEXT) readText(snapshot) else readLink(snapshot)?.let(::encode)
        // Nothing to copy: deliver now, unless a stream still owes an earlier share.
        if (ready != null && (!ticket.streaming || copying == 0)) {
            owner.complete(ticket, ready, sink(kind)?.let { it::success }) {}
            return
        }
        val context = applicationContext
        copying++
        worker.execute {
            val copies = mutableListOf<File>()
            val value = ready ?: try {
                encode(readMedia(context, snapshot, copies))
            } catch (_: Exception) {
                copies.forEach { it.delete() }
                copies.clear()
                encode(collectShares(listOf(null), readText(snapshot), false) { _, _ -> null })
            }
            main.post {
                copying--
                val receiver = if (owner === inbox) sink(kind) else null
                owner.complete(ticket, value, receiver?.let { it::success }) {
                    worker.execute { copies.forEach { it.delete() } }
                }
            }
        }
    }

    private fun readText(intent: Intent): String = try {
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
    } catch (_: Exception) {
        ""
    }

    // Null when the intent points at files that have to be copied.
    private fun readLink(intent: Intent): List<ShareItem>? {
        if (intent.action != Intent.ACTION_VIEW) return null
        if (intent.type != null && intent.data?.scheme !in listOf("http", "https")) return null
        return listOfNotNull(intent.dataString?.let { ShareItem(it, ShareItem.URL) })
    }

    private fun readMedia(context: Context, intent: Intent, copies: MutableList<File>): List<ShareItem> {
        val streams: List<Uri?> = when (intent.action) {
            Intent.ACTION_VIEW -> listOf(intent.data)
            Intent.ACTION_SEND_MULTIPLE -> intent.parcelableArrayList<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> listOf(intent.parcelable<Uri>(Intent.EXTRA_STREAM))
        }
        val types = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)
        val caption = if (intent.action == Intent.ACTION_VIEW) null else readText(intent)
        val photos = ShareItem.streamType(intent.type) == ShareItem.IMAGE
        return collectShares(streams, caption, photos) { uri, index ->
            if (uri == null) return@collectShares null
            val path = FileDirectory.getAbsolutePath(context, uri) ?: return@collectShares null
            if (uri.scheme == ContentResolver.SCHEME_CONTENT) copies.add(File(path))
            val resolved = try {
                context.contentResolver.getType(uri)
            } catch (_: Exception) {
                null
            }
            val mime = resolved ?: types?.getOrNull(index) ?: URLConnection.guessContentTypeFromName(path)
                ?: intent.type
            val type = ShareItem.streamType(mime)
            val (thumbnail, duration) = if (type == ShareItem.VIDEO) {
                getThumbnailAndDuration(context, path)
            } else null to null
            if (thumbnail != null) copies.add(File(thumbnail))
            ShareItem(path, type, mime, thumbnail, duration)
        }
    }

    private fun encode(items: List<ShareItem>): String {
        val result = JSONArray()
        for (item in items) {
            result.put(JSONObject()
                .put("path", item.path)
                .put("type", item.type)
                .put("mimeType", item.mimeType)
                .put("thumbnail", item.thumbnail)
                .put("duration", item.duration))
        }
        return result.toString()
    }

    private fun getThumbnailAndDuration(context: Context, path: String): Pair<String?, Long?> {
        var duration: Long? = null
        var bitmap: Bitmap? = null
        try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(path)
                duration = retriever.extractMetadata(METADATA_KEY_DURATION)?.toLongOrNull()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    bitmap = retriever.getScaledFrameAtTime(
                        -1, OPTION_CLOSEST_SYNC, THUMBNAIL_SIZE, THUMBNAIL_SIZE
                    )
                }
            } finally {
                retriever.release()
            }
            val frame = bitmap ?: return null to duration
            val targetFile = File(
                context.cacheDir,
                "bfshare-${UUID.randomUUID()}-thumbnail-${File(path).name}.png"
            )
            val thumbnail = writeCacheFile(targetFile) { output ->
                frame.compress(Bitmap.CompressFormat.PNG, THUMBNAIL_QUALITY, output)
            }
            return thumbnail to duration
        } catch (_: Exception) {
            // Optional metadata must not drop a readable video.
            return null to duration
        } finally {
            bitmap?.recycle()
        }
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        this.binding = binding
        binding.addOnNewIntentListener(this)
        handleIntent(binding.activity.intent)
    }

    override fun onDetachedFromActivityForConfigChanges() {
        binding?.removeOnNewIntentListener(this)
    }

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
        this.binding = binding
        binding.addOnNewIntentListener(this)
    }

    override fun onDetachedFromActivity() {
        binding?.removeOnNewIntentListener(this)
    }

    override fun onNewIntent(intent: Intent): Boolean {
        handleIntent(intent)
        return false
    }

    inline fun <reified T : Parcelable> Intent.parcelable(key: String): T? = when {
        Build.VERSION.SDK_INT >= 33 -> getParcelableExtra(key, T::class.java)
        else -> @Suppress("DEPRECATION") getParcelableExtra(key) as? T
    }

    inline fun <reified T : Parcelable> Intent.parcelableArrayList(key: String): ArrayList<T>? = when {
        Build.VERSION.SDK_INT >= 33 -> getParcelableArrayListExtra(key, T::class.java)
        else -> @Suppress("DEPRECATION") getParcelableArrayListExtra(key)
    }
}
