package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.mock.OperatorSource
import ar.edu.dai.robotmonitor.remote.ApiClient

/** Resultado de la consulta auxiliar de operador, con su origen explícito. */
data class OperatorInfo(val origin: String, val name: String, val username: String)

/**
 * Consulta auxiliar del directorio ficticio de operadores (GET público o mock según el JSON).
 * No autentica operadores. No hay fallback automático entre orígenes.
 */
class OperatorRepository(private val client: ApiClient) {

    suspend fun fetchOperator(): OperatorInfo {
        val publico = client.operatorSource() == OperatorSource.PUBLIC
        val origen = if (publico) "HTTPS público" else "Mock local"
        val api = if (publico) client.publicOperator else client.mockOperator
        val ficha = api.consultarOperador()
        return OperatorInfo(origen, ficha.name, ficha.username)
    }
}
