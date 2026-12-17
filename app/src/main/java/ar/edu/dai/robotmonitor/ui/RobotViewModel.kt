package ar.edu.dai.robotmonitor.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ar.edu.dai.robotmonitor.RobotApp
import ar.edu.dai.robotmonitor.data.OperationRules
import ar.edu.dai.robotmonitor.data.OperatorRepository
import ar.edu.dai.robotmonitor.data.Robot
import ar.edu.dai.robotmonitor.data.RobotRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException

/** Situación de la flota que la UI debe distinguir. */
sealed interface FleetStatus {
    /** Todavía no hay datos guardados ni confirmación; se está consultando. */
    data object InitialLoading : FleetStatus
    /** Una consulta exitosa devolvió una lista vacía: la flota está vacía. */
    data object EmptyConfirmed : FleetStatus
    /** Falló la consulta y no hay ninguna información válida guardada. */
    data class ErrorNoData(val error: String) : FleetStatus
    /** Hay datos guardados (puede convivir con un error de la última consulta). */
    data object Content : FleetStatus
}

/** Filtro de la lista: todos los robots o solo los críticos. */
enum class RobotFilter { ALL, CRITICAL }

/** Estado de la última solicitud de operación de un robot. */
sealed interface RequestState {
    /** Enviada, sin respuesta todavía. Bloquea nuevas solicitudes para ese robot. */
    data object InProgress : RequestState
    /** El gateway aceptó la solicitud. NO demuestra que el robot la haya ejecutado. */
    data class Accepted(val detail: String) : RequestState
    /** El gateway rechazó explícitamente la solicitud. */
    data class Rejected(val detail: String) : RequestState
    /** Falla de comunicación: no se sabe si llegó ni si se aceptó. No se reenvía automáticamente. */
    data class Unknown(val error: String) : RequestState
}

/** Un robot tal como lo dibuja la UI, con la validación ya resuelta. */
data class RobotItem(
    val robot: Robot,
    val telemetryAgeSeconds: Long,
    /** Motivo por el que no se puede solicitar; null si se puede. */
    val blockReason: String?,
    val request: RequestState?
) {
    val canRequest: Boolean get() = blockReason == null
}

/** Estado completo que la UI dibuja. La UI no guarda estado de negocio propio. */
data class RobotUiState(
    val fleetStatus: FleetStatus = FleetStatus.InitialLoading,
    val visibleRobots: List<RobotItem> = emptyList(),
    val totalRobots: Int = 0,
    val search: String = "",
    val filter: RobotFilter = RobotFilter.ALL,
    val criticalCount: Int = 0,
    val refreshing: Boolean = false,
    /** Error de la última consulta cuando hay información guardada que se sigue mostrando. */
    val staleDataError: String? = null,
    val lastSuccessAt: Long? = null,
    /** Aviso de la última acción descartada por la validación del ViewModel. */
    val actionMessage: String? = null,
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta"
)

/** Estado transitorio en memoria (no persistido; vive mientras viva el ViewModel). */
private data class ScreenData(
    val refreshing: Boolean = false,
    val refreshError: String? = null,
    val requests: Map<String, RequestState> = emptyMap(),
    val actionMessage: String? = null,
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta"
)

