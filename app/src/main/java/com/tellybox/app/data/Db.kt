package com.tellybox.app.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "category", primaryKeys = ["type", "id"])
data class CategoryEntity(val type: String, val id: String, val name: String, val position: Int)

@Entity(tableName = "channel", indices = [Index("categoryId")])
data class ChannelEntity(
    @PrimaryKey val streamId: Int,
    val num: Int,
    val name: String,
    val logo: String?,
    val categoryId: String,
    val epgChannelId: String?,
    val tvArchive: Boolean,
    val archiveDays: Int,
    val position: Int,
)

/** User edits to a channel. Kept apart from [ChannelEntity] so a playlist refresh never loses them. */
@Entity(tableName = "channel_edit")
data class ChannelEdit(
    @PrimaryKey val streamId: Int,
    val customName: String? = null,
    /** null = provider's EPG id, "" = no EPG, anything else = that XMLTV channel id. */
    val epgOverride: String? = null,
    val epgShiftMin: Int = 0,
    val hidden: Boolean = false,
    val favorite: Boolean = false,
    val customCategoryId: String? = null,
    val sortIndex: Int? = null,
) {
    fun isDefault() = customName == null && epgOverride == null && epgShiftMin == 0 && !hidden &&
        !favorite && customCategoryId == null && sortIndex == null
}

@Entity(tableName = "group_edit")
data class GroupEdit(
    @PrimaryKey val categoryId: String,
    val customName: String? = null,
    val hidden: Boolean = false,
    val sortIndex: Int? = null,
)

@Entity(tableName = "epg_channel")
data class EpgChannelEntity(@PrimaryKey val id: String, val name: String, val icon: String?)

@Entity(tableName = "programme", indices = [Index(value = ["channelKey", "start"])])
data class ProgrammeEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    /** Lower-cased XMLTV channel id. */
    val channelKey: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val description: String?,
)

@Entity(tableName = "movie", indices = [Index("categoryId")])
data class MovieEntity(
    @PrimaryKey val streamId: Int,
    val name: String,
    val categoryId: String,
    val icon: String?,
    val rating: String?,
    val ext: String,
    val added: Long,
    val english: Boolean,
    val position: Int,
)

data class CategoryCount(val id: String, val name: String, val position: Int, val cnt: Int)

@Entity(tableName = "series", indices = [Index("categoryId")])
data class SeriesEntity(
    @PrimaryKey val seriesId: Int,
    val name: String,
    val categoryId: String,
    val cover: String?,
    val plot: String?,
    val genre: String?,
    val rating: String?,
    val year: String?,
    val english: Boolean,
    val lastModified: Long,
    val position: Int,
)

object RecStatus {
    const val SCHEDULED = "SCHEDULED"
    const val RECORDING = "RECORDING"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
    const val CANCELLED = "CANCELLED"
}

@Entity(tableName = "recording")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val streamId: Int,
    val channelName: String,
    val title: String,
    val start: Long,
    val stop: Long,
    val status: String,
    val filePath: String? = null,
    val bytes: Long = 0,
    val error: String? = null,
)

@Dao
interface CatalogDao {
    @Query("SELECT * FROM category WHERE type = :type ORDER BY position")
    fun categories(type: String): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM channel ORDER BY position")
    fun channels(): Flow<List<ChannelEntity>>

    @Query("DELETE FROM category WHERE type = :type")
    fun clearCategories(type: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertCategories(items: List<CategoryEntity>)

    @Query("DELETE FROM channel")
    fun clearChannels()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertChannels(items: List<ChannelEntity>)

    @Query("DELETE FROM movie")
    fun clearMovies()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertMovies(items: List<MovieEntity>)

    @Query(
        """SELECT * FROM movie
           WHERE (:englishOnly = 0 OR english = 1)
             AND (:categoryId IS NULL OR categoryId = :categoryId)
             AND (:query = '' OR name LIKE '%' || :query || '%')
           ORDER BY CASE WHEN :categoryId IS NULL THEN added END DESC, position"""
    )
    suspend fun movies(englishOnly: Boolean, categoryId: String?, query: String): List<MovieEntity>

    @Query(
        """SELECT c.id AS id, c.name AS name, c.position AS position, COUNT(m.streamId) AS cnt
           FROM category c JOIN movie m ON m.categoryId = c.id
           WHERE c.type = 'vod' AND (:englishOnly = 0 OR m.english = 1)
           GROUP BY c.id ORDER BY c.position"""
    )
    suspend fun movieCategories(englishOnly: Boolean): List<CategoryCount>

    @Query("SELECT COUNT(*) FROM movie")
    suspend fun movieCount(): Int

    @Query("DELETE FROM series")
    fun clearSeries()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertSeries(items: List<SeriesEntity>)

    @Query(
        """SELECT * FROM series
           WHERE (:englishOnly = 0 OR english = 1)
             AND (:categoryId IS NULL OR categoryId = :categoryId)
             AND (:query = '' OR name LIKE '%' || :query || '%')
           ORDER BY CASE WHEN :categoryId IS NULL THEN lastModified END DESC, position"""
    )
    suspend fun series(englishOnly: Boolean, categoryId: String?, query: String): List<SeriesEntity>

    @Query(
        """SELECT c.id AS id, c.name AS name, c.position AS position, COUNT(s.seriesId) AS cnt
           FROM category c JOIN series s ON s.categoryId = c.id
           WHERE c.type = 'series' AND (:englishOnly = 0 OR s.english = 1)
           GROUP BY c.id ORDER BY c.position"""
    )
    suspend fun seriesCategories(englishOnly: Boolean): List<CategoryCount>

    @Query("SELECT COUNT(*) FROM series")
    suspend fun seriesCount(): Int

    @Query("SELECT * FROM category WHERE type = :type ORDER BY position")
    suspend fun categoriesNow(type: String): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM movie WHERE english = 1")
    suspend fun englishMovieCount(): Int
}

@Dao
interface EditDao {
    @Query("SELECT * FROM channel_edit")
    fun channelEdits(): Flow<List<ChannelEdit>>

