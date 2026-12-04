package org.nuviotrlns.phone

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import com.nuvio.app.features.plugins.runtime.PluginRuntime
import java.io.IOException
import java.net.URI
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.nuviotrlns.repos.RepoList

private const val EXECUTE = 1
private const val FETCH = IBinder.FIRST_CALL_TRANSACTION
private const val DEADLINE_MS = 32_000L
private const val PAYLOAD = "payload"
private const val BROKER = "broker"

object MobileProviderBoundary {
    private val nextInstance = AtomicLong()

    fun install(context: Context) {
        val app = context.applicationContext
        PluginRuntime.boundary = { code, provider, id, type, season, episode, settings ->
            val request = JSONObject().put("code", code).put("provider", provider)
                .put("id", id).put("type", type).put("season", season ?: JSONObject.NULL)
                .put("episode", episode ?: JSONObject.NULL).put("settings", settings)
            execute(app, request)
        }
        PluginRuntime.repositoryText = { address, manifest ->
            withContext(Dispatchers.IO) {
                val worker = familyOrigin(app)
                if (manifest) require(!RepoList.restricted(address, worker.toString())) {
                    "Bu deponun kurulumu mevcut kaynak izinleri kapsamında etkin değil."
                }
                try {
                    ProviderHttp.repositoryAsset(worker, EndpointPolicy.https(address),
                        if (manifest) 192 * 1024 else ProviderParcel.SCRIPT).text()
                } catch (error: HttpJson.Rejected) {
                    throw IOException("Depo sunucusu HTTP ${error.status} döndürdü.")
                } catch (_: ProviderHttp.PrivateAddress) {
                    throw IOException("Depo, izin verilmeyen bir ağ adresine çözümlendi.")
                } catch (_: ProviderHttp.ResponseLimit) {
                    throw IOException("Depo yanıtı boyut sınırını aştı.")
                } catch (_: SSLException) {
                    throw IOException("Depo sunucusunun HTTPS bağlantısı doğrulanamadı.")
                } catch (_: IllegalArgumentException) {
                    throw IOException("Depo adresi HTTPS ve ağ güvenliği kurallarıyla uyumlu değil.")
                } catch (error: IOException) {
                    val policyMessage = "Depo güvenli olmayan bir adrese yönlendirildi."
                    throw IOException(if (error.message == policyMessage) policyMessage else "Depo sunucusuna ağ üzerinden ulaşılamadı.")
                }
            }
        }
        PluginRuntime.validateStreams = { rows ->
            val origin = familyOrigin(app)
            rows.mapNotNull { row ->
                if (!isPublicMedia(origin, row.url) || !row.infoHash.isNullOrBlank()) null
                else row.copy(
                    headers = mediaHeaders(row.headers),
                    subtitles = row.subtitles?.filter { isPublicMedia(origin, it.url) }?.map {
                        it.copy(headers = mediaHeaders(it.headers))
                    },
                )
            }
        }
    }

    private fun isPublicMedia(origin: URI, url: String): Boolean = runCatching {
        val target = ProviderHttp.allowed(origin, url)
        !target.path.endsWith(".torrent", ignoreCase = true)
    }.getOrDefault(false)

    private fun mediaHeaders(headers: Map<String, String>?): Map<String, String>? =
        headers?.filter { (key, value) ->
            key.lowercase() in setOf("accept", "accept-language", "user-agent") &&
                value.length <= 512 && value.all { it.code in 32..126 }
        }

    private fun familyOrigin(context: Context): URI = runCatching {
        EndpointPolicy.origin(EndpointPolicy.https(LinkVault(context).read()))
    }.getOrDefault(URI.create("https://family.invalid"))

    private suspend fun execute(context: Context, request: JSONObject): String = withContext(Dispatchers.IO) {
        val connection = CompletableDeferred<IBinder>()
        val result = CompletableDeferred<ParcelFileDescriptor>()
        val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
            @Suppress("DEPRECATION")
            val descriptor = message.data.getParcelable<ParcelFileDescriptor>(PAYLOAD)
            if (descriptor == null) result.completeExceptionally(IllegalStateException("Provider returned no result"))
            else if (!result.complete(descriptor)) descriptor.close()
            true
        })
        val binding = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) { connection.complete(binder) }
            override fun onServiceDisconnected(name: ComponentName) {
                result.completeExceptionally(IllegalStateException("Provider process disconnected"))
            }
        }
        val intent = Intent(context, MobileProviderService::class.java)
        val bound = if (Build.VERSION.SDK_INT >= 29) {
            context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, "provider${nextInstance.incrementAndGet()}",
                context.mainExecutor, binding)
        } else context.bindService(intent, binding, Context.BIND_AUTO_CREATE)
        check(bound) { "Provider process unavailable" }
        val broker = MobileFetchBroker(familyOrigin(context))
        try {
            withTimeout(DEADLINE_MS + 5_000) {
                val service = Messenger(connection.await())
                val encoded = request.toString()
                require(encoded.toByteArray().size <= ProviderParcel.SCRIPT)
                checkNotNull(ProviderParcel.write(encoded)).use { payload ->
                    service.send(Message.obtain(null, EXECUTE).apply {
                        data = Bundle().apply {
                            putBinder(BROKER, broker)
                            putParcelable(PAYLOAD, payload)
                        }
                        replyTo = reply
                    })
                }
                val response = JSONObject(ProviderParcel.read(result.await(), ProviderParcel.RESULT))
                check(response.has("value")) { "Provider execution failed" }
                response.getString("value")
            }
        } finally {
            broker.stop()
            if (!result.isCompleted) result.cancel()
            context.unbindService(binding)
        }
    }
}

