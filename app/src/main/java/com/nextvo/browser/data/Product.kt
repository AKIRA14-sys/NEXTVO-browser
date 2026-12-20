package com.nextvo.browser.data

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    val notes: String = "",
    @ColumnInfo(defaultValue = "''") val originalPrice: String = "",
    @ColumnInfo(defaultValue = "''") val sku: String = "",
    @ColumnInfo(defaultValue = "''") val brand: String = "",
    @ColumnInfo(defaultValue = "''") val availability: String = "",
    @ColumnInfo(defaultValue = "''") val seller: String = "",
    @ColumnInfo(defaultValue = "''") val category: String = "",
    @ColumnInfo(defaultValue = "'[]'") val galleryImagesJson: String = "[]",
    @ColumnInfo(defaultValue = "'[]'") val videosJson: String = "[]",
    @ColumnInfo(defaultValue = "'[]'") val featuresJson: String = "[]",
    @ColumnInfo(defaultValue = "'{}'") val specificationsJson: String = "{}",
    @ColumnInfo(defaultValue = "'[]'") val variantsJson: String = "[]",
    @ColumnInfo(defaultValue = "''") val rating: String = "",
    @ColumnInfo(defaultValue = "''") val reviewCount: String = ""
)

@Dao interface ProductDao {
    @Query("SELECT * FROM products ORDER BY extractedAt DESC") fun observeAll(): Flow<List<ProductEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(product: ProductEntity)
    @Delete suspend fun delete(product: ProductEntity)
    @Query("SELECT * FROM products WHERE sourceUrl = :url LIMIT 1") suspend fun findByUrl(url: String): ProductEntity?
}

@Database(entities = [ProductEntity::class, BookmarkEntity::class, VisitEntity::class, DeliveryQuoteEntity::class, AdminTransferEntity::class], version = 4, exportSchema = true)
abstract class BrowserDatabase : RoomDatabase() {
    abstract fun products(): ProductDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun visits(): VisitDao
    abstract fun logistics(): LogisticsDao
    abstract fun transfers(): TransferDao
    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, url TEXT NOT NULL, createdAt INTEGER NOT NULL, pinned INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_bookmarks_url ON bookmarks(url)")
                db.execSQL("CREATE TABLE IF NOT EXISTS visits (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, visitedAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_visits_visitedAt ON visits(visitedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_visits_url ON visits(url)")
                db.execSQL("CREATE TABLE IF NOT EXISTS delivery_quotes (id TEXT NOT NULL PRIMARY KEY, productId TEXT NOT NULL, stage TEXT NOT NULL, destination TEXT NOT NULL, method TEXT NOT NULL, amount REAL, currency TEXT NOT NULL, estimate TEXT NOT NULL, source TEXT NOT NULL, verified INTEGER NOT NULL, checkedAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_delivery_quotes_productId ON delivery_quotes(productId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_delivery_quotes_destination ON delivery_quotes(destination)")
                db.execSQL("CREATE TABLE IF NOT EXISTS admin_transfers (id TEXT NOT NULL PRIMARY KEY, productId TEXT NOT NULL, idempotencyKey TEXT NOT NULL, state TEXT NOT NULL, createdAt INTEGER NOT NULL, lastError TEXT NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_admin_transfers_idempotencyKey ON admin_transfers(idempotencyKey)")
            }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE products ADD COLUMN rating TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE products ADD COLUMN reviewCount TEXT NOT NULL DEFAULT ''")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE products ADD COLUMN originalPrice TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE products ADD COLUMN sku TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE products ADD COLUMN brand TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE products ADD COLUMN availability TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE products ADD COLUMN seller TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE products ADD COLUMN category TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE products ADD COLUMN galleryImagesJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE products ADD COLUMN videosJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE products ADD COLUMN featuresJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE products ADD COLUMN specificationsJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("ALTER TABLE products ADD COLUMN variantsJson TEXT NOT NULL DEFAULT '[]'")
            }
        }
    }
}
