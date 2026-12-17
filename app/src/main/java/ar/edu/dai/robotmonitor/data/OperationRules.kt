package ar.edu.dai.robotmonitor.data

/**
 * Reglas para iniciar una nueva solicitud de operación. Se usan tanto para habilitar el botón
 * como al procesar la acción en el ViewModel (la validación no depende solo de la UI).
 */
object OperationRules {
    const val REQUIRED_STATUS = "IDLE"
    const val MIN_BATTERY = 20
    const val MAX_TELEMETRY_AGE_MS = 30_000L

    /** Antigüedad de la telemetría, calculada desde updatedAt. */
    fun telemetryAgeMs(robot: Robot, now: Long): Long = (now - robot.updatedAt).coerceAtLeast(0)

    /**
     * Devuelve el motivo por el que NO se puede solicitar, o null si se cumplen las cuatro condiciones:
     * estado IDLE, batería >= 20%, telemetría <= 30 s y ninguna solicitud en curso para el robot.
     */
    fun blockReason(robot: Robot, now: Long, requestInProgress: Boolean): String? {
        val ageMs = telemetryAgeMs(robot, now)
        return when {
            requestInProgress -> "Ya hay una solicitud en curso para este robot"
            robot.status != REQUIRED_STATUS -> "Estado ${robot.status}: se requiere $REQUIRED_STATUS"
            robot.battery < MIN_BATTERY -> "Batería ${robot.battery}%: mínimo $MIN_BATTERY%"
            ageMs > MAX_TELEMETRY_AGE_MS ->
                "Telemetría desactualizada: ${ageMs / 1000} s (máximo ${MAX_TELEMETRY_AGE_MS / 1000} s)"
            else -> null
        }
    }
}
