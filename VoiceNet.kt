package com.example.bedrocklauncher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import kotlin.math.sqrt

/** G.711 mu-law: squeezes 16-bit audio into 8 bits so voice packets stay small. */
object MuLaw {
    private const val BIAS = 0x84
    private const val CLIP = 32635

    fun encode(sample: Short): Byte {
        var s = sample.toInt()
        val sign = if (s < 0) { s = -s; 0x80 } else 0
        if (s > CLIP) s = CLIP
        s += BIAS
        var exp = 7
        var mask = 0x4000
        while (exp > 0 && (s and mask) == 0) { exp--; mask = mask shr 1 }
        val mant = (s shr (exp + 3)) and 0x0F
        return (sign or (exp shl 4) or mant).inv().toByte()
    }

    fun decode(b: Byte): Short {
        val u = b.toInt().inv() and 0xFF
        val sign = u and 0x80
        val exp = (u shr 4) and 0x07
        val mant = u and 0x0F
        var s = ((mant shl 3) + BIAS) shl exp
        s -= BIAS
        return (if (sign != 0) -s else s).toShort()
    }
}

/**
 * Proximity voice chat over UDP.
 *
 * Phone mic -> mu-law -> UDP -> your voice_server.py -> only players within RADIUS blocks.
 * Incoming audio is played quieter the farther away the speaker is.
 *
 * The game-side module must call setMyPosition(x, y, z) so the server knows who is close to whom.
 * Until a position is known (and callMode is off) nothing is relayed, so nobody is heard by accident.
 */
object VoiceNet {
    const val RADIUS = 32f
    private const val RATE = 16000
    private const val FRAME = 320 // 20 ms of audio
    private const val TYPE_AUDIO = 1
    private const val TYPE_HELLO = 2

    @Volatile
    var running = false
        private set

    /** When on, distance is ignored (everyone is "at 0,0,0"). Both sides need it on to test. */
    @Volatile
    var callMode = false

    /** Mic stays open but nothing is sent while muted. */
    @Volatile
    var muted = false

    @Volatile
    var speaker = true

    private var audioMgr: AudioManager? = null
    private var prevMode = AudioManager.MODE_NORMAL

    /** Speaker (loud, for gaming) or earpiece/headset, like switching a phone call. */
    fun switchSpeaker(on: Boolean) {
        speaker = on
        audioMgr?.isSpeakerphoneOn = on
    }

    @Volatile private var hasPos = false
    @Volatile private var px = 0f
    @Volatile private var py = 0f
    @Volatile private var pz = 0f
    @Volatile private var socket: DatagramSocket? = null

    fun setMyPosition(x: Float, y: Float, z: Float) {
        px = x; py = y; pz = z; hasPos = true
    }

