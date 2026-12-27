package dev.clintdoes.pocketeditor.engine

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.clintdoes.pocketeditor.core.RATE
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt

/** Records the microphone into a WAV file. */
class Recorder(private val file: File) {
    @Volatile private var on = false
    private var thread: Thread? = null
    /** 0..1, for the meter. */
    var level by mutableFloatStateOf(0f); private set
    var ms by mutableStateOf(0L); private set

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val size = max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * 2)
        val r = runCatching { AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull()
        if (r == null || r.state != AudioRecord.STATE_INITIALIZED) { r?.release(); return false }
        on = true
        thread = Thread({
            RandomAccessFile(file, "rw").use { f ->
                f.setLength(0); f.write(ByteArray(44))
                val b = ShortArray(RATE / 25); val bytes = ByteBuffer.allocate(b.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                var n = 0L
                r.startRecording()
                while (on) {
                    val k = r.read(b, 0, b.size)
                    if (k <= 0) break
                    bytes.clear(); bytes.asShortBuffer().put(b, 0, k); f.write(bytes.array(), 0, k * 2); n += k
                    var s = 0.0; for (i in 0 until k) s += b[i].toDouble() * b[i]
                    level = (sqrt(s / k) / 9000).toFloat().coerceIn(0f, 1f); ms = n * 1000 / RATE
                }
                runCatching { r.stop() }; r.release()
                val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                h.put("RIFF".toByteArray()).putInt((36 + n * 2).toInt()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt((n * 2).toInt())
                f.seek(0); f.write(h.array())
            }
        }, "recorder").apply { start() }
        return true
    }

    /** Finishes the file and returns its length in milliseconds. */
    fun stop(): Long { on = false; thread?.join(2000); thread = null; level = 0f; return ms }
}

/** Plays one short sound at a time, for trying things out. */
object Blip {
    private var t: AudioTrack? = null
    fun play(pcm: ShortArray) {
        stop()
        runCatching {
            t = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build().also { it.write(pcm, 0, pcm.size); it.play() }
        }.onFailure { Log.w(Renderer.TAG, "blip", it) }
    }
    fun stop() { t?.let { runCatching { it.stop() }; it.release() }; t = null }
}

/** The phone's own text to speech, written to a file so it can be edited like any other sound. */
class Speech2File(ctx: Context) {
    var voices by mutableStateOf<List<Pair<Voice, String>>>(emptyList()); private set
    var problem by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    private var end: ((Boolean) -> Unit)? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(ctx) { s ->
            if (s != TextToSpeech.SUCCESS) problem = "This phone has no text to speech. Install Speech Services by Google to get voices." else {
                val all = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet()).filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                val mine = Locale.getDefault().language
                voices = all.groupBy { it.locale }.toList().sortedWith(compareBy({ it.first.language != mine }, { it.first.language != "en" }, { it.first.getDisplayName(Locale.ENGLISH) })).flatMap { (l, v) -> v.sortedBy { it.name }.mapIndexed { i, x -> x to (l.getDisplayCountry(Locale.ENGLISH).ifEmpty { l.getDisplayLanguage(Locale.ENGLISH) } + (if (l.language != "en") " ${l.getDisplayLanguage(Locale.ENGLISH)}" else "") + if (v.size > 1) " ${i + 1}" else "") } }
                if (voices.isEmpty()) problem = "No offline voices are installed. Add some in your phone's text to speech settings."
            }
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = tell(true)
            @Deprecated("Deprecated in Java") override fun onError(id: String?) = tell(false)
            override fun onError(id: String?, code: Int) = tell(false)
            private fun tell(ok: Boolean) { main.post { busy = false; end?.invoke(ok); end = null } }
        })
    }

    private fun set(v: Voice?, speed: Float, pitch: Float) { v?.let { tts.voice = it }; tts.setSpeechRate(speed); tts.setPitch(pitch) }
    fun say(text: String, v: Voice?, speed: Float, pitch: Float) { set(v, speed, pitch); tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "try") }
    fun write(text: String, v: Voice?, speed: Float, pitch: Float, to: File, done: (Boolean) -> Unit) { tts.stop(); set(v, speed, pitch); busy = true; end = done; if (tts.synthesizeToFile(text, Bundle(), to, "file") != TextToSpeech.SUCCESS) { busy = false; end = null; done(false) } }
    fun close() { tts.stop(); tts.shutdown() }
}
