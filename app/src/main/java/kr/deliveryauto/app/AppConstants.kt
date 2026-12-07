package kr.deliveryauto.app

object AppConstants {
    // Music apps
    const val PKG_YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"
    const val PKG_SPOTIFY = "com.spotify.music"
    // [이전] const val PKG_MELON = "com.music.melon" (실기기 확인 결과 잘못된 패키지명)
    const val PKG_MELON = "com.iloen.melon"
    // [이전] const val PKG_GENIE = "com.kt.genie" (실기기 확인 결과 잘못된 패키지명)
    const val PKG_GENIE = "com.ktmusic.geniemusic"
    const val PKG_BUGS = "com.neowiz.android.bugs"
    val SUPPORTED_MUSIC_APPS = listOf(
        PKG_YOUTUBE_MUSIC,
        PKG_SPOTIFY,
        PKG_MELON,
        PKG_GENIE,
        PKG_BUGS
    )

    // Delivery apps
    const val PKG_BAEMIN = "com.woowahan.bros"
    const val PKG_COUPANG_EATS = "com.coupang.mobile.eats.courier"
    val DELIVERY_PACKAGES = setOf(PKG_BAEMIN, PKG_COUPANG_EATS)

    fun deliveryAppName(packageName: String): String = when (packageName) {
        PKG_BAEMIN -> "배민"
        PKG_COUPANG_EATS -> "쿠팡"
        else -> packageName
    }

    // Notification matching
    const val BAEMIN_CHANNEL_NEW_ORDER = "BROS_DELIVERY_ALLOCATION_NOTI"
    const val BAEMIN_TITLE_NEW_ORDER = "신규배달"
    const val BAEMIN_TEXT_NEW_ORDER = "새로운 배달이 배정되었습니다."
    const val COUPANG_CHANNEL_NEW_ORDER = "COURIER_ASSIGNMENT"
    const val COUPANG_TEXT_NEW_ORDER = "주문"

    // Navigation apps
    const val PKG_TMAP = "com.skt.tmap.ku"
    const val PKG_KAKAONAVI = "com.locnall.KimGiSa"
    const val PKG_KAKAOMAP = "net.daum.android.map"
    const val PKG_NAVERMAP = "com.nhn.android.nmap"
    val NAVIGATION_PACKAGES = setOf(PKG_TMAP, PKG_KAKAONAVI, PKG_KAKAOMAP, PKG_NAVERMAP)

    // Navigation app identifiers (stored in prefs)
    const val NAVI_TMAP = "TMAP"
    const val NAVI_KAKAONAVI = "KAKAONAVI"
    const val NAVI_KAKAOMAP = "KAKAOMAP"
    const val NAVI_NAVER = "NAVER"

    // 카카오내비 딥링크용 앱키 (카카오 개발자 콘솔 > 내 애플리케이션 > 앱 키 > REST API 키)
    const val KAKAONAVI_APP_KEY = ""

    fun naviPackageOf(navi: String): String = when (navi) {
        NAVI_KAKAONAVI -> PKG_KAKAONAVI
        NAVI_KAKAOMAP -> PKG_KAKAOMAP
        NAVI_NAVER -> PKG_NAVERMAP
        else -> PKG_TMAP
    }

    // Timing (ms)
    const val DELIVERY_EXIT_GRACE_MS = 1200L
    const val NAVIGATION_TAKEOVER_MS = 1500L
    const val RESUME_DELAY_SYSTEM_DIALOG_MS = 1500L
    const val RESUME_DELAY_OVERLAY_MS = 2500L
    const val RESUME_DELAY_DEFAULT_MS = 1000L
    const val NAV_FALLBACK_RATE_LIMIT_MS = 1500L
    const val DELIVERY_DEST_CACHE_EXPIRY_MS = 10 * 60 * 1000L
    const val DELIVERY_AUTO_OPEN_DEDUPE_MS = 2000L
    const val LAUNCH_INTENT_DELAY_MS = 600L    // 알림음이 시작된 후 앱 전환 (즉시 전환 시 Android가 알림음 억제)
    // [추가 2026-12-07] 배민은 "딩동~ 배달 주문~" 음성이 끝난 뒤 전환 (600ms 전환 시 "딩동"만 나오고 끊김)
    const val BAEMIN_LAUNCH_DELAY_MS = 2000L
    const val CONTENT_INTENT_DELAY_MS = 1500L  // launchIntent 발동 후 주문화면 딥링크 (포그라운드 확인 대기)
    // 연속 알림으로 인한 알림음 억제 감지 임계값 — 같은 앱에서 이 시간 이내에 알림이 연속 도착하면 Android가 신규주문 알림음을 억제할 수 있음
    const val NOTIFICATION_SOUND_SUPPRESS_THRESHOLD_MS = 150L

