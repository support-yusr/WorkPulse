package app.workpulse.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        UsageSessionEntity::class, CollectorStateEntity::class, DailyUsageEntity::class,
        AppEventEntity::class, InstalledPackageEntity::class, DailyReportEntity::class,
        SyncLogEntity::class, JobEntity::class, TrackedJobEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun usage(): UsageDao
    abstract fun events(): EventDao
    abstract fun reports(): ReportDao
    abstract fun syncLog(): SyncLogDao
    abstract fun jobs(): JobDao
    abstract fun tracker(): TrackerDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "workpulse.db").build()
    }
}
