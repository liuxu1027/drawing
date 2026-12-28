package com.example.data

import com.example.kernel.ProjectDocument
import com.example.kernel.ProjectTemplates
import com.example.kernel.CadTemplateId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class CadRepository(private val db: CadDatabase) {
    val allProjects: Flow<List<ProjectEntity>> = db.projectDao().observeAll()

    suspend fun seedDefaultProjectIfEmpty() = withContext(Dispatchers.IO) {
        val existing = db.projectDao().observeAll().first()
        if (existing.isEmpty()) {
            val demo = ProjectTemplates.createFromTemplate(CadTemplateId.PORTAL_DEMO)
            saveProject(demo)
            val rectTube = ProjectTemplates.createFromTemplate(CadTemplateId.RECT_TUBE)
            saveProject(rectTube)
        }
    }

    suspend fun saveProject(doc: ProjectDocument) = withContext(Dispatchers.IO) {
        val json = CadJson.encodeProject(doc)
        val entity = ProjectEntity(
            projectId = doc.projectId,
            name = doc.name,
            description = doc.description,
            unitSymbol = doc.unitSystem.symbol,
            featureCount = doc.features.size,
            sketchCount = doc.sketches.size,
            schemaVersion = doc.schemaVersion,
            snapshotJson = json,
            updatedAtMs = System.currentTimeMillis(),
        )
        db.projectDao().upsert(entity)
        db.walDao().markCommitted(doc.projectId)
        db.walDao().pruneCommitted(doc.projectId)
    }

    suspend fun loadProject(projectId: String): ProjectDocument? = withContext(Dispatchers.IO) {
        val entity = db.projectDao().getById(projectId) ?: return@withContext null
        runCatching { CadJson.decodeProject(entity.snapshotJson) }.getOrNull()
    }

    suspend fun deleteProject(projectId: String) = withContext(Dispatchers.IO) {
        db.projectDao().deleteById(projectId)
    }

    suspend fun appendWal(doc: ProjectDocument, label: String) = withContext(Dispatchers.IO) {
        db.walDao().append(
            WalCommandEntity(
                projectId = doc.projectId,
                label = label,
                afterSnapshotJson = CadJson.encodeProject(doc),
                timestampMs = System.currentTimeMillis(),
                committed = false,
            )
        )
    }

    suspend fun createCheckpoint(doc: ProjectDocument, label: String) = withContext(Dispatchers.IO) {
        val json = CadJson.encodeProject(doc)
        db.checkpointDao().insert(
            CheckpointEntity(
                projectId = doc.projectId,
                label = label,
                treeHash = json.hashCode(),
                snapshotJson = json,
                createdAtMs = System.currentTimeMillis(),
            )
        )
    }

    suspend fun findUncommittedRecovery(): Pair<String, ProjectDocument>? = withContext(Dispatchers.IO) {
        val wal = db.walDao().findLatestUncommitted() ?: return@withContext null
        val doc = runCatching { CadJson.decodeProject(wal.afterSnapshotJson) }.getOrNull() ?: return@withContext null
        wal.label to doc
    }

    suspend fun dismissRecovery(projectId: String) = withContext(Dispatchers.IO) {
        db.walDao().markCommitted(projectId)
        db.walDao().pruneCommitted(projectId)
    }
}