    @Query("SELECT * FROM channel_edit")
    suspend fun allChannelEdits(): List<ChannelEdit>

    @Query("SELECT * FROM channel_edit WHERE streamId = :id")
    suspend fun channelEdit(id: Int): ChannelEdit?

    @Upsert
    suspend fun upsertChannelEdits(items: List<ChannelEdit>)

    @Query("DELETE FROM channel_edit WHERE streamId = :id")
    suspend fun deleteChannelEdit(id: Int)

    @Query("SELECT * FROM group_edit")
    fun groupEdits(): Flow<List<GroupEdit>>

    @Query("SELECT * FROM group_edit")
    suspend fun allGroupEdits(): List<GroupEdit>

    @Query("SELECT * FROM group_edit WHERE categoryId = :id")
    suspend fun groupEdit(id: String): GroupEdit?

    @Upsert
    suspend fun upsertGroupEdits(items: List<GroupEdit>)
}

@Dao
interface EpgDao {
    @Query("DELETE FROM programme")
    fun clearProgrammes()

    @Query("DELETE FROM epg_channel")
    fun clearEpgChannels()

    @Insert
    fun insertProgrammes(items: List<ProgrammeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertEpgChannels(items: List<EpgChannelEntity>)

    @Query("SELECT * FROM programme WHERE channelKey = :key AND stop > :from AND start < :to ORDER BY start")
    suspend fun range(key: String, from: Long, to: Long): List<ProgrammeEntity>

    @Query(
        """SELECT * FROM epg_channel
           WHERE (:q = '' OR name LIKE '%' || :q || '%' OR id LIKE '%' || :q || '%')
           ORDER BY name COLLATE NOCASE LIMIT 300"""
    )
    suspend fun searchChannels(q: String): List<EpgChannelEntity>

    @Query("SELECT * FROM epg_channel WHERE id = :id COLLATE NOCASE LIMIT 1")
    suspend fun epgChannel(id: String): EpgChannelEntity?

    @Query("SELECT COUNT(*) FROM programme")
    suspend fun programmeCount(): Int

    @Query("SELECT COUNT(*) FROM epg_channel")
    suspend fun epgChannelCount(): Int
}

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recording ORDER BY start DESC")
    fun all(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recording WHERE id = :id")
    suspend fun get(id: Long): RecordingEntity?

    @Query("SELECT * FROM recording WHERE status IN ('SCHEDULED', 'RECORDING')")
    suspend fun active(): List<RecordingEntity>

    @Insert
    suspend fun insert(r: RecordingEntity): Long

    @Update
    suspend fun update(r: RecordingEntity)

    @Query("UPDATE recording SET bytes = :bytes WHERE id = :id")
    suspend fun updateBytes(id: Long, bytes: Long)

    @Query("DELETE FROM recording WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(
    entities = [CategoryEntity::class, ChannelEntity::class, ChannelEdit::class, GroupEdit::class,
        EpgChannelEntity::class, ProgrammeEntity::class, MovieEntity::class,
        SeriesEntity::class, RecordingEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class AppDb : RoomDatabase() {
    abstract fun catalog(): CatalogDao
    abstract fun edits(): EditDao
    abstract fun epg(): EpgDao
    abstract fun recordings(): RecordingDao

    companion object {
        fun create(context: Context): AppDb =
            Room.databaseBuilder(context, AppDb::class.java, DB_NAME).build()

        const val DB_NAME = "tellybox.db"
    }
}
