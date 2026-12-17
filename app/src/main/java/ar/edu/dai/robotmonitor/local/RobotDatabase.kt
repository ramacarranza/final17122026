package ar.edu.dai.robotmonitor.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "robots")
data class RobotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
)

/**
 * Marca persistida de la última consulta exitosa (fila única, id = 0).
 * Permite distinguir "flota vacía confirmada" de "nunca se obtuvo información",
 * incluso después de la muerte del proceso.
 */
@Entity(tableName = "sync_meta")
data class SyncMetaEntity(
    @PrimaryKey val id: Int = 0,
    val lastSuccessAt: Long
)

@Dao
abstract class RobotDao {
    @Query("SELECT * FROM robots ORDER BY id")
    abstract fun observarTodos(): Flow<List<RobotEntity>>

    @Query("SELECT lastSuccessAt FROM sync_meta WHERE id = 0")
    abstract fun observarUltimaSync(): Flow<Long?>

    @Query("DELETE FROM robots")
    protected abstract suspend fun eliminarTodos()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertarTodos(robots: List<RobotEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun guardarMeta(meta: SyncMetaEntity)

    /**
     * Reemplazo atómico de la flota: borrar + insertar + marcar sync en una sola transacción.
     * Si algo falla (por ejemplo, IDs duplicados), se revierte todo y se conservan los datos previos.
     * Una lista vacía válida deja la flota vacía.
     */
    @Transaction
    open suspend fun reemplazarFlota(robots: List<RobotEntity>, syncAt: Long) {
        eliminarTodos()
        insertarTodos(robots)
        guardarMeta(SyncMetaEntity(lastSuccessAt = syncAt))
    }
}

@Database(entities = [RobotEntity::class, SyncMetaEntity::class], version = 1, exportSchema = false)
abstract class RobotDatabase : RoomDatabase() {
    abstract fun robotDao(): RobotDao

    companion object {
        @Volatile private var instance: RobotDatabase? = null
        fun get(context: Context): RobotDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                RobotDatabase::class.java, "robots.db").build().also { instance = it }
        }
    }
}
