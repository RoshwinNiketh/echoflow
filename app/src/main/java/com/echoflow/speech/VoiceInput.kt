package com.echoflow.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.*

/** Push-to-talk only. Recognition never launches automation. Activity owns and destroys this adapter. */
class VoiceInput(private val context: Context, private val transcript: (String) -> Unit,
    private val status: (String) -> Unit) {
    private var recognizer: SpeechRecognizer? = null
    private var generation = 0L
    fun start() {
        stop(); val ticket = generation
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { status("Speech recognition unavailable; type your command"); return }
        val r = if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (ticket == generation) status("Listening…") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { if (ticket == generation) status("Recognizing…") }
            override fun onError(error: Int) { if (ticket == generation) { status("Voice input failed ($error). Type or try again."); stop() } }
            override fun onResults(results: Bundle?) {
                if (ticket != generation) return
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!text.isNullOrBlank()) transcript(text.take(500)) else status("No transcript received")
                stop()
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        try { r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }) } catch (_: RuntimeException) { stop(); status("Voice input unavailable; type your command") }
    }
    fun stop() { generation++; recognizer?.cancel(); recognizer?.destroy(); recognizer = null }
}
