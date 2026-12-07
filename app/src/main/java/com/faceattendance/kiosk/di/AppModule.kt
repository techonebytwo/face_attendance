package com.faceattendance.kiosk.di

import android.content.Context
import androidx.room.Room
import com.faceattendance.kiosk.core.crypto.BlobCipher
import com.faceattendance.kiosk.core.crypto.DatabaseKeyProvider
import com.faceattendance.kiosk.core.crypto.KeystoreBlobCipher
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.core.time.SystemAppClock
import com.faceattendance.kiosk.data.db.AppDatabase
import com.faceattendance.kiosk.data.db.Migrations
import com.faceattendance.kiosk.data.repo.AndroidBootCountSource
import com.faceattendance.kiosk.data.repo.BootCountSource
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton @Named("template")
    fun templateCipher(): BlobCipher = KeystoreBlobCipher("fa_template_key_v1")

    @Provides @Singleton @Named("wrap")
    fun wrapCipher(): BlobCipher = KeystoreBlobCipher("fa_wrap_key_v1")

    @Provides @Singleton
    fun database(@ApplicationContext context: Context, @Named("wrap") wrap: BlobCipher): AppDatabase {
        System.loadLibrary("sqlcipher")
        val passphrase = DatabaseKeyProvider(File(context.noBackupFilesDir, "db.key.enc"), wrap).getOrCreatePassphrase()
        return Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .openHelperFactory(SupportOpenHelperFactory(passphrase))
            .addMigrations(*Migrations.ALL)
            .build()
    }

    @Provides fun auditDao(db: AppDatabase) = db.auditDao()
    @Provides fun settingDao(db: AppDatabase) = db.settingDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun clock(c: SystemAppClock): AppClock
    @Binds abstract fun bootCount(b: AndroidBootCountSource): BootCountSource
}
