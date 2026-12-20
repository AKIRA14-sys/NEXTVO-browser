package com.nextvo.browser.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "bookmarks", indices = [Index(value = ["url"], unique = true)])
data class BookmarkEntity(@PrimaryKey val id: String, val title: String, val url: String, val createdAt: Long = System.currentTimeMillis(), val pinned: Boolean = false)

@Entity(tableName = "visits", indices = [Index("visitedAt"), Index("url")])
data class VisitEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val title: String, val url: String, val visitedAt: Long = System.currentTimeMillis())

@Entity(tableName = "delivery_quotes", indices = [Index("productId"), Index("destination")])
data class DeliveryQuoteEntity(@PrimaryKey val id: String, val productId: String, val stage: String, val destination: String, val method: String = "", val amount: Double? = null, val currency: String = "", val estimate: String = "", val source: String = "Manual", val verified: Boolean = false, val checkedAt: Long = System.currentTimeMillis())

@Entity(tableName = "admin_transfers", indices = [Index(value = ["idempotencyKey"], unique = true)])
data class AdminTransferEntity(@PrimaryKey val id: String, val productId: String, val idempotencyKey: String, val state: String = "READY_TO_SHARE", val createdAt: Long = System.currentTimeMillis(), val lastError: String = "")

@Dao interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY pinned DESC, title COLLATE NOCASE") fun observeAll(): Flow<List<BookmarkEntity>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(bookmark: BookmarkEntity): Long
    @Delete suspend fun delete(bookmark: BookmarkEntity)
}
@Dao interface VisitDao {
    @Query("SELECT * FROM visits ORDER BY visitedAt DESC LIMIT 100") fun recent(): Flow<List<VisitEntity>>
    @Insert suspend fun add(visit: VisitEntity)
}
@Dao interface LogisticsDao {
    @Query("SELECT * FROM delivery_quotes WHERE productId=:productId ORDER BY checkedAt DESC") fun quotes(productId: String): Flow<List<DeliveryQuoteEntity>>
    @Insert suspend fun add(quote: DeliveryQuoteEntity)
}
@Dao interface TransferDao {
    @Query("SELECT * FROM admin_transfers ORDER BY createdAt DESC") fun all(): Flow<List<AdminTransferEntity>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun enqueue(item: AdminTransferEntity): Long
}
