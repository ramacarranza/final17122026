package ar.edu.dai.robotmonitor

import android.app.Application
import ar.edu.dai.robotmonitor.data.OperatorRepository
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.local.RobotDatabase
import ar.edu.dai.robotmonitor.mock.MockSettings
import ar.edu.dai.robotmonitor.remote.ApiClient

/** Contenedor manual de dependencias: una sola instancia por proceso. */
class RobotApp : Application() {
    private val client by lazy { ApiClient(MockSettings(this)) }
    private val database by lazy { RobotDatabase.get(this) }
    val robotRepository by lazy { RobotRepository(client.api, database.robotDao()) }
    val operatorRepository by lazy { OperatorRepository(client) }
}
