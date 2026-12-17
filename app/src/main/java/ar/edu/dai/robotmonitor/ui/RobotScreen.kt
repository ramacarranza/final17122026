package ar.edu.dai.robotmonitor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.FilterChip
import ar.edu.dai.robotmonitor.data.Robot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Punto de entrada con ViewModel: recolecta el estado respetando el ciclo de vida. */
@Composable
fun RobotRoute(viewModel: RobotViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    RobotScreen(
        state = state,
        onSearchChange = viewModel::onSearchChange,
        onFilterChange = viewModel::onFilterChange,
        onRefresh = viewModel::refresh,
        onRequestOperation = viewModel::requestOperation,
        onConsultOperator = viewModel::consultOperator
    )
}

/** Pantalla sin estado de negocio: dibuja [state] y comunica acciones. */
@Composable
fun RobotScreen(
    state: RobotUiState,
    onSearchChange: (String) -> Unit,
    onFilterChange: (RobotFilter) -> Unit,
    onRefresh: () -> Unit,
    onRequestOperation: (String) -> Unit,
    onConsultOperator: () -> Unit
) {
    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Robot Operations Monitor", style = MaterialTheme.typography.headlineSmall)
                Text("DAI · Proyecto base", style = MaterialTheme.typography.labelMedium)
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Operador", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = onConsultOperator, enabled = !state.operatorLoading) {
                            Text("Consultar operador")
                        }
                        if (state.operatorLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(state.operatorMessage, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = state.search, onValueChange = onSearchChange,
                    label = { Text("Buscar por nombre o ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.filter == RobotFilter.ALL,
                        onClick = { onFilterChange(RobotFilter.ALL) },
                        label = { Text("Todos (${state.totalRobots})") }
                    )
                    FilterChip(
                        selected = state.filter == RobotFilter.CRITICAL,
                        onClick = { onFilterChange(RobotFilter.CRITICAL) },
                        label = { Text("Críticos (${state.criticalCount})") }
                    )
                }
            }
            item {
                Button(onClick = onRefresh, enabled = !state.refreshing, modifier = Modifier.fillMaxWidth()) {
                    Text("Actualizar")
                }
                if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(lastSyncText(state.lastSuccessAt), style = MaterialTheme.typography.bodySmall)
            }
            state.actionMessage?.let { msg ->
                item { StatusCard(title = "Solicitud no enviada", body = msg, error = true) }
            }
            state.staleDataError?.let { error ->
                item {
                    StatusCard(
                        title = "No se pudo actualizar: $error",
                        body = "Se muestra la última información válida guardada.",
                        error = true
                    )
                }
            }
            when (val status = state.fleetStatus) {
                FleetStatus.InitialLoading -> item {
                    StatusCard("Cargando flota…", "Consultando por primera vez.")
                }
                FleetStatus.EmptyConfirmed -> item {
                    StatusCard("Flota vacía", "La última consulta exitosa confirmó que no hay robots.")
                }
                is FleetStatus.ErrorNoData -> item {
                    StatusCard(
                        "Error: ${status.error}",
                        "No hay información guardada. Probá con Actualizar.",
                        error = true
                    )
                }
                FleetStatus.Content -> {
                    item {
                        Text(
                            "Robots: ${state.visibleRobots.size} de ${state.totalRobots}",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    if (state.visibleRobots.isEmpty()) item {
                        Text(
                            if (state.filter == RobotFilter.CRITICAL && state.search.isBlank())
                                "No hay robots en condición crítica."
                            else "Ningún robot coincide con la búsqueda."
                        )
                    }
                    items(state.visibleRobots, key = { it.robot.id }) { item ->
                        RobotCard(item, onOperation = { onRequestOperation(item.robot.id) })
                    }
                }
            }
        }
    }
}

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

private fun lastSyncText(lastSuccessAt: Long?): String =
    if (lastSuccessAt == null) "Sin consultas exitosas"
    else "Última actualización exitosa: ${timeFormat.format(Date(lastSuccessAt))}"

@Composable
private fun StatusCard(title: String, body: String, error: Boolean = false) {
    val colors = if (error) CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer
    ) else CardDefaults.cardColors()
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RobotCard(item: RobotItem, onOperation: () -> Unit) {
    val robot = item.robot
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${robot.id} · ${robot.name}", style = MaterialTheme.typography.titleMedium)
            if (robot.isCritical) {
                Text(
                    "⚠ CRÍTICO: " + listOfNotNull(
                        "estado ERROR".takeIf { robot.status == Robot.STATUS_ERROR },
                        "batería < ${Robot.CRITICAL_BATTERY}%".takeIf { robot.battery < Robot.CRITICAL_BATTERY }
                    ).joinToString(" y "),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelLarge
                )
            }
            Text("Sector: ${robot.sector}")
            Text("Batería: ${robot.battery}% · Estado: ${robot.status}")
            LinearProgressIndicator(
                progress = { (robot.battery / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            Text("Antigüedad de telemetría: ${item.telemetryAgeSeconds} s", style = MaterialTheme.typography.bodySmall)
            Button(onClick = onOperation, enabled = item.canRequest, modifier = Modifier.fillMaxWidth()) {
                Text("Solicitar operación")
            }
            // Motivo visible cuando no se permite solicitar (salvo "en curso", que se muestra abajo).
            if (item.blockReason != null && item.request != RequestState.InProgress) {
                Text("No disponible: ${item.blockReason}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            item.request?.let { RequestStatus(it) }
        }
    }
}

@Composable
private fun RequestStatus(request: RequestState) {
    val (title, detail, color) = when (request) {
        RequestState.InProgress -> Triple(
            "Solicitud en curso…", "Esperando respuesta del gateway.", MaterialTheme.colorScheme.primary)
        is RequestState.Accepted -> Triple(
            "Solicitud aceptada", "${request.detail}. La aceptación no confirma la ejecución física.",
            Color(0xFF1B6E3A))
        is RequestState.Rejected -> Triple(
            "Solicitud rechazada", request.detail, MaterialTheme.colorScheme.error)
        is RequestState.Unknown -> Triple(
            "Resultado desconocido",
            "${request.error}. No se sabe si el gateway la recibió; no se reenvía automáticamente.",
            Color(0xFF8A5A00))
    }
    if (request == RequestState.InProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
    Text(title, style = MaterialTheme.typography.titleSmall, color = color)
    Text(detail, style = MaterialTheme.typography.bodySmall)
}
