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
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.remote.RobotDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Estado completo que la UI dibuja. La UI no guarda estado de negocio propio. */
data class RobotUiState(
    val visibleRobots: List<RobotDto> = emptyList(),
    val search: String = "",
    val loading: Boolean = false,
    val message: String = "Sin información",
    val operationResult: String = "Sin solicitudes",
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta"
)

/** Estado interno mutable; la búsqueda vive aparte en SavedStateHandle. */
private data class ScreenData(
    val robots: List<RobotDto> = emptyList(),
    val loading: Boolean = false,
    val message: String = "Sin información",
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

    val uiState: StateFlow<RobotUiState> = combine(data, search) { d, q ->
        RobotUiState(
            visibleRobots = d.robots.filter { it.matches(q) },
            search = q,
            loading = d.loading,
            message = d.message,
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

    fun refresh() {
        if (data.value.loading) return
        data.update { it.copy(loading = true) }
        viewModelScope.launch {
            try {
                val robots = robotRepository.fetchRobots()
                data.update { it.copy(robots = robots, message = "Consulta finalizada") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                data.update { it.copy(message = "Error al consultar la flota") }
            } finally {
                data.update { it.copy(loading = false) }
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

    private fun RobotDto.matches(query: String): Boolean =
        query.isBlank() || name.contains(query, ignoreCase = true) || id.contains(query, ignoreCase = true)

    companion object {
        private const val KEY_SEARCH = "search"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as RobotApp
                RobotViewModel(app.robotRepository, app.operatorRepository, createSavedStateHandle())
            }
        }
    }
}
