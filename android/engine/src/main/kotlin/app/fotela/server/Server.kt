package app.fotela.server

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import uniffi.fotela_app_core.checkServerAddress
import uniffi.fotela_app_core.codeNeedsLogin
import uniffi.fotela_app_core.readErrorAnswer

/**
 * The server answered, and not with success. What to do is decided by [status] and [code], never
 * by [error], which is the server's sentence for people.
 */
class ServerException(
    val status: Int,
    val code: String?,
    val error: String?,
    /** How long the server asks to wait before the next try. */
    val retryAfterSeconds: Long? = null,
    /** What became of an upload, on the answers that say so. */
    val outcome: String? = null,
) : IOException("the server answered $status${code?.let { " ($it)" } ?: ""}${error?.let { ": $it" } ?: ""}") {
    /** The server no longer accepts this phone's token. */
    val needsLogin get() = status == 401 && codeNeedsLogin(code)

    /** The server wants who a sign-in service signs in to sign in there again, which only its page can. */
    val signInAgain get() = status == 403 && code == "sign_in_again"

    /**
     * Says nothing about what was asked: the server is busy or broken, or something in its place asks
     * for a password. fotela names a code with every 401, so one without is not fotela's.
     */
    val passing get() = status >= 500 || status == 429 || status == 401 && code == null
}

/** The server sent the app to another address. It is never followed: the app talks to one server. */
class RedirectException(val location: String?) :
    IOException("the server sends the app on to ${location ?: "another address"}; use that address")

/**
 * One fotela server and, once logged in, this phone's token. Every request of the app goes through
 * here, pictures and video included, so the rule on addresses holds for all of them.
 */
class Server private constructor(
    val base: HttpUrl,
    val token: String?,
    private val http: OkHttpClient,
) {
    /** The same server, with a token or without. */
    fun withToken(token: String?) = Server(base, token, http)

    /** The address of a path the core gave; it may carry a query. */
    fun url(path: String): HttpUrl {
        val url = requireNotNull(base.resolve(path)) { "not a path of the server" }
        require(ours(url)) { "an address of another server" }
        return url
    }

    private fun ours(url: HttpUrl) = url.scheme == base.scheme && url.host == base.host && url.port == base.port

    fun request(path: String): Request.Builder {
        val builder = Request.Builder().url(url(path))
        if (token != null) builder.header("Authorization", "Bearer $token")
        return builder
    }

    /**
     * For the libraries that load pictures and play video, which make their own requests: adds this
     * phone's token, and refuses an address of any other server.
     */
    val calls = Call.Factory { asked ->
        require(ours(asked.url)) { "an address of another server" }
        http.newCall(if (token == null) asked else asked.newBuilder().header("Authorization", "Bearer $token").build())
    }

    suspend fun get(path: String, client: OkHttpClient = http): String = text(request(path).build(), client)

    /** A change, or a question asked with a body. An empty answer is an empty text. */
    suspend fun post(path: String, json: String): String = text(request(path).post(json.toRequestBody(JSON)).build())

    /** The server wants the content type of a change also when there is no body. */
    suspend fun delete(path: String): String = text(request(path).delete("".toRequestBody(JSON)).build())

    /** Sends a request and throws for every answer but a success. The caller closes the answer. */
    suspend fun send(request: Request, client: OkHttpClient = http): Response {
        val response = client.newCall(request).await()
        if (response.isSuccessful) return response
        // The error is in the body, which Android does not let the main thread read, nor close unread.
        val failure = withContext(NonCancellable + Dispatchers.IO) { response.use(::failure) }
        currentCoroutineContext().ensureActive()
        throw failure
    }

    /**
     * The client for uploads: a large file may take as long as it keeps moving. Uploads have a
     * queue of their own, so the pictures on the screen never wait for them.
     */
    val uploads: OkHttpClient by lazy {
        http.newBuilder()
            .dispatcher(Dispatcher())
            .callTimeout(0, TimeUnit.SECONDS)
            .readTimeout(UPLOAD_ANSWER_MINUTES, TimeUnit.MINUTES)
            .writeTimeout(60, TimeUnit.SECONDS)
            // The sender tries again itself, from the offset the server names.
            .retryOnConnectionFailure(false)
            .build()
    }

    /** The client for what the server has to think about first: a search wakes its helper, then asks its model. */
    val slow: OkHttpClient by lazy { http.newBuilder().readTimeout(SLOW_ANSWER_SECONDS, TimeUnit.SECONDS).build() }

    /** The file at [path], written to [to] as it comes; it may take as long as it keeps coming. */
    suspend fun download(path: String, to: File): Unit = withContext(Dispatchers.IO) {
        val call = http.newCall(request(path).build())
        // A thread that waits for more of the file does not notice that its coroutine was cancelled.
        val end = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.await().use { answer ->
                if (!answer.isSuccessful) throw failure(answer)
                to.outputStream().use { answer.body.byteStream().copyTo(it) }
            }
        } finally {
            end.cancel()
        }
    }

    private suspend fun text(request: Request, client: OkHttpClient = http): String =
        withContext(Dispatchers.IO) { send(request, client).use { it.body.string() } }

    companion object {
        private val JSON = "application/json".toMediaType()

        /** The server answers an upload once the photo is imported, which can take a while. */
        private const val UPLOAD_ANSWER_MINUTES = 10L
        private const val SLOW_ANSWER_SECONDS = 60L

        /**
         * A server at an address as typed, if the app may use it: `https` anywhere, plain `http`
         * only on the person's own network. Throws the core's exception, which says why not.
         */
        fun at(address: String, token: String? = null, http: OkHttpClient = client()): Server {
            val typed = address.trim()
            checkServerAddress(typed)
            val url = requireNotNull((if (typed.endsWith("/")) typed else "$typed/").toHttpUrlOrNull()) { "not an address" }
            return Server(url, token, http)
        }

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        internal fun failure(response: Response): IOException {
            if (response.code in 300..399 && response.code != 304) return RedirectException(response.header("Location"))
            val body = runCatching { response.peekBody(64 * 1024).string() }.getOrDefault("")
            val answer = readErrorAnswer(body)
            return ServerException(
                status = response.code,
                // The header is there when the body was not, as for HEAD.
                code = answer.code ?: response.header("Fotela-Code"),
                error = answer.error,
                retryAfterSeconds = response.header("Retry-After")?.toLongOrNull(),
                outcome = response.header("Fotela-Outcome"),
            )
        }
    }
}

/** The answer of a call, which is cancelled with the coroutine. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            // Cancelled meanwhile: closing reads what is left of the answer, and this runs on the
            // thread of who asked. On the main one Android would end the app for it.
            continuation.resume(response) { _, unread, _ -> Dispatchers.IO.asExecutor().execute(unread::close) }
        }
    })
}
