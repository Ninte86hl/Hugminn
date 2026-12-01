package io.github.ninte86hl.hugminn

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hugminn's own root helper: Hugminn's code, started once as root through the firmware's root service
 * (app_process with Hugminn's APK, the way scrcpy and Shizuku work), then waiting in the background.
 *
 * Why: the firmware service takes only short commands, answers one line and works through everything
 * one after the other – features waited for each other and long commands came back empty. The helper
 * takes any command, answers in full, runs up to [WORKERS] at once and costs nothing while idle.
 *
 * Only Hugminn may talk to it: every connection's user id is checked. It ends itself when Hugminn has
 * not been connected for [IDLE_MS] (e.g. after an update, which starts a new one).
 */
object RootHelper {
    private const val WORKERS = 4
    private const val IDLE_MS = 10 * 60_000L
    const val OP_SHELL: Byte = 1
    const val OP_COCOON: Byte = 2
    const val OP_COCOON_STATS: Byte = 3
    const val OP_COCOON_GAMES: Byte = 4

    // ---------------------------------------------------------------- root side (app_process)

    @JvmStatic
    fun main(args: Array<String>) {
        val name = args[0]
        val uid = args[1].toInt()
        val server = try { LocalServerSocket(name) } catch (t: Throwable) { println("busy: ${t.message}"); return }
        val pool = Executors.newFixedThreadPool(WORKERS)
        val clients = AtomicInteger()
        val lastSeen = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        Thread {
            while (true) {
                Thread.sleep(30_000)
                if (clients.get() == 0 && System.currentTimeMillis() - lastSeen.get() > IDLE_MS) { runCatching { server.close() }; System.exit(0) }
            }
        }.apply { isDaemon = true }.start()
        while (true) {
            val s = try { server.accept() } catch (t: Throwable) { return }
            val peer = runCatching { s.peerCredentials.uid }.getOrDefault(-1)
            if (peer != uid && peer != 0) { runCatching { s.close() }; continue }
            clients.incrementAndGet()
            Thread {
                try { serve(s, pool) } finally { clients.decrementAndGet(); lastSeen.set(System.currentTimeMillis()); runCatching { s.close() } }
            }.start()
        }
    }

    private fun serve(s: LocalSocket, pool: java.util.concurrent.ExecutorService) {
        val input = DataInputStream(s.inputStream.buffered())
        val out = DataOutputStream(s.outputStream.buffered())
        while (true) {
            val id = try { input.readInt() } catch (t: Throwable) { return }
            val op = input.readByte()
            val timeout = input.readInt()
            val payload = ByteArray(input.readInt()).also { input.readFully(it) }
            pool.execute {
                val (code, text) = try {
                    when (op) {
                        OP_SHELL -> shell(String(payload), timeout.toLong())
                        OP_COCOON -> 0 to CocoonDbTool.run(String(payload).lines())
                        OP_COCOON_STATS -> 0 to CocoonDbTool.stats(String(payload).lines())
                        OP_COCOON_GAMES -> 0 to CocoonDbTool.games()
                        else -> -3 to "unknown op"
                    }
                } catch (t: Throwable) { -1 to "${t.javaClass.simpleName}: ${t.message}" }
                val bytes = text.toByteArray()
                synchronized(out) {
                    runCatching { out.writeInt(id); out.writeInt(code); out.writeInt(bytes.size); out.write(bytes); out.flush() }
                }
            }
        }
    }

    private fun shell(cmd: String, timeoutMs: Long): Pair<Int, String> {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        val buf = java.io.ByteArrayOutputStream()
        val reader = Thread {
            runCatching {
                val b = ByteArray(16_384)
                p.inputStream.use { st -> while (true) { val n = st.read(b); if (n < 0) break; if (buf.size() < 8_000_000) buf.write(b, 0, n) } }
            }
        }.apply { start() }
        val done = p.waitFor(timeoutMs.coerceAtLeast(100), TimeUnit.MILLISECONDS)
        if (!done) p.destroyForcibly()
        reader.join(500)
        return (if (done) p.exitValue() else -2) to buf.toString("UTF-8")
    }

    // ---------------------------------------------------------------- app side

    @Volatile private var sock: LocalSocket? = null
    private var out: DataOutputStream? = null
    private val pending = ConcurrentHashMap<Int, CompletableFuture<Pair<Int, String>>>()
    private val ids = AtomicInteger()
    @Volatile private var lastStart = 0L
    @Volatile var note = "nicht gestartet"
        private set

    private fun socketName(ctx: android.content.Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode }.getOrDefault(0L)
        return "hugminn_root_$v"
    }

    /** Connected and ready (cheap, any thread). */
    fun ready() = sock != null

    /** Connects, starting the helper first if needed (background thread only; at most every 30 s). */
    fun ensure(ctx: android.content.Context): Boolean = synchronized(this) {
        if (sock != null) return true
        val name = socketName(ctx)
        if (connect(name)) return true
        if (System.currentTimeMillis() - lastStart < 30_000) return false
        lastStart = System.currentTimeMillis()
        if (!Root.availableViaFirmware()) { note = "kein Root-Dienst"; return false }
        // the long values go into a file next to the scripts: the firmware service takes only short commands
        val dir = File(ctx.filesDir, "root-scripts").apply { mkdirs() }
        File(dir, "helper_args.txt").apply { writeText("${ctx.applicationInfo.sourceDir}\n$name\n${android.os.Process.myUid()}\n"); setReadable(true, false) }
        val sc = Root.script("helperstart", START) ?: run { note = "Skript fehlt"; return false }
        Root.execFirmware(sc, 5_000)
        repeat(30) {
            Thread.sleep(150)
            if (connect(name)) { note = "läuft (gestartet)"; Glyphs.note("root-helfer: gestartet"); return true }
        }
        note = "startet nicht"
        Glyphs.note("root-helfer: startet nicht – weiter über den Root-Dienst der Firmware")
        false
    }

    private fun connect(sockName: String): Boolean {
        val s = LocalSocket()
        return try {
            s.connect(LocalSocketAddress(sockName, LocalSocketAddress.Namespace.ABSTRACT))
            sock = s
            out = DataOutputStream(s.outputStream.buffered())
            val input = DataInputStream(s.inputStream.buffered())
            Thread {
                try {
                    while (true) {
                        val id = input.readInt(); val code = input.readInt()
                        val text = String(ByteArray(input.readInt()).also { input.readFully(it) })
                        pending.remove(id)?.complete(code to text)
                    }
                } catch (t: Throwable) {
                    drop(s)
                }
            }.apply { isDaemon = true; name = "root-helper-reader" }.start()
            if (note != "läuft (gestartet)") note = "läuft"
            true
        } catch (t: Throwable) {
            runCatching { s.close() }
            false
        }
    }

    private fun drop(s: LocalSocket) = synchronized(this) {
        if (sock === s) { sock = null; out = null; note = "Verbindung verloren"; Glyphs.note("root-helfer: Verbindung verloren") }
        runCatching { s.close() }
        pending.values.forEach { it.complete(-4 to "") }
        pending.clear()
    }

    /** Sends one request; null when the helper is not there or does not answer in time. */
    fun call(op: Byte, payload: String, timeoutMs: Long): Pair<Int, String>? {
        val o = out ?: return null
        val s = sock ?: return null
        val id = ids.incrementAndGet()
        val f = CompletableFuture<Pair<Int, String>>()
        pending[id] = f
        val bytes = payload.toByteArray()
        try {
            synchronized(o) { o.writeInt(id); o.writeByte(op.toInt()); o.writeInt(timeoutMs.toInt()); o.writeInt(bytes.size); o.write(bytes); o.flush() }
        } catch (t: Throwable) { pending.remove(id); drop(s); return null }
        return try { f.get(timeoutMs + 1_000, TimeUnit.MILLISECONDS).takeIf { it.first != -4 } } catch (t: Throwable) { pending.remove(id); null }
    }

    /** Root: starts the helper detached from the firmware service's command (it returns at once). */
    private val START = """
A="${'$'}(dirname "${'$'}0")/helper_args.txt"
APK=${'$'}(sed -n 1p "${'$'}A"); N=${'$'}(sed -n 2p "${'$'}A"); U=${'$'}(sed -n 3p "${'$'}A")
CLASSPATH="${'$'}APK" setsid app_process /system/bin io.github.ninte86hl.hugminn.RootHelper "${'$'}N" "${'$'}U" </dev/null >/dev/null 2>&1 &
echo started
""".trimIndent() + "\n"
}
