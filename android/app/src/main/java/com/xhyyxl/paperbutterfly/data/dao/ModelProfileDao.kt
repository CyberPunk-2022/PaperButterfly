package com.xhyyxl.paperbutterfly.data.dao

import androidx.room.*
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelProfileDao {
    @Query("SELECT * FROM model_profiles ORDER BY createdAt DESC")
    fun getAllModelsFlow(): Flow<List<ModelProfileEntity>>

    @Query("SELECT * FROM model_profiles WHERE providerId = :providerId ORDER BY createdAt DESC")
    fun getModelsByProviderFlow(providerId: String): Flow<List<ModelProfileEntity>>

    @Query("SELECT * FROM model_profiles WHERE id = :id")
    suspend fun getModelById(id: String): ModelProfileEntity?

    @Query("SELECT * FROM model_profiles WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefaultModel(): ModelProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertModel(model: ModelProfileEntity)

    @Update
    suspend fun updateModel(model: ModelProfileEntity)

    @Delete
    suspend fun deleteModel(model: ModelProfileEntity)

    @Query("DELETE FROM model_profiles WHERE id = :id")
    suspend fun deleteModelById(id: String)

    @Query("UPDATE model_profiles SET isDefault = 0")
    suspend fun clearAllDefaults()

    @Transaction
    suspend fun setDefaultModel(modelId: String) {
        clearAllDefaults()
        val model = getModelById(modelId)
        model?.let {
            updateModel(it.copy(isDefault = true, updatedAt = System.currentTimeMillis()))
        }
    }
}