private class MobileFetchBroker(private val origin: URI) : Binder() {
    private val budget = AtomicInteger()
    private val slots = java.util.concurrent.Semaphore(2)
    private val control = ProviderSearchControl(false) { _, _ -> }

    fun stop() = control.cancel()

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code != FETCH) return super.onTransact(code, data, reply, flags)
        val address = data.readString().orEmpty()
        val method = data.readString().orEmpty()
        val headers = data.readString().orEmpty()
        val payload = data.readString().orEmpty()
        val redirects = data.readInt() == 1
        val fetched = if (Binder.getCallingUid() != Process.myUid() && !control.cancelled() &&
            budget.incrementAndGet() <= 12 && slots.tryAcquire()) {
            try { ProviderHttp.request(origin, address, method, headers, payload, redirects, control) }
            catch (_: Exception) { null }
            finally { slots.release() }
        } else null
        if (reply != null) {
            reply.writeNoException()
            ProviderParcel.write(fetched ?: """{"ok":false,"status":0,"headers":{},"bodyBase64":""}""")?.use {
                reply.writeTypedObject(it, 0)
            } ?: reply.writeTypedObject<ParcelFileDescriptor>(null, 0)
        }
        return true
    }
}

class MobileProviderService : Service() {
    private val tasks = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what != EXECUTE) return@Handler false
        message.data.classLoader = ParcelFileDescriptor::class.java.classLoader
        @Suppress("DEPRECATION")
        val descriptor = message.data.getParcelable<ParcelFileDescriptor>(PAYLOAD)
        val broker = message.data.getBinder(BROKER)
        val callback = message.replyTo
        if (descriptor != null && broker != null && callback != null) {
            tasks.launch {
                val deadline = watchdog.schedule({ Process.killProcess(Process.myPid()) }, DEADLINE_MS, TimeUnit.MILLISECONDS)
                try {
                    val request = JSONObject(ProviderParcel.read(descriptor, ProviderParcel.SCRIPT))
                    val value = evaluate(request, broker)
                    respond(callback, JSONObject().put("value", value ?: "[]"))
                } catch (_: Exception) {
                    respond(callback, JSONObject())
                } finally { deadline.cancel(false) }
            }
        } else descriptor?.close()
        true
    })

    override fun onBind(intent: Intent): IBinder = messenger.binder

    override fun onDestroy() {
        tasks.cancel()
        watchdog.shutdownNow()
        super.onDestroy()
    }

    private suspend fun evaluate(request: JSONObject, broker: IBinder): String? {
        val code = request.getString("code")
        val provider = request.getString("provider")
        val id = request.getString("id")
        val fetch = { address: String, method: String, headers: String, kind: String, value: String, redirects: Boolean ->
            fetch(broker, address, method, headers, kind, value, redirects)
        }
        return if (id.isEmpty()) PluginRuntime.getIsolatedSettingsLayout(code, provider, fetch)
        else PluginRuntime.executePluginInternal(code, id, request.getString("type"),
            request.optInt("season", -1).takeIf { it >= 0 }, request.optInt("episode", -1).takeIf { it > 0 },
            provider, request.getString("settings"), fetch)
    }

    private fun respond(callback: Messenger, response: JSONObject) {
        ProviderParcel.write(response.toString())?.use { payload ->
            runCatching {
                callback.send(Message.obtain(null, EXECUTE).apply {
                    data = Bundle().apply { putParcelable(PAYLOAD, payload) }
                })
            }
        }
    }

    private fun fetch(broker: IBinder, address: String, method: String, headers: String, kind: String,
                      value: String, redirects: Boolean): String {
        require(address.length <= 1600 && method.length <= 8 && headers.length <= 4096 &&
            kind in setOf("none", "text", "base64") && value.length <= 20_000)
        val request = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            request.writeString(address)
            request.writeString(method)
            request.writeString(headers)
            request.writeString(JSONObject().put("kind", kind).put("value", value).toString())
            request.writeInt(if (redirects) 1 else 0)
            check(broker.transact(FETCH, request, reply, 0))
            reply.readException()
            val descriptor = reply.readTypedObject(ParcelFileDescriptor.CREATOR)
            val response = JSONObject(ProviderParcel.read(descriptor, ProviderParcel.WIRE))
            val bytes = Base64.getUrlDecoder().decode(response.getString("bodyBase64"))
            return response.put("body", bytes.toString(Charsets.UTF_8))
                .put("bodyBase64", Base64.getEncoder().encodeToString(bytes)).toString()
        } finally {
            reply.recycle()
            request.recycle()
        }
    }
}
