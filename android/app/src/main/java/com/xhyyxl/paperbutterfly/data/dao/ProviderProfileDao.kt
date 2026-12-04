package com.xhyyxl.paperbutterfly.data.dao

import androidx.room.*
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderProfileDao {
    @Query("SELECT * FROM provider_profiles ORDER BY createdAt DESC")
    fun getAllProvidersFlow(): Flow<List<ProviderProfileEntity>>

    @Query("SELECT * FROM provider_profiles ORDER BY createdAt DESC")
    suspend fun getAllProviders(): List<ProviderProfileEntity>

    @Query("SELECT * FROM provider_profiles WHERE id = :id")
    suspend fun getProviderById(id: String): ProviderProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProvider(provider: ProviderProfileEntity)

    @Update
    suspend fun updateProvider(provider: ProviderProfileEntity)

    @Delete
    suspend fun deleteProvider(provider: ProviderProfileEntity)

    @Query("DELETE FROM provider_profiles WHERE id = :id")
    suspend fun deleteProviderById(id: String)
}
