package app.video1.tv

import android.content.Context
import android.opengl.EGL14
import android.os.Build
import android.view.Display
import android.view.WindowManager
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import kotlin.concurrent.thread

object DiagState {
    var decoder: String = "(not playing)"
    var format: String = ""
    var dropped: Int = 0
    var lastError: String = "(none)"
    var shaderMode: String = "CLEAN - SDR render"
    var internalRes: String = "720p cap"
    @Volatile var frameMs: Float = 0f
    @Volatile var audioSyncMs: Int = 50
}

object Diag {
    fun text(context: Context): String {
        val sb = StringBuilder()
        sb.appendLine("VIDEO 1 DIAGNOSTICS")
        sb.appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABIS: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        try {
            val wm = context.getSystemService(WindowManager::class.java)
            @Suppress("DEPRECATION") val d: Display? = wm?.defaultDisplay
            if (d != null) {
                sb.appendLine("Display: ${d.mode.physicalWidth}x${d.mode.physicalHeight} @ ${d.mode.refreshRate}Hz")
                val hdr = d.hdrCapabilities
                sb.appendLine("HDR types: ${hdr?.supportedHdrTypes?.joinToString(",") ?: "none"}")
                sb.appendLine("HDR luminance max/min: ${hdr?.desiredMaxLuminance}/${hdr?.desiredMinLuminance}")
            }
        } catch (e: Exception) { sb.appendLine("Display: error ${e.message}") }
        sb.appendLine("EGL extensions: ${eglExtensions()}")
        sb.appendLine("Shader: ${DiagState.shaderMode}, internal ${DiagState.internalRes}")
        sb.appendLine("Decoder: ${DiagState.decoder}")
        sb.appendLine("Format: ${DiagState.format}")
        sb.appendLine("Dropped frames: ${DiagState.dropped}")
        sb.appendLine("CRT frame submit: ${"%.2f".format(DiagState.frameMs)} ms avg")
        sb.appendLine("Audio sync offset: ${DiagState.audioSyncMs} ms (positive delays audio)")
        sb.appendLine("Last error: ${DiagState.lastError}")
        sb.appendLine("LAN log export: ${lanAddress()}")
        return sb.toString()
    }
    private fun eglExtensions(): String {
        return try {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(display, version, 0, version, 1)
            val ext = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS) ?: "(none)"
            EGL14.eglTerminate(display)
            ext
        } catch (e: Exception) { "error ${e.message}" }
    }
    fun lanAddress(): String {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val addrs = ifaces.nextElement().inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress) return "http://${a.hostAddress}:8734/"
                }
            }
            "(no LAN address)"
        } catch (e: Exception) { "(no LAN address)" }
    }
}

class LanServer(private val context: Context) {
    @Volatile private var running = false
    private var socket: ServerSocket? = null
    fun start() {
        if (running) return
        running = true
        thread(isDaemon = true) {
            try {
                val ss = ServerSocket(8734); socket = ss
                while (running) {
                    val client = ss.accept()
                    thread(isDaemon = true) {
                        try {
                            val body = Diag.text(context) + "\n--- LOG ---\n" + LogRing.text() +
                                "\n--- CRASH ---\n" + LogRing.crashText(context)
                            val bytes = body.toByteArray()
                            val head = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n" +
                                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            client.getOutputStream().write(head.toByteArray())
                            client.getOutputStream().write(bytes)
                            client.close()
                        } catch (e: Exception) { }
                    }
                }
            } catch (e: Exception) { LogRing.add("LAN server: ${e.message}") }
        }
    }
    fun stop() {
        running = false
        try { socket?.close() } catch (e: Exception) { }
    }
}
