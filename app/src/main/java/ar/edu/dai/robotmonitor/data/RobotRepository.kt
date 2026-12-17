package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.remote.OperationReply
import ar.edu.dai.robotmonitor.remote.RobotApi
import ar.edu.dai.robotmonitor.remote.RobotDto

/**
 * Único punto de acceso a los datos de la flota y a las operaciones.
 * La UI y el ViewModel no conocen Retrofit.
 */
class RobotRepository(private val api: RobotApi) {

    /** Consulta la representación completa de la flota. Lanza excepción ante fallas de comunicación. */
    suspend fun fetchRobots(): List<RobotDto> = api.obtenerRobots()

    /** Envía una solicitud de operación. Lanza excepción si no hay respuesta. */
    suspend fun requestOperation(robotId: String): OperationReply = api.solicitarOperacion(robotId)
}
