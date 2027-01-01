package org.vovchenko.webdavsync.data.local.settings

/** Global settings (Settings > Synchronization / Settings screens, requirements.md). Defaults per spec. */
data class AppSettings(
    val uploadSizeLimitBytes: Long? = null, // null = no limit
    val downloadSizeLimitBytes: Long? = null, // null = no limit
    val warnOnMobileNetwork: Boolean = false,
    val wifiOnly: Boolean = false,
    val allowParallelTransfers: Boolean = true,
    val autoSyncEnabled: Boolean = true,
    val autoSyncIntervalMinutes: Int = 60,
    /**
     * Default **false** for new installs (key absent in DataStore). Existing installs that already
     * persisted this key keep their stored value.
     */
    val syncImmediatelyOnLocalChange: Boolean = false,
    val onlyWhileCharging: Boolean = false,
    /** When false (default), periodic WorkManager waits until the battery is not low. */
    val syncEvenWhenBatteryLow: Boolean = false,
    val retryAttempts: Int = 3,
    val retryWaitMinutes: Int = 1,
    val batteryOptimizationDisabled: Boolean = false,
    val autoStartOnBoot: Boolean = false,
    val diagnosticLogEnabled: Boolean = false,
    /** WebDAV-Push: start a sync when files change on the server. Opt-in. */
    val instantDownloadEnabled: Boolean = false,
    /** Shared limit for all transfer bodies in KiB/s; 0 is unlimited. */
    val transferSpeedLimitKBps: Int = 0,
) {
    fun applyBatterySaverProfile(): AppSettings = copy(
        wifiOnly = true,
        onlyWhileCharging = true,
        autoSyncEnabled = true,
        autoSyncIntervalMinutes = BATTERY_SAVER_INTERVAL_MINUTES,
        syncImmediatelyOnLocalChange = false,
        syncEvenWhenBatteryLow = false,
    )

    /** Keeps stepper and backup values inside the ranges the scheduler and retry loop accept. */
    fun clamped(): AppSettings = copy(
        uploadSizeLimitBytes = uploadSizeLimitBytes?.coerceIn(0L, MAX_SIZE_LIMIT_BYTES),
        downloadSizeLimitBytes = downloadSizeLimitBytes?.coerceIn(0L, MAX_SIZE_LIMIT_BYTES),
        autoSyncIntervalMinutes = autoSyncIntervalMinutes.coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES),
        retryAttempts = retryAttempts.coerceIn(0, MAX_RETRY_ATTEMPTS),
        retryWaitMinutes = retryWaitMinutes.coerceIn(1, MAX_RETRY_WAIT_MINUTES),
        transferSpeedLimitKBps = transferSpeedLimitKBps.coerceIn(0, MAX_SPEED_LIMIT_KBPS),
    )

    fun isBatterySaverProfile(): Boolean =
        wifiOnly &&
            onlyWhileCharging &&
            autoSyncEnabled &&
            autoSyncIntervalMinutes == BATTERY_SAVER_INTERVAL_MINUTES &&
            !syncImmediatelyOnLocalChange &&
            !syncEvenWhenBatteryLow

    companion object {
        /** 3 hours — inside the planned 2–6h battery-saver window. */
        const val BATTERY_SAVER_INTERVAL_MINUTES = 180
        const val MIN_INTERVAL_MINUTES = 15
        const val MAX_INTERVAL_MINUTES = 7 * 24 * 60
        const val MAX_RETRY_ATTEMPTS = 10
        const val MAX_RETRY_WAIT_MINUTES = 24 * 60
        const val MAX_SIZE_LIMIT_BYTES = 1024L * 1024L * 1024L * 1024L // 1 TiB
        const val MAX_SPEED_LIMIT_KBPS = 1024 * 1024 // 1 GiB/s
    }
}
