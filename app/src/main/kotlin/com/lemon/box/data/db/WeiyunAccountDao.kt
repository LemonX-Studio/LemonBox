/*
 * LemonBox - A network drive share-link parser and high-speed downloader for Android.
 * Based on YunX (C) CYQawa, AGPL-3.0.
 */
package com.lemon.box.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface WeiyunAccountDao {
    @Query("SELECT * FROM weiyun_account ORDER BY isPrimary DESC, updatedAt DESC LIMIT 1")
    fun observeAccount(): Flow<WeiyunAccountEntity?>

    @Query("SELECT * FROM weiyun_account ORDER BY isPrimary DESC, updatedAt DESC LIMIT 1")
    suspend fun getAccount(): WeiyunAccountEntity?

    @Query("SELECT * FROM weiyun_account ORDER BY isPrimary DESC, updatedAt DESC")
    fun observeAccounts(): Flow<List<WeiyunAccountEntity>>

    @Query("SELECT * FROM weiyun_account ORDER BY isPrimary DESC, updatedAt DESC")
    suspend fun getAccounts(): List<WeiyunAccountEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: WeiyunAccountEntity)

    @Query("UPDATE weiyun_account SET isPrimary = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setPrimary(id: String)

    @Query("UPDATE weiyun_account SET remark = :remark WHERE id = :id")
    suspend fun updateRemark(id: String, remark: String)

    @Query("DELETE FROM weiyun_account WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM weiyun_account")
    suspend fun clear()
}
