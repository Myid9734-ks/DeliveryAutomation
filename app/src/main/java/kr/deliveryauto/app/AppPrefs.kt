package kr.deliveryauto.app

import android.content.Context
import android.os.SystemClock

object AppPrefs {

    private const val FILE = "delivery_automation_prefs"

    private const val KEY_MUSIC_ENABLED = "music_enabled"
    private const val KEY_NAVI_ENABLED = "navi_enabled"
    private const val KEY_ORDER_AUTO_OPEN_ENABLED = "order_auto_open_enabled"
    private const val KEY_SELECTED_NAVI = "selected_navi"
    private const val KEY_AUTO_PAUSED = "auto_paused"
    private const val KEY_RESUME_PENDING = "resume_pending"
    private const val KEY_RESUME_REQUESTED_AT = "resume_requested_at"
    private const val KEY_RESUME_RETRY_COUNT = "resume_retry_count"
    private const val KEY_RESUME_RETRY_SCHEDULED = "resume_retry_scheduled"
    private const val KEY_TARGET_ACTIVE = "target_active"
    private const val KEY_NAV_SESSION_ACTIVE = "nav_session_active"
    private const val KEY_AUTO_PAUSE_AT = "auto_pause_at"
    private const val KEY_LAST_FOREGROUND_PACKAGE = "last_foreground_package"
    private const val KEY_LAST_DELIVERY_DESTINATION_TEXT = "last_delivery_destination_text"
    private const val KEY_LAST_DELIVERY_DESTINATION_AT = "last_delivery_destination_at"
    private const val KEY_LAST_AUTO_OPEN_SENT_AT_PREFIX = "last_auto_open_sent_at_"
    private const val KEY_ACTIVE_MUSIC_PACKAGE = "active_music_package"
    private const val KEY_TRIAL_START_DATE = "trial_start_date"
    private const val KEY_PURCHASED = "purchased"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isMusicEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_MUSIC_ENABLED, true)

    fun setMusicEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_MUSIC_ENABLED, value).apply()

    fun isNaviEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_NAVI_ENABLED, true)

    fun setNaviEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_NAVI_ENABLED, value).apply()

    fun isOrderAutoOpenEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ORDER_AUTO_OPEN_ENABLED, true)

    fun setOrderAutoOpenEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_ORDER_AUTO_OPEN_ENABLED, value).apply()

    fun selectedNavi(context: Context): String = prefs(context).getString(KEY_SELECTED_NAVI, AppConstants.NAVI_TMAP) ?: AppConstants.NAVI_TMAP

    fun setSelectedNavi(context: Context, value: String) = prefs(context).edit().putString(KEY_SELECTED_NAVI, value).apply()

    fun isAutoPaused(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_PAUSED, false)

    fun setAutoPaused(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_AUTO_PAUSED, value).apply()

    fun isResumePending(context: Context): Boolean = prefs(context).getBoolean(KEY_RESUME_PENDING, false)

    fun setResumePending(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_RESUME_PENDING, value).apply()

    fun resumeRequestedAt(context: Context): Long = prefs(context).getLong(KEY_RESUME_REQUESTED_AT, 0L)

    fun setResumeRequestedAt(context: Context, value: Long) = prefs(context).edit().putLong(KEY_RESUME_REQUESTED_AT, value).apply()

    fun resumeRetryCount(context: Context): Int = prefs(context).getInt(KEY_RESUME_RETRY_COUNT, 0)

    fun setResumeRetryCount(context: Context, value: Int) = prefs(context).edit().putInt(KEY_RESUME_RETRY_COUNT, value).apply()

    fun isResumeRetryScheduled(context: Context): Boolean = prefs(context).getBoolean(KEY_RESUME_RETRY_SCHEDULED, false)

    fun setResumeRetryScheduled(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_RESUME_RETRY_SCHEDULED, value).apply()

    fun isTargetActive(context: Context): Boolean = prefs(context).getBoolean(KEY_TARGET_ACTIVE, false)

    fun setTargetActive(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_TARGET_ACTIVE, value).apply()

    fun isNavSessionActive(context: Context): Boolean = prefs(context).getBoolean(KEY_NAV_SESSION_ACTIVE, false)

    fun setNavSessionActive(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_NAV_SESSION_ACTIVE, value).apply()

    fun autoPauseAt(context: Context): Long = prefs(context).getLong(KEY_AUTO_PAUSE_AT, 0L)

    fun setAutoPauseAt(context: Context, value: Long) = prefs(context).edit().putLong(KEY_AUTO_PAUSE_AT, value).apply()

    fun lastForegroundPackage(context: Context): String = prefs(context).getString(KEY_LAST_FOREGROUND_PACKAGE, "") ?: ""

    fun setLastForegroundPackage(context: Context, value: String) = prefs(context).edit().putString(KEY_LAST_FOREGROUND_PACKAGE, value).apply()

    fun lastDeliveryDestinationText(context: Context): String = prefs(context).getString(KEY_LAST_DELIVERY_DESTINATION_TEXT, "") ?: ""

    fun setLastDeliveryDestinationText(context: Context, value: String) = prefs(context).edit().putString(KEY_LAST_DELIVERY_DESTINATION_TEXT, value).apply()

    fun lastDeliveryDestinationAt(context: Context): Long = prefs(context).getLong(KEY_LAST_DELIVERY_DESTINATION_AT, 0L)

    fun setLastDeliveryDestinationAt(context: Context, value: Long) = prefs(context).edit().putLong(KEY_LAST_DELIVERY_DESTINATION_AT, value).apply()

    // [이전] fun lastAutoOpenSentAt(context: Context, packageName: String): Long =
    // [이전]     prefs(context).getLong(KEY_LAST_AUTO_OPEN_SENT_AT_PREFIX + packageName, 0L)
    // [변경 2026-11-27] 화면 전환 이벤트가 안 오면 값이 계속 남던 문제 → 일정 시간 지나면 만료
    //   재부팅하면 elapsedRealtime 이 0부터 다시 시작하므로 음수 경과 시간도 만료로 처리
    fun lastAutoOpenSentAt(context: Context, packageName: String): Long {
        val sentAt = prefs(context).getLong(KEY_LAST_AUTO_OPEN_SENT_AT_PREFIX + packageName, 0L)
        if (sentAt == 0L) return 0L
        val age = SystemClock.elapsedRealtime() - sentAt
        if (age in 0L..AppConstants.AUTO_OPEN_SENT_EXPIRY_MS) return sentAt
        clearAutoOpenSentAt(context, packageName)
        return 0L
    }

    fun setLastAutoOpenSentAt(context: Context, packageName: String, value: Long) =
        prefs(context).edit().putLong(KEY_LAST_AUTO_OPEN_SENT_AT_PREFIX + packageName, value).apply()

    fun clearAutoOpenSentAt(context: Context, packageName: String) =
        prefs(context).edit().remove(KEY_LAST_AUTO_OPEN_SENT_AT_PREFIX + packageName).apply()

    // 일시정지한 음악 앱 패키지명 — 배달 끝난 후 정확한 앱을 재개하기 위해 저장
    fun activeMusicPackage(context: Context): String =
        prefs(context).getString(KEY_ACTIVE_MUSIC_PACKAGE, "") ?: ""

    fun setActiveMusicPackage(context: Context, packageName: String) =
        prefs(context).edit().putString(KEY_ACTIVE_MUSIC_PACKAGE, packageName).apply()

    fun clearActiveMusicPackage(context: Context) =
        prefs(context).edit().remove(KEY_ACTIVE_MUSIC_PACKAGE).apply()

    // 체험판 시작 시각 (epoch millis)
    fun trialStartDate(context: Context): Long = prefs(context).getLong(KEY_TRIAL_START_DATE, 0L)

    fun setTrialStartDate(context: Context, value: Long) = prefs(context).edit().putLong(KEY_TRIAL_START_DATE, value).apply()

    // 정식 버전 구매 여부 (로컬 캐시)
    fun isPurchased(context: Context): Boolean = prefs(context).getBoolean(KEY_PURCHASED, false)

    fun setPurchased(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_PURCHASED, value).apply()

    /** 체험 중이거나 구매 완료 시 true */
    fun isFeatureUnlocked(context: Context): Boolean {
        if (isPurchased(context)) return true
        val start = trialStartDate(context)
        if (start == 0L) return true // 아직 등록 전 — 첫 실행 허용
        val elapsed = System.currentTimeMillis() - start
        return elapsed < AppConstants.TRIAL_DAYS * 24 * 60 * 60 * 1000L
    }

    /** 체험 남은 일수 (만료 시 0) */
    fun trialRemainingDays(context: Context): Int {
        val start = trialStartDate(context)
        if (start == 0L) return AppConstants.TRIAL_DAYS
        val elapsed = System.currentTimeMillis() - start
        val remaining = AppConstants.TRIAL_DAYS * 24 * 60 * 60 * 1000L - elapsed
        return if (remaining <= 0) 0 else ((remaining / (24 * 60 * 60 * 1000L)) + 1).toInt()
    }
}