class RobotViewModel(
    private val robotRepository: RobotRepository,
    private val operatorRepository: OperatorRepository,
    private val savedState: SavedStateHandle,
    private val now: () -> Long = System::currentTimeMillis
) : ViewModel() {

    private val data = MutableStateFlow(ScreenData())
    private val search = savedState.getStateFlow(KEY_SEARCH, "")
    // SavedStateHandle: el filtro sobrevive a rotación y a la recreación del proceso.
    private val filter = savedState.getStateFlow(KEY_FILTER, RobotFilter.ALL)

    /** Última flota conocida (Room), para validar al procesar una acción. */
    private val fleet: StateFlow<List<Robot>> =
        robotRepository.robots.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Reloj de 1 s: la antigüedad de la telemetría cambia aunque no lleguen datos nuevos. */
    private val clock: Flow<Long> = flow {
        while (true) {
            emit(now())
            delay(1_000)
        }
    }

    private val sources = combine(fleet, robotRepository.lastSuccessAt, data) { robots, lastSync, d ->
        Triple(robots, lastSync, d)
    }

    val uiState: StateFlow<RobotUiState> = combine(sources, search, filter, clock) { src, q, f, t ->
        // Se recalcula ante cambios de la flota (Room), búsqueda, filtro, solicitudes o el paso del tiempo.
        val (robots, lastSync, d) = src
        val status = when {
            robots.isNotEmpty() -> FleetStatus.Content
            lastSync != null -> FleetStatus.EmptyConfirmed
            d.refreshError != null && !d.refreshing -> FleetStatus.ErrorNoData(d.refreshError)
            else -> FleetStatus.InitialLoading
        }
        RobotUiState(
            fleetStatus = status,
            visibleRobots = robots
                .filter { it.matches(q) && (f == RobotFilter.ALL || it.isCritical) }
                .map { it.toItem(t, d.requests[it.id]) },
            totalRobots = robots.size,
            search = q,
            filter = f,
            criticalCount = robots.count { it.isCritical },
            refreshing = d.refreshing,
            staleDataError = if (lastSync != null) d.refreshError else null,
            lastSuccessAt = lastSync,
            actionMessage = d.actionMessage,
            operatorLoading = d.operatorLoading,
            operatorMessage = d.operatorMessage
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RobotUiState())

    init {
        // Carga inicial controlada: una sola vez por ViewModel, no por recomposición ni rotación.
        refresh()
    }

    fun onSearchChange(text: String) {
        savedState[KEY_SEARCH] = text
    }

    fun onFilterChange(value: RobotFilter) {
        savedState[KEY_FILTER] = value
    }

    fun refresh() {
        if (data.value.refreshing) return
        data.update { it.copy(refreshing = true, refreshError = null) }
        viewModelScope.launch {
            try {
                robotRepository.refresh()
                data.update { it.copy(refreshing = false, refreshError = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Room no se toca: la última información válida se conserva.
                data.update { it.copy(refreshing = false, refreshError = describe(e)) }
            }
        }
    }

    /**
     * Procesa la acción "solicitar operación". Valida de nuevo aquí (no solo en el botón):
     * el estado pudo cambiar entre el dibujo y el toque, o la acción pudo llegar dos veces.
     * Se ejecuta en el hilo principal, así que verificar y marcar InProgress es atómico.
     */
    fun requestOperation(robotId: String) {
        val robot = fleet.value.firstOrNull { it.id == robotId }
        if (robot == null) {
            data.update { it.copy(actionMessage = "No se envió: el robot $robotId ya no está en la flota") }
            return
        }
        val inProgress = data.value.requests[robotId] == RequestState.InProgress
        val reason = OperationRules.blockReason(robot, now(), inProgress)
        if (reason != null) {
            data.update { it.copy(actionMessage = "No se envió la solicitud para $robotId: $reason") }
            return
        }
        data.update {
            it.copy(requests = it.requests + (robotId to RequestState.InProgress), actionMessage = null)
        }
        viewModelScope.launch {
            val result = try {
                val reply = robotRepository.requestOperation(robotId)
                if (reply.accepted) RequestState.Accepted(reply.detail) else RequestState.Rejected(reply.detail)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Sin respuesta: el resultado es desconocido. No se reintenta automáticamente.
                RequestState.Unknown(describe(e))
            }
            data.update { it.copy(requests = it.requests + (robotId to result)) }
        }
    }

    fun consultOperator() {
        if (data.value.operatorLoading) return
        data.update { it.copy(operatorLoading = true, operatorMessage = "Consultando operador...") }
        viewModelScope.launch {
            val text = try {
                val info = operatorRepository.fetchOperator()
                "${info.origin}: ${info.name} (${info.username})"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "No se pudo consultar el operador."
            }
            data.update { it.copy(operatorLoading = false, operatorMessage = text) }
        }
    }

    private fun Robot.toItem(now: Long, request: RequestState?) = RobotItem(
        robot = this,
        telemetryAgeSeconds = OperationRules.telemetryAgeMs(this, now) / 1000,
        blockReason = OperationRules.blockReason(this, now, request == RequestState.InProgress),
        request = request
    )

    private fun describe(e: Exception): String = when (e) {
        is HttpException -> "Error HTTP ${e.code()}"
        is SocketTimeoutException -> "Tiempo de espera agotado"
        is IOException -> "Falla de comunicación"
        else -> "Respuesta inválida"
    }

    private fun Robot.matches(query: String): Boolean =
        query.isBlank() || name.contains(query, ignoreCase = true) || id.contains(query, ignoreCase = true)

    companion object {
        private const val KEY_SEARCH = "search"
        private const val KEY_FILTER = "filter"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as RobotApp
                RobotViewModel(app.robotRepository, app.operatorRepository, createSavedStateHandle())
            }
        }
    }
}