    fun start(ctx: Context, server: String, name: String, group: String, status: (String) -> Unit) {
        if (running) stop()
        running = true
        // Behave like a phone call: voice-call audio mode with echo control
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            prevMode = am.mode
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = speaker
            audioMgr = am
        } catch (_: Exception) {}
        Thread {
            try {
                val parts = server.trim().split(":")
                val host = parts[0]
                val port = parts.getOrNull(1)?.toIntOrNull() ?: 24454
                val addr = InetAddress.getByName(host)
                val sock = DatagramSocket()
                sock.soTimeout = 200
                socket = sock
                status("Voice chat connected to $host:$port")
                Thread { receiveLoop(sock) }.start()
                captureLoop(sock, addr, port, name, group, status)
            } catch (e: Exception) {
                status("Voice error: " + (e.message ?: "unknown"))
                running = false
            }
        }.start()
    }

    fun stop() {
        running = false
        try {
            audioMgr?.let { it.mode = prevMode; it.isSpeakerphoneOn = false }
        } catch (_: Exception) {}
        audioMgr = null
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }

    // ---------------------------------------------------------------- sending

    private fun captureLoop(
        sock: DatagramSocket, addr: InetAddress, port: Int,
        name: String, group: String, status: (String) -> Unit
    ) {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, FRAME * 8)
            )
        } catch (e: Exception) {
            status("Microphone is not allowed")
            running = false
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            status("Microphone could not start")
            running = false
            rec.release()
            return
        }
        rec.startRecording()
        var aec: android.media.audiofx.AcousticEchoCanceler? = null
        var ns: android.media.audiofx.NoiseSuppressor? = null
        try {
            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                aec = android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId)
                aec?.enabled = true
            }
            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                ns = android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)
                ns?.enabled = true
            }
        } catch (_: Exception) {}

        val pcm = ShortArray(FRAME)
        val payload = ByteArray(FRAME)
        var lastSend = 0L
        var lastLoud = 0L
        var talking = false
        try {
            while (running) {
                val n = rec.read(pcm, 0, FRAME)
                if (n <= 0) continue
                val now = System.currentTimeMillis()

                var sum = 0.0
                for (i in 0 until n) sum += pcm[i] * pcm[i].toDouble()
                if (sqrt(sum / n) > 600) lastLoud = now

                val active = !muted && lastLoud != 0L && now - lastLoud < 300
                if (active != talking) { talking = active; VoiceState.setSpeaking(name, talking) }

                if (active) {
                    for (i in 0 until n) payload[i] = MuLaw.encode(pcm[i])
                    send(sock, addr, port, TYPE_AUDIO, name, group, payload, n)
                    lastSend = now
                } else if (now - lastSend > 2000) {
                    // keep-alive so the server knows where we are even when silent
                    send(sock, addr, port, TYPE_HELLO, name, group, payload, 0)
                    lastSend = now
                }
            }
        } finally {
            if (talking) VoiceState.setSpeaking(name, false)
            try { aec?.release(); ns?.release() } catch (_: Exception) {}
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
        }
    }

    private fun send(
        sock: DatagramSocket, addr: InetAddress, port: Int, type: Int,
        name: String, group: String, audio: ByteArray, len: Int
    ) {
        val nb = name.toByteArray(Charsets.UTF_8).take(60).toByteArray()
        val gb = group.toByteArray(Charsets.UTF_8).take(60).toByteArray()
        val buf = ByteBuffer.allocate(1 + 1 + nb.size + 1 + gb.size + 12 + 1 + len)
        buf.put(type.toByte())
        buf.put(nb.size.toByte()); buf.put(nb)
        buf.put(gb.size.toByte()); buf.put(gb)
        if (callMode) { buf.putFloat(0f); buf.putFloat(0f); buf.putFloat(0f) }
        else { buf.putFloat(px); buf.putFloat(py); buf.putFloat(pz) }
        buf.put((if (hasPos || callMode) 1 else 0).toByte())
        buf.put(audio, 0, len)
        try { sock.send(DatagramPacket(buf.array(), buf.position(), addr, port)) } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------- receiving

    private fun receiveLoop(sock: DatagramSocket) {
        val buf = ByteArray(2048)
        val dp = DatagramPacket(buf, buf.size)
        val tracks = HashMap<String, AudioTrack>()
        val lastHeard = HashMap<String, Long>()
        try {
            while (running) {
                try {
                    dp.length = buf.size
                    sock.receive(dp)
                    handle(buf, dp.length, tracks, lastHeard)
                } catch (e: SocketTimeoutException) {
                    // nothing arrived, fall through to the cleanup below
                }
                val now = System.currentTimeMillis()
                for (n in lastHeard.keys.toList()) {
                    if (now - (lastHeard[n] ?: now) > 400) {
                        VoiceState.setSpeaking(n, false)
                        lastHeard.remove(n)
                    }
                }
            }
        } catch (e: Exception) {
            // socket closed
        } finally {
            for (n in lastHeard.keys) VoiceState.setSpeaking(n, false)
            for (t in tracks.values) {
                try { t.stop() } catch (_: Exception) {}
                t.release()
            }
        }
    }

    private fun handle(b: ByteArray, len: Int, tracks: HashMap<String, AudioTrack>, lastHeard: HashMap<String, Long>) {
        try {
            val bb = ByteBuffer.wrap(b, 0, len)
            val type = bb.get().toInt()
            val nl = bb.get().toInt() and 0xFF
            val nameBytes = ByteArray(nl)
            bb.get(nameBytes)
            val gl = bb.get().toInt() and 0xFF
            bb.position(bb.position() + gl)
            val x = bb.getFloat()
            val y = bb.getFloat()
            val z = bb.getFloat()
            val flags = bb.get().toInt()
            if (type != TYPE_AUDIO) return
            val n = bb.remaining()
            if (n <= 0 || (flags and 1) == 0) return
            val name = String(nameBytes, Charsets.UTF_8)

            val gain: Float
            if (callMode) {
                gain = 1f
            } else {
                if (!hasPos) return
                val dx = x - px
                val dy = y - py
                val dz = z - pz
                val d = sqrt(dx * dx + dy * dy + dz * dz)
                if (d > RADIUS) return
                gain = 1f - d / RADIUS
            }

            val pcm = ShortArray(n)
            for (i in 0 until n) pcm[i] = (MuLaw.decode(bb.get()) * gain).toInt().toShort()

            val track = tracks.getOrPut(name) { newTrack() }
            track.write(pcm, 0, n, AudioTrack.WRITE_NON_BLOCKING)
            lastHeard[name] = System.currentTimeMillis()
            VoiceState.seen(name)
            VoiceState.setSpeaking(name, true)
        } catch (e: Exception) {
            // ignore broken packets
        }
    }

    private fun newTrack(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, FRAME * 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        return t
    }
}