    // [추가 2026-11-27] 신규주문 수락/거절 화면 띄우기 (OrderScreenSession)
    // [이전] 배민 500ms x 3회, 쿠팡 800ms x 3회 — 못 찾았을 때만 재시도
    const val ORDER_SCREEN_TIMEOUT_MS = 6000L          // 재시도 전체 시간
    const val ORDER_SCREEN_RETRY_INTERVAL_MS = 600L    // 화면 확인 간격
    const val ORDER_SCREEN_VERIFY_DELAY_MS = 1200L     // 누른 뒤 결과를 확인하기까지 대기
    const val ORDER_SCREEN_GONE_CONFIRM_COUNT = 2      // 배너가 연속으로 이만큼 안 보이면 성공
    const val ORDER_SCREEN_TAP_DURATION_MS = 50L       // 화면 터치 지속 시간
    const val ORDER_SCREEN_DUMP_DELAY_MS = 1000L       // 성공 후 화면 덤프까지 대기
    const val ORDER_SCREEN_NODE_DEPTH_LIMIT = 30
    const val ORDER_SCREEN_CLICKABLE_PARENT_LIMIT = 10
    const val ORDER_ALARM_DURATION_MS = 5000L          // 실패 알람 지속 시간
    const val AUTO_OPEN_SENT_EXPIRY_MS = 10_000L       // 앱 열기 요청 기록의 유효 시간

    // 배너 식별 문구
    const val BAEMIN_BANNER_TEXT_NEW_ORDER = "신규배달"
    const val BAEMIN_BANNER_TEXT_ACCEPT = "수락해주세요"
    const val COUPANG_BANNER_DESC = "원 /"
    // 글자가 정확히 일치하는 요소가 보이면 수락/거절 화면으로 판단하고 아무것도 누르지 않음
    //   "주문 수락"은 쿠팡 로그(2026-11-27)로 확인. 나머지는 배민 수락 화면 로그가 없어 추정값.
    val ORDER_ACCEPT_SCREEN_LABELS = setOf(
        "주문 수락", "주문 거절", "배달 수락", "수락", "수락하기", "거절", "거절하기"
    )

    // 쿠팡 → 잘못된 네비 실행 시, 해당 네비 화면에서 목적지 텍스트 스캔
    const val NAVI_DEST_SCAN_DELAY_MS = 1500L      // 첫 스캔 전 대기 (네비 UI 로딩 대기)
    const val NAVI_DEST_SCAN_INTERVAL_MS = 1000L   // 재시도 간격
    const val NAVI_DEST_SCAN_TIMEOUT_MS = 10_000L  // 최대 스캔 시간

    // Intent extra: 리다이렉트 전 실행 중이던 네비 패키지 (종료 대상)
    const val EXTRA_REDIRECT_FROM_PKG = "redirect_from_pkg"

    // System packages (resume scheduling special cases)
    val SYSTEM_DIALOG_PACKAGES = setOf(
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.android.permissioncontroller"
    )
    val OVERLAY_TRANSITION_PACKAGES = setOf(
        "com.sec.android.app.launcher",
        "com.android.systemui"
    )

    // UI text capture
    const val DEST_TEXT_DEPTH_LIMIT = 12
    const val DEST_TEXT_MIN_LEN = 4
    const val DEST_TEXT_MAX_LEN = 80

    // Support
    const val SUPPORT_EMAIL = "kr.deliveryauto@gmail.com"

    // Billing
    const val PRODUCT_ID_PREMIUM = "premium_unlock"
    const val TRIAL_DAYS = 3
}
