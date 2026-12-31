package app.fotela.android

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.library.LibraryClient
import app.fotela.server.Server
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.MainScope
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import uniffi.fotela_app_core.DeviceAccount
import uniffi.fotela_app_core.LibraryInfo

/**
 * A made-up fotela server with the library `family`. A test says what each path answers; pictures
 * are a plain green, and every change is taken and kept in [changes].
 */
class FakeServer : AutoCloseable {
    /** What was asked for, as `GET /api/v1/…?…`, the pictures left out. */
    val asked = CopyOnWriteArrayList<String>()

    /** The bodies of the changes asked for. */
    val changes = CopyOnWriteArrayList<String>()

    /** Everything that was posted, as path and body: changes, and what goes by a route of its own. */
    val posted = CopyOnWriteArrayList<Pair<String, String>>()

    /** What a change answers; `left_out` are the ids no longer in the library. */
    @Volatile var made = 200 to """{"op_id":"01MA9C7S2NSHG29DE94EJRMZNX","seq":1,"left_out":[]}"""

    /** No answer comes to anything while this is true. */
    @Volatile var away = false

    private val answers = LinkedHashMap<Pair<String, String?>, (RecordedRequest) -> MockResponse>()
    private val scope = MainScope()
    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request)
        }
        start()
    }

    val server = Server.at("http://127.0.0.1:${web.port}", "fd1_test")
    val images: (android.content.Context) -> ImageLoader = { context ->
        ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { server.calls })) }.build()
    }

    /** `GET path` answers [body]; with [query], only when the request's query holds that text. The latest match wins. */
    fun on(path: String, body: String, status: Int = 200, query: String? = null) = on(path, query) { MockResponse(status, body = body) }

    fun on(path: String, query: String? = null, answer: (RecordedRequest) -> MockResponse) = synchronized(answers) {
        answers.remove(path to query)
        answers[path to query] = answer
    }

    /** `GET path` answers a real video, grey and four seconds long; with [query] as in [on]. */
    fun onVideo(path: String, query: String? = null) {
        val clip = InstrumentationRegistry.getInstrumentation().context.assets.open("clip.mp4").use { it.readBytes() }
        on(path, query) { MockResponse.Builder().addHeader("Content-Type", "video/mp4").body(Buffer().write(clip)).build() }
    }

    /** `POST path` answers [body]; without this it is taken for a change. */
    fun onPost(path: String, body: String = "{}", status: Int = 200) = on("POST $path", body, status)

    /** The server as the account `me` sees it, with the library `family` and those in [more]. */
    fun account(role: String = "administrator", level: String = "owner", more: List<LibraryInfo> = emptyList(), round: Int = 0, onChanged: suspend () -> Unit = {}) =
        ServerAccount(
            LibraryClient(server), listOf(LibraryInfo("L1", "family", "Family", level, level != "reader", 10uL, 0uL, 0uL)) + more,
            DeviceAccount("me", "me", "Me", role), round, scope, onChanged,
        )

    /** The library, as a screen is given it. A change goes to [changes], and then [onChanged] is called. */
    fun library(level: String = "owner", dated: Int = 10, undated: Int = 0, trashed: Int = 0, round: Int = 0, onChanged: suspend () -> Unit = {}) = Library(
        LibraryClient(server),
        LibraryInfo("L1", "family", "Family", level, level != "reader", dated.toULong(), undated.toULong(), trashed.toULong()),
        round, scope, onChanged = onChanged,
    )

    private fun answer(request: RecordedRequest): MockResponse {
        if (away) return MockResponse(502, body = "no server")
        val path = request.url.encodedPath
        if (path.startsWith("/t/")) return picture
        asked += "${request.method} ${request.target}"
        if (request.method == "POST") {
            val body = request.body?.utf8().orEmpty()
            posted += path to body
            synchronized(answers) { answers["POST $path" to null] }?.let { return it(request) }
            changes += body
            return MockResponse(made.first, body = made.second)
        }
        val found = synchronized(answers) { answers.entries.lastOrNull { (key, _) -> key.first == path && key.second.let { it == null || it in request.target } }?.value }
        return found?.invoke(request) ?: MockResponse(404, body = """{"error":"the test has no answer for $path","code":"not_found"}""")
    }

    private val picture = MockResponse.Builder().addHeader("Content-Type", "image/jpeg").body(Buffer().write(jpeg())).build()

    override fun close() = web.close()

    companion object {
        /** A photo as the server lists it. [more] is further fields, such as `"duration_ms":8000`. */
        fun item(id: String, captured: String? = "2026-10-18T18:42:10", favourite: Boolean = false, mime: String = "image/jpeg", more: String = "") = listOfNotNull(
            """"id":"$id","mime":"$mime","version":"1","thumb":true,"aspect":1.5,"name":"$id.jpg","favorite":$favourite""",
            captured?.let { """"captured":"$it"""" }, more.ifEmpty { null },
        ).joinToString(",", "{", "}")

        fun page(vararg items: String, next: String? = null) =
            """{"items":[${items.joinToString(",")}],"more":${next != null}${next?.let { ""","next":"$it"""" }.orEmpty()}}"""

        fun jpeg(width: Int = 60, height: Int = 40): ByteArray = ByteArrayOutputStream().also {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(60, 110, 90)) }.compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray()
    }
}

/** What a server answers an administrator whom a sign-in service signs in, on what gives power away. */
internal const val SIGN_IN_AGAIN = """{"error":"sign in again with the sign-in service first","code":"sign_in_again"}"""
