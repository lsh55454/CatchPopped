package com.mochigalbi.catchpopped.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The only choices left are which model files to use. Recording, denoising, Whisper and
 * opening the recorder from Bixby are fixed parts of the pipeline.
 */
class AppSettings private constructor(private val prefs: SharedPreferences) {

    /** File name of the Whisper model in [com.mochigalbi.catchpopped.models.ModelFiles]. */
    private val _whisperModel = MutableStateFlow(prefs.getString(KEY_WHISPER_MODEL, null))
    val whisperModel: StateFlow<String?> = _whisperModel.asStateFlow()

    fun setWhisperModel(name: String?) {
        prefs.edit().putString(KEY_WHISPER_MODEL, name).apply()
        _whisperModel.value = name
    }

    /**
     * File name of the document LLM in [com.mochigalbi.catchpopped.models.ModelFiles].
     * When set, a document is written automatically after each transcription.
     */
    private val _llmModel = MutableStateFlow(prefs.getString(KEY_LLM_MODEL, null))
    val llmModel: StateFlow<String?> = _llmModel.asStateFlow()

    fun setLlmModel(name: String?) {
        prefs.edit().putString(KEY_LLM_MODEL, name).apply()
        _llmModel.value = name
    }

    /** Package that last opened the app, shown in the settings to check the Bixby rule. Not saved. */
    val lastLaunchSource = MutableStateFlow<String?>(null)

    companion object {
        private const val KEY_WHISPER_MODEL = "whisper_model"
        private const val KEY_LLM_MODEL = "llm_model"

        @Volatile
        private var instance: AppSettings? = null

        fun get(context: Context): AppSettings =
            instance ?: synchronized(this) {
                instance ?: AppSettings(
                    context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                ).also { instance = it }
            }
    }
}
