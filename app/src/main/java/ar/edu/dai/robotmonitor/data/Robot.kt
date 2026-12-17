package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.local.RobotEntity
import ar.edu.dai.robotmonitor.remote.RobotDto

/** Modelo de dominio que consume la UI (independiente de Retrofit y Room). */
data class Robot(
    val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
) {
    /** Condición crítica: estado ERROR o batería estrictamente inferior al 20%. */
    val isCritical: Boolean get() = status == STATUS_ERROR || battery < CRITICAL_BATTERY

    companion object {
        const val STATUS_ERROR = "ERROR"
        const val CRITICAL_BATTERY = 20
    }
}

fun RobotEntity.toDomain() = Robot(id, name, sector, battery, status, updatedAt)

fun RobotDto.toEntity() = RobotEntity(id, name, sector, battery, status, updatedAt)
