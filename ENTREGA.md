# Entrega — Robot Operations Monitor

Resumen de lo implementado para cada punto de `CONSIGNA.md`, cómo demostrarlo y las decisiones de diseño. El mock (`mock/`) y `mock_config.json` no se modificaron.

## Estructura

```
MainActivity      → obtiene el ViewModel (by viewModels) y muestra RobotRoute
RobotApp          → contenedor de dependencias (una instancia por proceso)
ui/
  RobotScreen     → UI sin estado de negocio: dibuja RobotUiState y emite acciones
  RobotViewModel  → StateFlow<RobotUiState>, validación y estado de solicitudes
data/
  RobotRepository → Room como fuente de verdad + refresh desde Retrofit
  OperatorRepository → consulta auxiliar de operador (PUBLIC / MOCK)
  Robot           → modelo de dominio (isCritical)
  OperationRules  → reglas para solicitar una operación
local/
  RobotDatabase   → Entity, DAO (reemplazo atómico) y tabla sync_meta
remote/, mock/    → sin cambios
```

Flujo: **UI → ViewModel → Repository → Room / Retrofit**. La UI nunca accede a Retrofit ni a Room.

## 1. MVVM + Repository

- `RobotViewModel` expone `uiState: StateFlow<RobotUiState>`. La UI lo recolecta con `collectAsStateWithLifecycle()`, así que deja de recolectar en segundo plano.
- La **carga inicial** se hace en el `init` del ViewModel: una sola vez, no por recomposición ni por rotación. La consulta manual es el botón **Actualizar**, y no se permite una segunda consulta mientras hay una en curso.
- La consulta de operador se movió a `OperatorRepository`. El origen (PUBLIC o MOCK) se sigue leyendo del JSON y se muestra en pantalla.
- La búsqueda se guarda en `SavedStateHandle`.

## 2. Persistencia local y manejo de fallos

- **Room es la fuente observable:** la UI muestra el `Flow` del DAO. La red solo escribe en Room cuando la consulta tiene éxito.
- **Reemplazo atómico:** `RobotDao.reemplazarFlota()` es un `@Transaction` que borra, inserta y marca la sincronización. Si algo falla, se revierte todo.
- **Un error no borra datos:** ante un 503 o un timeout se lanza una excepción antes de llegar a la transacción, y Room queda intacto.
- **Una lista vacía (200) es válida:** deja la flota vacía.
- **Tabla `sync_meta`:** guarda la hora de la última consulta exitosa. Sirve para distinguir *flota vacía confirmada* de *nunca hubo datos*, incluso después de la muerte del proceso.
- **Los 4 estados** se modelan como `FleetStatus` más `staleDataError`:

| Estado | Condición |
|---|---|
| Carga inicial | Sin datos, sin sync previo, consulta en curso |
| Flota vacía confirmada | Sin robots, con sync exitoso previo |
| Error sin datos | Sin robots, sin sync previo y la consulta falló |
| Error con datos guardados | Hay datos o sync previo y la última consulta falló: se muestran los datos y un aviso |

## 3. Filtro reactivo

- `Robot.isCritical` = estado `ERROR` **o** batería **< 20** (estrictamente menor).
- Chips **Todos (N)** y **Críticos (N)**. El filtro se guarda en `SavedStateHandle`, por eso sobrevive a la rotación.
- `uiState` combina flota de Room + búsqueda + filtro. Cuando cambia cualquiera de los tres, la lista se recalcula sola.
- Cada tarjeta muestra estado, batería y el motivo crítico.

## 4. Validación de solicitudes y feedback

- `OperationRules.blockReason()` exige las cuatro condiciones: **IDLE**, **batería ≥ 20 %**, **telemetría ≤ 30 s** desde `updatedAt` y **ninguna solicitud en curso** para ese robot.
- La misma función habilita el botón **y** se vuelve a ejecutar en `RobotViewModel.requestOperation()`, con la flota de Room y la hora actual.
- **Sin duplicados:** el robot se marca `InProgress` antes de lanzar la corrutina. Como corre en el hilo principal, revisar y marcar es un solo paso.
- `RequestState` por robot: **en curso**, **aceptada** (aclara que no confirma la ejecución física), **rechazada** y **desconocida** (falla de comunicación).
- **Sin reenvíos automáticos:** solo se envía ante un toque del usuario. Rotar, reabrir o recuperar la red no reenvía nada.
- Los resultados viven en el ViewModel, así que siguen visibles al volver de segundo plano.
- Un reloj de 1 s en `uiState` actualiza la antigüedad y deshabilita el botón al superar los 30 s.
- Cuando no se puede solicitar, el motivo aparece debajo del botón.

## Guía de demostración

Cambiar de escenario con la app instalada (build Debug) y tocar **Actualizar**:

```powershell
.\cambiar-mock.ps1 escenarios\normal.json
```

