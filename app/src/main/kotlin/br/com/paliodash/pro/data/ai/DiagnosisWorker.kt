package br.com.paliodash.pro.data.ai

import android.content.Context
import androidx.work.*
import br.com.paliodash.pro.PalioDashApp
import br.com.paliodash.pro.data.local.PalioDao
import br.com.paliodash.pro.domain.FactoryVehicle
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException

internal class DiagnosisQueue(
    private val context: Context,
    private val dao: PalioDao,
    val keys: ApiKeyStore,
) {
    private val scheduler get() = WorkManager.getInstance(context)

    private val preferences = context.getSharedPreferences("diagnosis_delivery", Context.MODE_PRIVATE)
    private val automatic = MutableStateFlow(preferences.getBoolean("automatic", false))
    val automaticSending = automatic.asStateFlow()

    suspend fun setAutomatic(enabled: Boolean) {
        preferences.edit().putBoolean("automatic", enabled).apply()
        automatic.value = enabled
        if (enabled) resume() else withContext(Dispatchers.IO) { scheduler.cancelAllWorkByTag(AUTOMATIC_TAG) }
    }

    fun authorizedKey(manual: Boolean): String? =
        if (manual || automatic.value) keys.read() else null

    suspend fun enqueue(id: String, manual: Boolean = false) = withContext(Dispatchers.IO) {
        if (authorizedKey(manual) == null) return@withContext
        val builder = OneTimeWorkRequestBuilder<DiagnosisWorker>()
            .setInputData(workDataOf("diagnosis" to id, "manual" to manual))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        if (!manual) builder.addTag(AUTOMATIC_TAG)
        val work = builder.build()
        val kind = if (manual) "manual" else "automatic"
        scheduler.enqueueUniqueWork("diagnosis-$kind-$id", ExistingWorkPolicy.KEEP, work)
    }

    suspend fun resume() = withContext(Dispatchers.IO) {
        if (authorizedKey(manual = false) != null) dao.pending().forEach { enqueue(it) }
    }

    private companion object {
        const val AUTOMATIC_TAG = "diagnosis-automatic"
    }
}

class DiagnosisWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private companion object {
        val requestGate = Mutex()
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val monitor = (applicationContext as PalioDashApp).monitor
        val dao = monitor.database.dao()
        val id = inputData.getString("diagnosis") ?: return@withContext Result.failure()
        val row = dao.diagnosis(id) ?: return@withContext Result.success()
        if (row.status != "PENDING_ANALYSIS") return@withContext Result.success()
        val manual = inputData.getBoolean("manual", false)
        val vehicle = FactoryVehicle.byId(row.vehicleId) ?: return@withContext Result.failure()
        suspend fun fail(message: String): Result {
            dao.completeDiagnosis(id, "FAILED", null, message)
            return Result.failure()
        }
        suspend fun retry(message: String): Result =
            if (runAttemptCount < 5) Result.retry() else fail(message)
        requestGate.withLock {
            if (dao.diagnosis(id)?.status != "PENDING_ANALYSIS") return@withLock Result.success()
            val key = monitor.diagnosisQueue.authorizedKey(manual) ?: return@withLock Result.success()
            try {
                val input = diagnosticJson.decodeFromString<DiagnosisInput>(row.inputJson)
                val (output, cache) = monitor.anthropic.analyze(vehicle, input, key)
                dao.completeDiagnosis(id, "COMPLETE", diagnosticJson.encodeToString(StructuredDiagnosis.serializer(), output),
                    null, cache)
                DiagnosisNotification.show(applicationContext, row.id, output)
                Result.success()
            } catch (error: HttpException) {
                when (error.code()) {
                    408, 429, 500, 502, 503, 504, 529 -> retry("Serviço temporariamente indisponível. Tente novamente.")
                    401, 403 -> fail("A API recusou a chave ou a permissão do modelo. Confira a configuração.")
                    402 -> fail("Confira o saldo ou faturamento da API.")
                    else -> fail("A API recusou a solicitação (HTTP ${error.code()}).")
                }
            } catch (_: IOException) {
                retry("Falha de comunicação. Tente novamente quando a conexão estiver disponível.")
            } catch (_: IllegalArgumentException) {
                fail("Resposta inválida ou incompleta da API. O resumo local foi preservado.")
            }
        }
    }
}
