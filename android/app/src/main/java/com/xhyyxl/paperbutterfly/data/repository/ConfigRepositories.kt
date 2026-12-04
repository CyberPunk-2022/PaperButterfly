package com.xhyyxl.paperbutterfly.data.repository

import com.xhyyxl.paperbutterfly.data.dao.ProviderProfileDao
import com.xhyyxl.paperbutterfly.data.dao.ModelProfileDao
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import kotlinx.coroutines.flow.Flow

/**
 * 服务商配置仓储
 */
class ProviderRepository(private val dao: ProviderProfileDao) {
    fun getAllProvidersFlow(): Flow<List<ProviderProfileEntity>> = dao.getAllProvidersFlow()

    suspend fun getAllProviders(): List<ProviderProfileEntity> = dao.getAllProviders()

    suspend fun getProviderById(id: String): ProviderProfileEntity? = dao.getProviderById(id)

    suspend fun insertProvider(provider: ProviderProfileEntity) = dao.insertProvider(provider)

    suspend fun updateProvider(provider: ProviderProfileEntity) {
        dao.updateProvider(provider.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteProvider(provider: ProviderProfileEntity) = dao.deleteProvider(provider)

    suspend fun deleteProviderById(id: String) = dao.deleteProviderById(id)
}

/**
 * 模型配置仓储
 */
class ModelRepository(private val dao: ModelProfileDao) {
    fun getAllModelsFlow(): Flow<List<ModelProfileEntity>> = dao.getAllModelsFlow()

    fun getModelsByProviderFlow(providerId: String): Flow<List<ModelProfileEntity>> =
        dao.getModelsByProviderFlow(providerId)

    suspend fun getModelById(id: String): ModelProfileEntity? = dao.getModelById(id)

    suspend fun getDefaultModel(): ModelProfileEntity? = dao.getDefaultModel()

    suspend fun insertModel(model: ModelProfileEntity) = dao.insertModel(model)

    suspend fun updateModel(model: ModelProfileEntity) {
        dao.updateModel(model.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteModel(model: ModelProfileEntity) = dao.deleteModel(model)

    suspend fun deleteModelById(id: String) = dao.deleteModelById(id)

    suspend fun setDefaultModel(modelId: String) = dao.setDefaultModel(modelId)
}
