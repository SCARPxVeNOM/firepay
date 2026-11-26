package com.firepay.app.ai

import android.os.SystemClock
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.InferenceSource
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.ai
import com.google.firebase.ai.ondevice.DownloadStatus
import com.google.firebase.ai.ondevice.FirebaseAIOnDevice
import com.google.firebase.ai.ondevice.OnDeviceModelStatus
import com.google.firebase.ai.type.GenerateObjectResponse
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Where a piece of work actually ran. RULES = deterministic local code, no model. */
enum class Engine { ON_DEVICE, IN_CLOUD, RULES }

enum class Task(val label: String) {
    PARSE("Read the bill"),
    RISK("Safety check"),
    RECEIPT("Bill photo"),
}

data class AiEvent(
    val id: Long,
    val task: Task,
    val engine: Engine,
    val ms: Long,
    val at: Long,
    val ok: Boolean,
    val detail: String? = null,
)

data class Timed<T>(val value: T, val engine: Engine, val ms: Long)

/** Activity log behind the "On this phone · 212 ms" chips and the Khata tab's "Where the AI ran" list. */
object AiLog {
    private val _events = MutableStateFlow<List<AiEvent>>(emptyList())
    val events: StateFlow<List<AiEvent>> = _events.asStateFlow()
    private var nextId = 1L

    fun record(task: Task, engine: Engine, ms: Long, ok: Boolean, detail: String? = null) {
        val e = AiEvent(nextId++, task, engine, ms, System.currentTimeMillis(), ok, detail)
        _events.update { (listOf(e) + it).take(50) }
    }
}

sealed interface DeviceModel {
    data object Checking : DeviceModel
    data object Unavailable : DeviceModel
    data object Downloadable : DeviceModel
    data class Downloading(val bytes: Long, val total: Long) : DeviceModel
    data object Available : DeviceModel
}

@OptIn(PublicPreviewAPI::class)
object Hybrid {
    private val ai by lazy {
        // Limited-use App Check tokens: each request carries a fresh token, so a captured one can't be replayed.
        Firebase.ai(backend = GenerativeBackend.googleAI(), useLimitedUseAppCheckTokens = true)
    }

    private val _device = MutableStateFlow<DeviceModel>(DeviceModel.Checking)
    val device: StateFlow<DeviceModel> = _device.asStateFlow()

    fun model(mode: InferenceMode, cloudModel: String, system: String, timeoutMs: Long = 25_000, maxOutputTokens: Int = 256): GenerativeModel =
        ai.generativeModel(
            modelName = cloudModel,
            generationConfig = generationConfig { temperature = 0.1f },
            systemInstruction = content { text(system) },
            requestOptions = RequestOptions(timeoutMs),
            onDeviceConfig = OnDeviceConfig(mode = mode, maxOutputTokens = maxOutputTokens),
        )

    /** Gemini Nano is managed by AICore and shared across apps; check whether this phone has it. */
    suspend fun refreshDeviceStatus() {
        _device.value = try {
            when (FirebaseAIOnDevice.checkStatus()) {
                OnDeviceModelStatus.AVAILABLE -> DeviceModel.Available
                OnDeviceModelStatus.DOWNLOADABLE -> DeviceModel.Downloadable
                OnDeviceModelStatus.DOWNLOADING -> DeviceModel.Downloading(0, 0)
                else -> DeviceModel.Unavailable
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DeviceModel.Unavailable
        }
    }

    /** The SDK never downloads on its own; the user starts it from the status strip. */
    suspend fun downloadDeviceModel() {
        var total = 0L
        try {
            FirebaseAIOnDevice.download().collect { s ->
                when (s) {
                    is DownloadStatus.DownloadStarted -> {
                        total = s.bytesToDownload
                        _device.value = DeviceModel.Downloading(0, total)
                    }
                    is DownloadStatus.DownloadInProgress -> _device.value = DeviceModel.Downloading(s.totalBytesDownloaded, total)
                    is DownloadStatus.DownloadCompleted -> _device.value = DeviceModel.Available
                    is DownloadStatus.DownloadFailed -> _device.value = DeviceModel.Downloadable
                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            refreshDeviceStatus()
        }
    }

    /**
     * Run a structured-output request, timing it and recording which engine served it.
     * The SDK reports inferenceSource on every hybrid response.
     */
    suspend fun <T : Any> timed(task: Task, failedOn: Engine, detail: String? = null, call: suspend () -> GenerateObjectResponse<T>): Timed<T> {
        val t0 = SystemClock.elapsedRealtime()
        try {
            val r = call()
            val ms = SystemClock.elapsedRealtime() - t0
            val engine = if (r.response.inferenceSource == InferenceSource.ON_DEVICE) Engine.ON_DEVICE else Engine.IN_CLOUD
            val value = r.getObject(0) ?: error("The model returned no answer")
            AiLog.record(task, engine, ms, ok = true, detail = detail)
            return Timed(value, engine, ms)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AiLog.record(task, failedOn, SystemClock.elapsedRealtime() - t0, ok = false, detail = e.message?.take(120))
            throw e
        }
    }

    /** Time a deterministic local step so it shows up in the same activity log. */
    inline fun <T> rules(task: Task, detail: String, block: () -> T): Timed<T> {
        val t0 = SystemClock.elapsedRealtime()
        val value = block()
        val ms = maxOf(1, SystemClock.elapsedRealtime() - t0)
        AiLog.record(task, Engine.RULES, ms, ok = true, detail = detail)
        return Timed(value, Engine.RULES, ms)
    }
}
