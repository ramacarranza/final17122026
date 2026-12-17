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
import ar.edu.dai.robotmonitor.data.OperatorRepository
import ar.edu.dai.robotmonitor.data.Robot
import ar.edu.dai.robotmonitor.data.RobotRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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

/** Estado completo que la UI dibuja. La UI no guarda estado de negocio propio. */
data class RobotUiState(
    val fleetStatus: FleetStatus = FleetStatus.InitialLoading,
    val visibleRobots: List<Robot> = emptyList(),
    val totalRobots: Int = 0,
    val search: String = "",
    val filter: RobotFilter = RobotFilter.ALL,
    val criticalCount: Int = 0,
    val refreshing: Boolean = false,
    /** Error de la última consulta cuando hay información guardada que se sigue mostrando. */
    val staleDataError: String? = null,
    val lastSuccessAt: Long? = null,
    val operationResult: String = "Sin solicitudes",
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta"
)

/** Estado transitorio en memoria (no persistido). */
private data class ScreenData(
    val refreshing: Boolean = false,
    val refreshError: String? = null,
    val operationResult: String = "Sin solicitudes",
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta"
)

class RobotViewModel(
    private val robotRepository: RobotRepository,
    private val operatorRepository: OperatorRepository,
    private val savedState: SavedStateHandle
) : ViewModel() {

    private val data = MutableStateFlow(ScreenData())
    private val search = savedState.getStateFlow(KEY_SEARCH, "")
    // SavedStateHandle: el filtro sobrevive a rotación y a la recreación del proceso.
    private val filter = savedState.getStateFlow(KEY_FILTER, RobotFilter.ALL)

    val uiState: StateFlow<RobotUiState> = combine(
        robotRepository.robots,          // Room: fuente de verdad
        robotRepository.lastSuccessAt,   // Room: ¿hubo alguna consulta exitosa?
        data,
        search,
        filter
    ) { robots, lastSync, d, q, f ->
        // Se recalcula ante cualquier cambio de la flota (Room), la búsqueda o el filtro.
        val status = when {
            robots.isNotEmpty() -> FleetStatus.Content
            lastSync != null -> FleetStatus.EmptyConfirmed
            d.refreshError != null && !d.refreshing -> FleetStatus.ErrorNoData(d.refreshError)
            else -> FleetStatus.InitialLoading
        }
        val hasStoredInfo = lastSync != null
        RobotUiState(
            fleetStatus = status,
            visibleRobots = robots.filter { it.matches(q) && (f == RobotFilter.ALL || it.isCritical) },
            totalRobots = robots.size,
            search = q,
            filter = f,
            criticalCount = robots.count { it.isCritical },
            refreshing = d.refreshing,
            staleDataError = if (hasStoredInfo) d.refreshError else null,
            lastSuccessAt = lastSync,
            operationResult = d.operationResult,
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

    fun requestOperation(robotId: String) {
        viewModelScope.launch {
            data.update { it.copy(operationResult = "Enviando solicitud...") }
            val text = try {
                val reply = robotRepository.requestOperation(robotId)
                if (reply.accepted) "Solicitud aceptada" else "Solicitud rechazada"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Resultado desconocido (falla de comunicación)"
            }
            data.update { it.copy(operationResult = text) }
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
