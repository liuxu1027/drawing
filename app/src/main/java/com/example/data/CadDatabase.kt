package com.example.data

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
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cad_projects")
data class ProjectEntity(
    @PrimaryKey val projectId: String,
    val name: String,
    val description: String,
    val unitSymbol: String,
    val featureCount: Int,
    val sketchCount: Int,
    val schemaVersion: Int,
    val snapshotJson: String,
    val updatedAtMs: Long,
)

/**
 * 崩溃恢复 WAL 追加写操作日志表
 */
@Entity(tableName = "wal_commands")
data class WalCommandEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val projectId: String,
    val label: String,
    val afterSnapshotJson: String,
    val timestampMs: Long,
    val committed: Boolean = false,
)

/**
 * 轻量关键帧检查点（重操作如布尔前写入）
 */
@Entity(tableName = "cad_checkpoints")
data class CheckpointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: String,
    val label: String,
    val treeHash: Int,
    val snapshotJson: String,
    val createdAtMs: Long,
)

@Dao
interface CadProjectDao {
    @Query("SELECT * FROM cad_projects ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM cad_projects WHERE projectId = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProjectEntity)

    @Query("DELETE FROM cad_projects WHERE projectId = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface WalDao {
    @Insert
    suspend fun append(entry: WalCommandEntity): Long

    @Query("SELECT * FROM wal_commands WHERE committed = 0 ORDER BY timestampMs DESC LIMIT 1")
    suspend fun findLatestUncommitted(): WalCommandEntity?

    @Query("UPDATE wal_commands SET committed = 1 WHERE projectId = :projectId")
    suspend fun markCommitted(projectId: String)

    @Query("DELETE FROM wal_commands WHERE projectId = :projectId AND committed = 1")
    suspend fun pruneCommitted(projectId: String)
}

@Dao
interface CheckpointDao {
    @Insert
    suspend fun insert(cp: CheckpointEntity): Long

    @Query("SELECT * FROM cad_checkpoints WHERE projectId = :projectId ORDER BY createdAtMs DESC LIMIT 10")
    suspend fun getRecent(projectId: String): List<CheckpointEntity>
}

@Database(
    entities = [ProjectEntity::class, WalCommandEntity::class, CheckpointEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class CadDatabase : RoomDatabase() {
    abstract fun projectDao(): CadProjectDao
    abstract fun walDao(): WalDao
    abstract fun checkpointDao(): CheckpointDao

    companion object {
        @Volatile
        private var INSTANCE: CadDatabase? = null

        fun getInstance(context: Context): CadDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CadDatabase::class.java,
                    "struct_draft_cad.db",
                ).fallbackToDestructiveMigration(dropAllTables = true).build().also { INSTANCE = it }
            }
    }
}
