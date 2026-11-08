package dev.sherry.xhide.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import dev.sherry.xhide.BuildConfig

/**
 * The module's own process cannot read WeChat's MMKV or log directory, so activation is proven by a
 * live round trip: the app broadcasts a nonce-tagged PING into WeChat and whichever injected process
 * is alive echoes the nonce back in a PONG. The nonce keeps a foreign app from forging a positive
 * answer; no answer means WeChat is not running or the module is not injected.
 */
object ActivationProbe {
    const val ACTION_PING = "dev.sherry.xhide.PING"
    const val ACTION_PONG = "dev.sherry.xhide.PONG"
    internal const val EXTRA_NONCE = "nonce"
    internal const val EXTRA_PROCESS = "process"

    data class Pong(val process: String, val stamp: Long)

    var lastPong by mutableStateOf<Pong?>(null)
        private set

    var checking by mutableStateOf(false)
        private set

    // The first probe of a cold start often gets its PONG back AFTER the 2s timeout (receiver
    // dispatch is still warming up), and a single-slot nonce then throws that answer away: the chip
    // showed 未激活 until a second tap happened to land in time. Keep the last nonce valid too.
    private var pendingNonces = listOf<String>()
    private var pongThisRound = false

    fun request(context: Context) {
        val nonce = java.util.UUID.randomUUID().toString()
        pendingNonces = (listOf(nonce) + pendingNonces).take(2)
        pongThisRound = false
        checking = true
        android.util.Log.i("xhide/App", "PING sent nonce=${nonce.take(8)}")
        context.sendBroadcast(Intent(ACTION_PING).setPackage(HostPackage).putExtra(EXTRA_NONCE, nonce))
    }

    /** The chip's own timeout: a silent WeChat (not running / not injected) must not hang 检测中. */
    fun markTimeout() {
        checking = false
        if (!pongThisRound) lastPong = null
    }

    internal fun acceptPong(nonce: String, process: String) {
        if (nonce !in pendingNonces) return
        android.util.Log.i("xhide/App", "PONG accepted from process=$process")
        pongThisRound = true
        checking = false
        lastPong = Pong(process, System.currentTimeMillis())
    }

    /** Host side: every injected process answers, so a live :push alone still proves activation. */
    fun installResponder(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action != ACTION_PING) return
                val nonce = intent.getStringExtra(EXTRA_NONCE) ?: return
                android.util.Log.i("xhide/App", "responder answering from ${ProcessType.currentName}")
                c.sendBroadcast(
                    Intent(ACTION_PONG)
                        .setPackage(BuildConfig.APPLICATION_ID)
                        .putExtra(EXTRA_NONCE, nonce)
                        .putExtra(EXTRA_PROCESS, ProcessType.currentName)
                )
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_PING), ContextCompat.RECEIVER_EXPORTED)
    }
}

class ActivationReportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ActivationProbe.ACTION_PONG) return
        val nonce = intent.getStringExtra(ActivationProbe.EXTRA_NONCE) ?: return
        ActivationProbe.acceptPong(nonce, intent.getStringExtra(ActivationProbe.EXTRA_PROCESS) ?: "?")
    }
}