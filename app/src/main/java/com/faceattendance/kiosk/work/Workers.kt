package com.faceattendance.kiosk.work

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.faceattendance.kiosk.BuildConfig
import com.faceattendance.kiosk.core.crypto.BlobCipher
import com.faceattendance.kiosk.core.log.SafeLog
import com.faceattendance.kiosk.core.time.AppClock
import com.faceattendance.kiosk.data.repo.AuditRepository
import com.faceattendance.kiosk.data.repo.BackupManager
import com.faceattendance.kiosk.data.repo.ClockMonitor
import com.faceattendance.kiosk.data.repo.RetentionManager
import com.faceattendance.kiosk.data.repo.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Duration
import java.time.ZonedDateTime
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** Writes backups to the admin-chosen SAF folder (e.g. SD card / USB) or, if none, app-specific storage. */
@Singleton
class BackupStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val backup: BackupManager,
    private val settings: SettingsRepository,
    @param:Named("wrap") private val wrap: BlobCipher,
    private val clock: AppClock,
    private val audit: AuditRepository,
) {
    suspend fun savePassword(password: CharArray) {
        val enc = wrap.encrypt(String(password).toByteArray(), AAD)
        settings.put(SettingsRepository.KEY_BACKUP_PASSWORD_WRAPPED, Base64.getEncoder().encodeToString(enc))
        audit.log("ADMIN", "BACKUP_PASSWORD_SET", "backup")
    }

    suspend fun hasPassword() = settings.get(SettingsRepository.KEY_BACKUP_PASSWORD_WRAPPED) != null

    private suspend fun password(): CharArray? = settings.get(SettingsRepository.KEY_BACKUP_PASSWORD_WRAPPED)?.let {
        String(wrap.decrypt(Base64.getDecoder().decode(it), AAD)).toCharArray()
    }

    suspend fun setTreeUri(uri: Uri) = settings.put(SettingsRepository.KEY_BACKUP_TREE_URI, uri.toString())
    suspend fun treeUri(): Uri? = settings.get(SettingsRepository.KEY_BACKUP_TREE_URI)?.let(Uri::parse)

    /** Creates a backup with the stored password and prunes old ones. @return file name. */
    suspend fun runScheduledBackup(): String {
        val pw = password() ?: error("No backup password saved")
        return writeBackup(pw)
    }

    suspend fun writeBackup(password: CharArray): String {
        val bytes = backup.create(password, BuildConfig.VERSION_NAME)
        val name = BackupManager.fileName(clock.nowUtcMillis())
        val keep = settings.settings.value.backupKeepCount
        val tree = treeUri()?.let { DocumentFile.fromTreeUri(context, it) }
        if (tree != null && tree.canWrite()) {
            val f = tree.createFile("application/octet-stream", name) ?: error("Cannot create backup file")
            context.contentResolver.openOutputStream(f.uri, "w")!!.use { it.write(bytes) }
            val files = tree.listFiles().mapNotNull { d -> d.name?.let { it to d } }.toMap()
            BackupManager.toPrune(files.keys.toList(), keep).forEach { files[it]?.delete() }
        } else {
            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "backups").apply { mkdirs() }
            val tmp = File(dir, "$name.tmp"); tmp.writeBytes(bytes); tmp.renameTo(File(dir, name))
            BackupManager.toPrune(dir.list()?.toList().orEmpty(), keep).forEach { File(dir, it).delete() }
        }
        settings.put(SettingsRepository.KEY_LAST_BACKUP, clock.nowUtcMillis().toString())
        settings.remove(SettingsRepository.KEY_LAST_BACKUP_ERROR)
        return name
    }

    companion object { private val AAD = "backup-password-v1".toByteArray() }
}

@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted ctx: Context, @Assisted params: WorkerParameters,
    private val store: BackupStore, private val settings: SettingsRepository,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        settings.load()
        if (!settings.settings.value.autoBackupEnabled) return Result.success()
        return try {
            store.runScheduledBackup(); Result.success()
        } catch (e: Exception) {
            SafeLog.e("scheduled backup failed", e)
            settings.put(SettingsRepository.KEY_LAST_BACKUP_ERROR, e.javaClass.simpleName + ": " + (e.message ?: ""))
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}

@HiltWorker
class MaintenanceWorker @AssistedInject constructor(
    @Assisted ctx: Context, @Assisted params: WorkerParameters,
    private val retention: RetentionManager, private val settings: SettingsRepository, private val clockMonitor: ClockMonitor,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        settings.load()
        clockMonitor.check()
        retention.purge()
        Result.success()
    } catch (e: Exception) {
        SafeLog.e("maintenance failed", e); Result.retry()
    }
}

object WorkScheduler {
    fun initialDelayUntil(now: ZonedDateTime, hour: Int): Duration {
        var next = now.withHour(hour).withMinute(0).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next)
    }

    fun schedule(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            "daily-backup", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayUntil(now, 2).toMinutes(), TimeUnit.MINUTES).build(),
        )
        wm.enqueueUniquePeriodicWork(
            "daily-maintenance", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<MaintenanceWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayUntil(now, 3).toMinutes(), TimeUnit.MINUTES).build(),
        )
    }
}
