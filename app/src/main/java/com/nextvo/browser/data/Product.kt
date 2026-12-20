package com.nextvo.browser.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "products", indices = [Index("sourceUrl", unique = true)])
data class ProductEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val imageUrl: String = "",
    val sourceUrl: String,
    val supplier: String = "",
    val price: String = "",
    val currency: String = "",
    val extractionMethod: String = "",
    val confidence: Int = 0,
    val extractedAt: Long = System.currentTimeMillis(),
    val notes: String = ""
)

@Dao interface ProductDao {
    @Query("SELECT * FROM products ORDER BY extractedAt DESC") fun observeAll(): Flow<List<ProductEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(product: ProductEntity)
    @Delete suspend fun delete(product: ProductEntity)
    @Query("SELECT * FROM products WHERE sourceUrl = :url LIMIT 1") suspend fun findByUrl(url: String): ProductEntity?
}

@Database(entities = [ProductEntity::class], version = 1, exportSchema = true)
abstract class BrowserDatabase : RoomDatabase() { abstract fun products(): ProductDao }
