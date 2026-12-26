package app.fotela.sync

import app.fotela.server.Server
import app.fotela.server.ServerException
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import uniffi.fotela_app_core.AddPhoneLink
import uniffi.fotela_app_core.deviceLoginBody
import uniffi.fotela_app_core.devicesPath
import uniffi.fotela_app_core.readDeviceLogin

/** A real `fotela serve` with one library and one account, on a data directory of its own. */
class RealServer private constructor(private val bin: String, private val data: File) : AutoCloseable {
    val port = ServerSocket(0).use { it.localPort }

    /** A second address the server answers to: that of a [PoorNetwork] in front of it. */
    val networkPort = ServerSocket(0).use { it.localPort }
    private var process: Process? = null

    /** Runs a command of the program on the data directory, while [stop]ped. */
    fun command(vararg args: String, input: String? = null): String {
        val p = ProcessBuilder(bin, *args).redirectErrorStream(true).apply { environment()["FOTELA_DATA"] = data.path }.start()
        p.outputStream.use { if (input != null) it.write(input.toByteArray()) }
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "fotela ${args.joinToString(" ")}: $out" }
        return out
    }

    fun start() {
        process = ProcessBuilder(
            bin, "serve", "--listen", "127.0.0.1:$port",
            "--origin", "http://127.0.0.1:$port", "--origin", "http://127.0.0.1:$networkPort",
            // Without an address that is not this computer's own, it makes no code for a phone.
            "--origin", "http://192.168.1.2:$port",
        ).redirectErrorStream(true)
            .redirectOutput(File(data.parentFile, "serve.log")).apply { environment()["FOTELA_DATA"] = data.path }.start()
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (true) {
            val up = runCatching { runBlocking { Server.at("http://127.0.0.1:$port").get("api/v1") } }
            if (up.isSuccess) return
            check(System.nanoTime() < until && process!!.isAlive) {
                "serve did not start: ${File(data.parentFile, "serve.log").readText()}"
            }
            Thread.sleep(50)
        }
    }

    fun stop() {
        process?.destroy()
        process?.waitFor()
        process = null
    }

    fun logIn(at: Int = port, login: String = LOGIN): Server = runBlocking {
        val server = Server.at("http://127.0.0.1:$at")
        server.withToken(readDeviceLogin(server.post(devicesPath(), deviceLoginBody(login, PASSWORD, "test"))).token)
    }

    /** A code of "Add a phone" for [login], as the page would show it. */
    fun phoneLink(login: String = LOGIN): AddPhoneLink = runBlocking {
        val answer = try {
            logIn(login = login).post(devicesPath() + "/code", "{}")
        } catch (e: ServerException) {
            if (e.status != 404) throw e
            check(System.getenv("FOTELA_TEST_SERVER") != "works") { "this fotela makes no codes for phones: a newer one is needed" }
            println("NOT TESTED against a real server: this fotela makes no codes for phones")
            assumeTrue(false)
            error("skipped")
        }
        AddPhoneLink("http://127.0.0.1:$port", "127.0.0.1:$port", Regex("pc1_[0-9a-f]{64}").find(answer)!!.value)
    }

    /** The originals in the library, as the server stored them. */
    fun originals(): List<ByteArray> = File(data, "originals/family").walk()
        .onEnter { it.name != ".staging" }.filter { it.isFile }.map { it.readBytes() }.toList()

    override fun close() = stop()

    companion object {
        const val LOGIN = "lee"
        const val PASSWORD = "a test password"

        /** Skips the test, saying so, where there is no program to run. */
        fun start(folder: File): RealServer {
            val bin = System.getenv("FOTELA_BIN")
            if (bin == null) {
                check(System.getenv("FOTELA_TEST_SERVER") != "works") { "FOTELA_TEST_SERVER=works, but FOTELA_BIN is not set" }
                println("NOT TESTED against a real server: FOTELA_BIN is not set")
                assumeTrue(false)
            }
            return RealServer(bin!!, File(folder, "data")).apply {
                command("init", data.path)
                command("library", "create", "family")
                command("account", "create", LOGIN, "--admin", input = PASSWORD + "\n")
                start()
            }
        }
    }
}

/** A network between the phone and the server that breaks off after so many bytes, a set number of times. */
class PoorNetwork(private val to: RealServer, private val after: Long, cuts: Int) : AutoCloseable {
    private val socket = ServerSocket(to.networkPort)
    val left = AtomicInteger(cuts)
    val bytesUp = AtomicLong()

    init {
        thread(isDaemon = true) {
            while (true) {
                val phone = runCatching { socket.accept() }.getOrNull() ?: return@thread
                val server = runCatching { Socket("127.0.0.1", to.port) }.getOrNull()
                if (server == null) {
                    phone.close()
                    continue
                }
                val end = { runCatching { phone.close() }; runCatching { server.close() } }
                thread(isDaemon = true) { runCatching { server.getInputStream().copyTo(phone.getOutputStream()) }; end() }
                thread(isDaemon = true) {
                    runCatching {
                        val buffer = ByteArray(8192)
                        var passed = 0L
                        while (true) {
                            val n = phone.getInputStream().read(buffer)
                            if (n < 0) break
                            server.getOutputStream().write(buffer, 0, n)
                            passed += n
                            bytesUp.addAndGet(n.toLong())
                            if (passed > after && left.getAndUpdate { maxOf(0, it - 1) } > 0) break
                        }
                    }
                    end()
                }
            }
        }
    }

    override fun close() = socket.close()
}