| Escenario | Qué mostrar |
|---|---|
| `normal.json` | 3 robots. R01 habilitado; R02 (15 %) y R03 (ERROR) bloqueados con su motivo. Críticos: R02 y R03 |
| `low_battery.json` | Con el filtro en Críticos, aparece R01 (10 %) sin tocar el filtro |
| `threshold.json` | R02 con exactamente 20 %: no es crítico y se puede solicitar |
| `recovered.json` | R03 vuelve a IDLE y deja de ser crítico; R01 al 10 % pasa a crítico |
| `working.json` | R01 en WORKING: bloqueado, "se requiere IDLE" |
| `stale.json` | Telemetría de 60 s: bloqueado por antigüedad |
| `empty.json` | "Flota vacía" confirmada |
| `http_error.json` / `timeout.json` | Con datos: aviso de error y se conservan los datos. Sin datos (instalación limpia): "Error sin datos" |
| `operation_rejected.json` | Solicitar R01 → "Solicitud rechazada" |
| `operation_timeout.json` | Solicitar R01 → "Resultado desconocido". Actualizar no reenvía |
| `operator_mock.json` | Consultar operador sin Internet → "Mock local" |
| `custom.json` | Flota definida en el JSON |

Pruebas adicionales:
- **Muerte del proceso:** cargar `normal.json`, después `http_error.json`, cerrar la app desde Recientes y reabrir. Se ven los 3 robots guardados con el aviso de error.
- **Rotación:** se conservan el filtro, la búsqueda y la solicitud en curso, y no se repite el GET inicial.
- **Doble toque** en Solicitar: el log `RobotMock` muestra un solo POST.

## Evidencia (capturas del emulador)

Capturas tomadas en el emulador con el build Debug, cargando cada escenario con el mismo mecanismo que `cambiar-mock.ps1`. Están en [`docs/capturas/`](docs/capturas/).

| # | Punto | Escenario | Captura |
|---|---|---|---|
| 01 | 2 | Instalación limpia + `HTTP_ERROR`: error sin datos | [01-error-sin-datos](docs/capturas/01-error-sin-datos.png) |
| 02 | 2 | `NORMAL`: flota desde Room y hora de la última actualización | [02-flota-normal](docs/capturas/02-flota-normal.png) |
| 03 | 2 | `TIMEOUT` después de `NORMAL`: error con datos guardados | [03-error-con-datos-guardados](docs/capturas/03-error-con-datos-guardados.png) |
| 04 | 2 | App cerrada y reabierta con `HTTP_ERROR`: los datos persisten | [04-reapertura-tras-muerte-del-proceso](docs/capturas/04-reapertura-tras-muerte-del-proceso.png) |
| 05 | 2 | `EMPTY`: flota vacía confirmada | [05-flota-vacia-confirmada](docs/capturas/05-flota-vacia-confirmada.png) |
| 06 | 3 | `NORMAL` con el filtro Críticos: R02 (15 %) y R03 (ERROR) | [06-filtro-criticos-normal](docs/capturas/06-filtro-criticos-normal.png) |
| 07 | 3 | `LOW_BATTERY` sin tocar el filtro: entra R01 (10 %) | [07-filtro-criticos-reacciona-a-datos-nuevos](docs/capturas/07-filtro-criticos-reacciona-a-datos-nuevos.png) |
| 08 | 3 | `THRESHOLD`: R02 con 20 % deja de ser crítico | [08-filtro-criticos-umbral-20](docs/capturas/08-filtro-criticos-umbral-20.png) |
| 09 | 4 | Bloqueo por batería (R02, 15 %) | [09-bloqueo-bateria-baja](docs/capturas/09-bloqueo-bateria-baja.png) |
| 10 | 4 | Bloqueo por estado ERROR (R03) | [10-bloqueo-estado-error](docs/capturas/10-bloqueo-estado-error.png) |
| 11 | 4 | `STALE`: bloqueo por telemetría de más de 30 s | [11-bloqueo-telemetria-desactualizada](docs/capturas/11-bloqueo-telemetria-desactualizada.png) |
| 12 | 4 | `WORKING`: bloqueo porque no está IDLE | [12-bloqueo-estado-working](docs/capturas/12-bloqueo-estado-working.png) |
| 13 | 4 | `THRESHOLD`: R02 con 20 % se puede solicitar | [13-habilitado-bateria-20](docs/capturas/13-habilitado-bateria-20.png) |
| 14 | 4 | Solicitud en curso: botón deshabilitado | [14-solicitud-en-curso](docs/capturas/14-solicitud-en-curso.png) |
| 15 | 4 | Aceptada (aclara que no confirma ejecución física) | [15-solicitud-aceptada](docs/capturas/15-solicitud-aceptada.png) |
| 16 | 4 | Rechazada explícitamente | [16-solicitud-rechazada](docs/capturas/16-solicitud-rechazada.png) |
| 17 | 4 | Timeout de operación: resultado desconocido | [17-resultado-desconocido](docs/capturas/17-resultado-desconocido.png) |
| 18 | 4 | Después de Actualizar, el desconocido sigue igual: no se reenvía | [18-desconocido-no-se-reenvia-al-actualizar](docs/capturas/18-desconocido-no-se-reenvia-al-actualizar.png) |
| 19 | 1 | Consulta de operador desde el mock local | [19-operador-mock](docs/capturas/19-operador-mock.png) |

## Limitaciones declaradas

- Las solicitudes operativas no se persisten si se muere el proceso. La consigna no lo exige.
- El directorio de operadores no se persiste ni funciona sin red en modo PUBLIC. La consigna no lo exige; usar `operator_mock.json`.
- Un resultado *desconocido* no bloquea una nueva solicitud, porque la consigna define solo las cuatro condiciones. Se informa claramente y nunca se reenvía solo.

## Entorno

Gradle 8.7 no corre con Java 25 (el JDK que trae Android Studio). Usar **JDK 17 o 21** en *Settings → Build Tools → Gradle → Gradle JDK*.
