package dev.pawllpaper.core.storage

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "wallpapers")
data class WallpaperRecord(
    @PrimaryKey val id: String,
    val title: String,
    val kind: String,
    val filePath: String,
    val thumbnailPath: String,
    val sizeBytes: Long,
    val importedAt: Long,
)
@Dao
interface WallpaperDao {
    @Query("SELECT * FROM wallpapers ORDER BY importedAt DESC, id")
    fun observeAll(): Flow<List<WallpaperRecord>>
    @Query("SELECT * FROM wallpapers WHERE id = :id")
    suspend fun find(id: String): WallpaperRecord?
    @Query("DELETE FROM wallpapers WHERE id = :id")
    suspend fun delete(id: String)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: WallpaperRecord)
}
@Database(entities = [WallpaperRecord::class], version = 1, exportSchema = true)
abstract class WallpaperDatabase : RoomDatabase() {
    abstract fun wallpapers(): WallpaperDao
}
