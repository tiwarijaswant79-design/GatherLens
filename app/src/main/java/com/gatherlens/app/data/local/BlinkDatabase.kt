package com.gatherlens.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [EventEntity::class, MemberEntity::class, PhotoEntity::class, UploadJobEntity::class],
    version = 1,
    exportSchema = false
)
abstract class GatherLensDatabase : RoomDatabase() {
    abstract fun eventDao(): EventDao
    abstract fun memberDao(): MemberDao
    abstract fun photoDao(): PhotoDao
    abstract fun uploadJobDao(): UploadJobDao

    companion object {
        fun build(context: Context): GatherLensDatabase =
            Room.databaseBuilder(context.applicationContext, GatherLensDatabase::class.java, "blink.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
