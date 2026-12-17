package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.local.RobotDao
import ar.edu.dai.robotmonitor.remote.OperationReply
import ar.edu.dai.robotmonitor.remote.RobotApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Único punto de acceso a los datos de la flota y a las operaciones.
 * Room es la fuente de verdad observable; la red solo la actualiza.
 */
class RobotRepository(
    private val api: RobotApi,
    private val dao: RobotDao,
    private val now: () -> Long = System::currentTimeMillis
) {

    /** Flota almacenada localmente. Emite de nuevo cada vez que cambia la tabla. */
    val robots: Flow<List<Robot>> = dao.observarTodos().map { list -> list.map { it.toDomain() } }

    /** Instante de la última consulta exitosa, o null si nunca hubo una. Persistido. */
    val lastSuccessAt: Flow<Long?> = dao.observarUltimaSync()

    /**
     * Consulta la flota completa y reemplaza la local de forma atómica.
     * Ante un error lanza excepción y NO toca los datos guardados.
     */
    suspend fun refresh() {
        val remote = api.obtenerRobots()
        val entities = remote.map { it.toEntity() }
        dao.reemplazarFlota(entities, syncAt = now())
    }

    /** Envía una solicitud de operación. Lanza excepción si no hay respuesta. */
    suspend fun requestOperation(robotId: String): OperationReply = api.solicitarOperacion(robotId)
}
