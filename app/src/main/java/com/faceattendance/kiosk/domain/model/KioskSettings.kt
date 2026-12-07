package com.faceattendance.kiosk.domain.model

/**
 * Every tunable threshold. Defaults are deliberately conservative (prefer false rejections) and are
 * documented in docs/ASSUMPTIONS.md. Real values must be set from the field test (docs/FIELD_TEST.md).
 */
@kotlinx.serialization.Serializable
data class KioskSettings(
    // Recognition
    val matchThreshold: Float = 0.60f,
    val marginThreshold: Float = 0.08f,
    val matchStrategy: MatchStrategy = MatchStrategy.MEAN_TOP3,
    val confirmWindow: Int = 5,
    val confirmRequired: Int = 3,
    val cooldownSeconds: Int = 60,
    val notRecognizedAfterFrames: Int = 12,
    // Attendance rules
    val minGapMinutes: Int = 30,
    // Quality gates
    val minFaceHeightRatio: Float = 0.25f,
    val minBlurVariance: Float = 40f,
    val minBrightness: Float = 50f,
    val maxBrightness: Float = 210f,
    val maxYawDeg: Float = 20f,
    val maxPitchDeg: Float = 20f,
    val maxRollDeg: Float = 15f,
    val minEyeOpenProb: Float = 0.5f,
    // Liveness
    val livenessPassThreshold: Float = 0.90f,
    val livenessRejectThreshold: Float = 0.50f,
    val strictLiveness: Boolean = false,
    val minTrackingMs: Long = 1_000L,
    val challengeTimeoutMs: Long = 6_000L,
    val challengeYawDeg: Float = 18f,
    val screenCueThreshold: Float = 0.35f,
    // Enrolment
    val duplicateThreshold: Float = 0.55f,
    val minEnrolQuality: Float = 0.5f,
    // Retention / backup
    val attemptRetentionDays: Int = 30,
    val dataRetentionYears: Int = 3,
    val backupKeepCount: Int = 14,
    val autoBackupEnabled: Boolean = true,
    // Clock
    val clockToleranceSec: Int = 120,
    // Device / UX
    val idleDimSeconds: Int = 60,
    val beepEnabled: Boolean = true,
    val ttsEnabled: Boolean = false,
    val watchdogSeconds: Int = 10,
    val lowBatteryPercent: Int = 15,
    val lowStorageMb: Int = 200,
    val resultDisplayMs: Long = 3_000L,
    val pinFallbackEnabled: Boolean = true,
    // Privacy notice (shown at enrolment and on the kiosk)
    val organizationName: String = "",
    val privacyContact: String = "",
    /** Must be https:// (Play Store requirement for the hosted policy); empty = not shown. */
    val privacyPolicyUrl: String = "",
    /** Debug builds only: run full pipeline but never write attendance; log cue values on screen. */
    val devSpoofTestMode: Boolean = false,
) {
    fun validated(): KioskSettings = copy(
        // Hard floors: a setting can never be loosened below these, whatever is typed in.
        matchThreshold = matchThreshold.coerceIn(MIN_MATCH_THRESHOLD, 0.99f),
        marginThreshold = marginThreshold.coerceIn(0.0f, 0.5f),
        confirmWindow = confirmWindow.coerceIn(1, 15),
        confirmRequired = confirmRequired.coerceIn(1, confirmWindow.coerceIn(1, 15)),
        cooldownSeconds = cooldownSeconds.coerceIn(5, 3600),
        minGapMinutes = minGapMinutes.coerceIn(1, 720),
        minFaceHeightRatio = minFaceHeightRatio.coerceIn(0.1f, 0.9f),
        livenessPassThreshold = livenessPassThreshold.coerceIn(0.5f, 1f),
        livenessRejectThreshold = livenessRejectThreshold.coerceIn(0f, livenessPassThreshold.coerceIn(0.5f, 1f)),
        minTrackingMs = minTrackingMs.coerceIn(500L, 10_000L),
        duplicateThreshold = duplicateThreshold.coerceIn(0.3f, 0.99f),
        attemptRetentionDays = attemptRetentionDays.coerceIn(1, 365),
        dataRetentionYears = dataRetentionYears.coerceIn(1, 10),
        backupKeepCount = backupKeepCount.coerceIn(1, 60),
        clockToleranceSec = clockToleranceSec.coerceIn(10, 3600),
        watchdogSeconds = watchdogSeconds.coerceIn(5, 60),
        organizationName = organizationName.trim().take(120),
        privacyContact = privacyContact.trim().take(160),
        privacyPolicyUrl = privacyPolicyUrl.trim().take(300).takeIf { it.isEmpty() || isHttpsUrl(it) } ?: "",
    )

    companion object {
        /** Absolute floor for the cosine match threshold; protects against "make it work" loosening. */
        const val MIN_MATCH_THRESHOLD = 0.40f

        fun isHttpsUrl(s: String) = Regex("^https://[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(/\\S*)?$").matches(s)
    }
}

enum class MatchStrategy { BEST, MEAN_TOP3 }
