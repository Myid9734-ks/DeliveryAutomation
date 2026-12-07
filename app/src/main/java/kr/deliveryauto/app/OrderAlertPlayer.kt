package kr.deliveryauto.app

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper

// [추가 2026-11-27] 수락/거절 화면을 띄우지 못했을 때만 휴대폰 기본 알람음을 잠깐 울린다.
//   배민 자체 알림음이 "딩동"에서 끊기는 경우에도 사용자가 알 수 있게 하기 위함.
object OrderAlertPlayer {

    private val handler = Handler(Looper.getMainLooper())
    private var ringtone: Ringtone? = null
    private var playingPackage: String? = null
    private val autoStop = Runnable { stopCurrent() }

    fun play(context: Context, packageName: String) {
        stopCurrent()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val next = RingtoneManager.getRingtone(context.applicationContext, uri)
            if (next == null) {
                log(context, "order_alert_sound_failed", packageName, "no_ringtone")
                return
            }
            next.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            ringtone = next
            playingPackage = packageName
            next.play()
            // 알람음은 반복 재생될 수 있어 일정 시간 뒤 강제 정지
            handler.postDelayed(autoStop, AppConstants.ORDER_ALARM_DURATION_MS)
            log(context, "order_alert_sound_played", packageName, "order_screen_failed")
        } catch (e: Exception) {
            log(context, "order_alert_sound_failed", packageName, "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** 해당 앱 때문에 울리는 알람만 멈춘다 */
    fun stop(packageName: String) {
        if (playingPackage == packageName) stopCurrent()
    }

    private fun stopCurrent() {
        handler.removeCallbacks(autoStop)
        try {
            ringtone?.stop()
        } catch (_: Exception) {
            // 이미 해제된 재생기 — 아래에서 참조만 비우면 된다
        }
        ringtone = null
        playingPackage = null
    }

    private fun log(context: Context, event: String, packageName: String, reason: String) {
        NotificationLogWriter.appendDebugEvent(context, event, "package" to packageName, "reason" to reason)
    }
}
