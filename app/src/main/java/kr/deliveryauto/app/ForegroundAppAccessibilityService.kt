package kr.deliveryauto.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ForegroundAppAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())

    private var navigationTakeoverUntil = 0L
    private var deliveryExitGraceUntil = 0L
    private var pendingResumePackage: String? = null
    private var pendingResumeRunnable: Runnable? = null

    // [추가 2026-11-27] 신규주문 수락/거절 화면 띄우기 — 처리 상태는 OrderScreenSession 한 곳에서 관리
    private val orderScreenSession by lazy {
        OrderScreenSession(this) { packageName, success -> scheduleUiNodeDump(packageName, success) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        // TYPE_WINDOW_STATE_CHANGED 만 처리 — 포그라운드 앱 전환 시 발생
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val packageName = event.packageName?.toString() ?: return
        if (packageName == applicationContext.packageName) return

        // 체험판 만료 & 미구매 시 자동화 중단
        if (!AppPrefs.isFeatureUnlocked(this)) return

        // 비활성 윈도우(TMAP 플로팅 내비 위젯 등 오버레이)에서 온 이벤트 무시
        if (!isActiveWindow(event)) {
            NotificationLogWriter.appendDebugEvent(
                this, "foreground_event_skipped",
                "package" to packageName,
                "reason" to "inactive_window",
                "eventText" to event.text?.joinToString(" | ").orEmpty()
            )
            return
        }

        NotificationLogWriter.appendDebugEvent(
            this,
            "foreground_event",
            "package" to packageName,
            "eventType" to event.eventType,
            "eventText" to event.text?.joinToString(" | ").orEmpty()
        )

        val previousPackage = AppPrefs.lastForegroundPackage(this)

        handlePackageTransition(packageName, previousPackage, event)

        if (!AppPrefs.isMusicEnabled(this)) return

        val now = SystemClock.elapsedRealtime()

        handleNavigationForeground(packageName, now)

        if (handleDeliveryForeground(packageName, now)) return

        handleOtherForeground(packageName)
    }

    override fun onInterrupt() {
        cancelPendingResume()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        releaseOrderScreenSession()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        releaseOrderScreenSession()
        cancelPendingResume()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun releaseOrderScreenSession() {
        if (instance !== this) return
        instance = null
        orderScreenSession.cancel("accessibility_service_stopped")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        cancelPendingResume()
        navigationTakeoverUntil = 0L
        deliveryExitGraceUntil = 0L
        AppPrefs.setLastForegroundPackage(this, "")
        NotificationLogWriter.appendDebugEvent(this, "accessibility_service_connected")
    }

    private fun handlePackageTransition(packageName: String, previousPackage: String, event: AccessibilityEvent) {
        if (previousPackage == packageName) return

        if (previousPackage in AppConstants.DELIVERY_PACKAGES && packageName in AppConstants.NAVIGATION_PACKAGES) {
            NotificationLogWriter.appendNavigationTransition(
                this,
                previousPackage,
                packageName,
                event.eventType,
                event.text?.joinToString(" | ").orEmpty()
            )
            NotificationLogWriter.appendDebugEvent(
                this,
                "foreground_transition",
                "fromPackage" to previousPackage,
                "toPackage" to packageName,
                "eventType" to event.eventType,
                "selectedNavi" to AppPrefs.selectedNavi(this)
            )
        }

        if (previousPackage in AppConstants.DELIVERY_PACKAGES && packageName !in AppConstants.DELIVERY_PACKAGES) {
            deliveryExitGraceUntil = SystemClock.elapsedRealtime() + AppConstants.DELIVERY_EXIT_GRACE_MS
            AppPrefs.setTargetActive(this, false)
            AppPrefs.setNavSessionActive(this, false)
            NotificationLogWriter.appendDebugEvent(
                this,
                "delivery_foreground_exit",
                "fromPackage" to previousPackage,
                "toPackage" to packageName,
                "graceMs" to AppConstants.DELIVERY_EXIT_GRACE_MS
            )
        }

        // grace 기간 중 배달앱의 빈 텍스트 이벤트(쿠팡 flicker)는 lastForeground 업데이트 생략
        // → runnable이 이전 내비 패키지를 기억한 채 재개 처리할 수 있음
        val isGraceFlicker = packageName in AppConstants.DELIVERY_PACKAGES &&
            SystemClock.elapsedRealtime() < deliveryExitGraceUntil &&
            event.text?.joinToString(" | ").orEmpty().isBlank()
        if (!isGraceFlicker) {
            AppPrefs.setLastForegroundPackage(this, packageName)
        }
    }

    // 내비 앱 포그라운드 진입 시 음악 관리만 처리
    // 네비 리다이렉트는 NavigationRedirectActivity(Intent 기반)에서 전담
    private fun handleNavigationForeground(packageName: String, now: Long) {
        if (packageName !in AppConstants.NAVIGATION_PACKAGES) return

        if (!AppPrefs.isTargetActive(this)) return

        navigationTakeoverUntil = now + AppConstants.NAVIGATION_TAKEOVER_MS
        AppPrefs.setTargetActive(this, false)
        AppPrefs.setNavSessionActive(this, true)
        NotificationLogWriter.appendDebugEvent(
            this,
            "navigation_foreground_entered",
            "package" to packageName,
            "takeoverUntilMs" to navigationTakeoverUntil
        )
    }

    private fun handleDeliveryForeground(packageName: String, now: Long): Boolean {
        if (packageName !in AppConstants.DELIVERY_PACKAGES) return false

        if (now < deliveryExitGraceUntil) {
            // autoOpen으로 직접 전환 중인 앱이면 exit_grace 면제
            // (배민 사용 중 쿠팡 신규주문 → 배민 exit_grace 중 쿠팡 포그라운드 이벤트가 무시되는 문제 방지)
            if (AppPrefs.lastAutoOpenSentAt(this, packageName) > 0L) {
                NotificationLogWriter.appendDebugEvent(
                    this,
                    "exit_grace_bypassed",
                    "package" to packageName,
                    "reason" to "auto_open_in_progress"
                )
            } else {
                NotificationLogWriter.appendDebugEvent(
                    this,
                    "delivery_event_ignored",
                    "package" to packageName,
                    "reason" to "exit_grace",
                    "remainingMs" to (deliveryExitGraceUntil - now)
                )
                return true
            }
        }

        captureDeliveryDestination()
        cancelPendingResume()

        if (now < navigationTakeoverUntil) {
            NotificationLogWriter.appendDebugEvent(
                this,
                "delivery_event_ignored",
                "package" to packageName,
                "reason" to "navigation_takeover_window",
                "remainingMs" to (navigationTakeoverUntil - now)
            )
            return true
        }

        // contentIntent.send() 이후 실제 포그라운드 진입 여부 및 지연 시간 확인
        val autoOpenSentAt = AppPrefs.lastAutoOpenSentAt(this, packageName)
        if (autoOpenSentAt > 0L) {
            val elapsedMs = now - autoOpenSentAt
            NotificationLogWriter.appendDebugEvent(
                this,
                "delivery_app_foreground_confirmed",
                "package" to packageName,
                "elapsedMs" to elapsedMs,
                "slow" to (elapsedMs > 2000L)
            )
            AppPrefs.clearAutoOpenSentAt(this, packageName)

            // [기존 2026-11-02] UI 노드 덤프만 수행 (진단용)
            // [변경 2026-11-10] 배민 신규배달 배너 자동 클릭 추가
            //   배민은 launchIntent로 열면 배차대기(메인) 화면이 뜨고,
            //   주황색 배너("신규배달 N건을 수락해주세요")를 눌러야 수락 화면으로 이동.
            //   AccessibilityService로 해당 배너를 찾아 자동 클릭.
            // [변경 2026-11-23] 쿠팡 배너 자동 클릭 추가
            //   배달 중 추가 주문 시 상단 파란 배너("[1건 단일] 2,572원 / 0.9km")를 클릭해야
            //   수락 화면으로 이동하는데, 기존에는 앱 전환만 하고 배너 클릭이 없었음.
            //   쿠팡 배너는 "원 /" 패턴 + ImageView clickable 노드로 식별.
            // [이전] if (packageName == AppConstants.PKG_BAEMIN) {
            // [이전]     tryClickBaeminAcceptBanner(packageName, attempt = 0)
            // [이전] }
            // [변경 2026-11-27] 배너 클릭을 이 이벤트 경로에서 제거
            //   이미 배달앱을 보고 있으면 TYPE_WINDOW_STATE_CHANGED 가 안 올 수 있고,
            //   음악 설정이 꺼지면 이 함수가 호출되지 않아 클릭도 꺼졌음.
            //   → MusicNotificationListener 가 requestOrderScreen() 으로 직접 시작한다. (두 번 클릭 방지)
            //   UI 노드 덤프는 처리 결과가 나온 뒤 scheduleUiNodeDump() 에서 수행.
            // [이전] if (packageName == AppConstants.PKG_BAEMIN) {
            // [이전]     tryClickBaeminAcceptBanner(packageName, attempt = 0)
            // [이전] } else if (packageName == AppConstants.PKG_COUPANG_EATS) {
            // [이전]     tryClickCoupangOrderBanner(packageName, attempt = 0)
            // [이전] }
            // [이전] handler.postDelayed({
            // [이전]     dumpUiNodesForDiagnostics(packageName)
            // [이전] }, 1500L)
        }

        AppPrefs.setNavSessionActive(this, false)

        if (!AppPrefs.isTargetActive(this)) {
            AppPrefs.setTargetActive(this, true)
            if (MusicSessionHelper.isAnyMusicPlaying(this)) {
                MusicSessionHelper.pauseActivePlayer(this)
                NotificationLogWriter.appendDebugEvent(
                    this,
                    "music_pause_triggered",
                    "package" to packageName,
                    "reason" to "delivery_foreground"
                )
            } else if (AppPrefs.isAutoPaused(this) &&
                !MusicSessionHelper.isPaused(this, AppPrefs.activeMusicPackage(this).ifBlank { MusicSessionHelper.YOUTUBE_MUSIC })) {
                // 음악이 PAUSED 상태가 아닌데 autoPaused=true → stale 플래그 초기화
                // STATE_PAUSED는 우리가 일시정지한 정상 상태이므로 stale로 판단하지 않음
                AppPrefs.setAutoPaused(this, false)
                NotificationLogWriter.appendDebugEvent(
                    this,
                    "auto_paused_flag_cleared",
                    "package" to packageName,
                    "reason" to "stale_flag_on_delivery_foreground"
                )
            }
        }
        return true
    }

    private fun handleOtherForeground(packageName: String) {
        if (!AppPrefs.isAutoPaused(this)) return

        when (packageName) {
            in AppConstants.SYSTEM_DIALOG_PACKAGES -> {
                NotificationLogWriter.appendDebugEvent(
                    this, "resume_deferred", "package" to packageName, "reason" to "system_dialog"
                )
                scheduleResumeAfterDeliveryExit(packageName, AppConstants.RESUME_DELAY_SYSTEM_DIALOG_MS)
            }
            in AppConstants.OVERLAY_TRANSITION_PACKAGES -> {
                NotificationLogWriter.appendDebugEvent(
                    this, "resume_deferred", "package" to packageName, "reason" to "overlay_transition"
                )
                scheduleResumeAfterDeliveryExit(packageName, AppConstants.RESUME_DELAY_OVERLAY_MS)
            }
            else -> {
                NotificationLogWriter.appendDebugEvent(
                    this, "resume_scheduled", "package" to packageName
                )
                scheduleResumeAfterDeliveryExit(packageName, AppConstants.RESUME_DELAY_DEFAULT_MS)
            }
        }
    }

    private fun captureDeliveryDestination() {
        val root = rootInActiveWindow ?: return
        val candidates = mutableListOf<String>()
        collectNodeText(root, candidates, 0)
        val picked = pickDestinationCandidate(candidates) ?: return

        AppPrefs.setLastDeliveryDestinationText(this, picked)
        AppPrefs.setLastDeliveryDestinationAt(this, SystemClock.elapsedRealtime())
        NotificationLogWriter.appendNavigationIntent(
            this,
            Intent(Intent.ACTION_VIEW, Uri.parse("about:blank")),
            AppPrefs.selectedNavi(this),
            result = "captured_destination:$picked"
        )
        NotificationLogWriter.appendDebugEvent(
            this,
            "delivery_destination_captured",
            "picked" to picked,
            "candidateCount" to candidates.size
        )
    }

    private fun collectNodeText(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > AppConstants.DEST_TEXT_DEPTH_LIMIT) return

        node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let(out::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let(out::add)

        for (i in 0 until node.childCount) {
            try {
                collectNodeText(node.getChild(i), out, depth + 1)
            } catch (_: Exception) { }
        }
    }

    private fun pickDestinationCandidate(lines: List<String>): String? {
        val cleaned = lines
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in AppConstants.DEST_TEXT_MIN_LEN..AppConstants.DEST_TEXT_MAX_LEN }
            .distinct()
            .filterNot { line -> isUiNoise(line) }

        cleaned.firstOrNull { line -> containsKeyword(line) }?.let { keywordLine ->
            val trimmed = keywordLine.substringAfter(':', keywordLine)
                .substringAfter(' ', keywordLine)
                .trim()
            return if (trimmed.isNotBlank()) trimmed else keywordLine
        }

        return cleaned.firstOrNull { line -> looksLikeAddress(line) } ?: cleaned.maxByOrNull { it.length }
    }

    private fun isUiNoise(line: String): Boolean {
        val englishNoise = listOf(
            "TMAP", "Kakao", "Naver", "route", "search", "direction",
            "delivery", "navigate", "cancel", "call", "close", "open"
        ).any { token -> line.contains(token, ignoreCase = true) }
        if (englishNoise) return true

        // 배달앱 공통 UI 문구 — 실제 주소가 아닌 안내/상태 텍스트
        val koreanNoise = listOf(
            "배달을 시작",   // 쿠팡이츠 대기화면
            "시작해보세요",
            "완료 시 최대",  // 배민 수익 안내
            "수락",
            "거절",
            "픽업",
            "배달비",
            "예상 소요",
            "평균",
            "건",
            "\uAD50\uD1B5\uBE44",   // 교통비
            "\uC218\uB839 \uAC74\uC218", // 수령 건수
            "\u27A1",               // ➔ 화살표 기호
            "➔",
            "→",
            // 쿠팡이츠 배달파트너 특유 노이즈
            "리워드 프로그램",
            "도착시간 임박",
            "보험에 가입",
            "순서변경불가",
            "운행시작",
            "탭 ",              // "탭 N개 중 N번째" 패턴
            "배달 파트너",
            "대기배달",
            // 지도/검색 버튼 텍스트 — "지도앱으로 검색하기" 등 UI 문구
            "검색하기",
            "지도앱",
            // 배민 배차대기 화면 텍스트 — 실제 배달 목적지가 아닌 대기 상태 안내 문구
            // "배차대기중_상단_마이페이지_버튼", "위치와 가까운 배차를 찾고 있어요" 등 포함
            "배차대기",
            "배차를 찾",
            "가까운 배차",
            "주문을 찾는 중",
            // 배민 배달료 안내 문구 — 실제 주소가 아닌 UI 텍스트
            "실제 배달료와 다를 수 있"
        ).any { token -> line.contains(token) }
        return koreanNoise
    }

    private fun containsKeyword(line: String): Boolean {
        return listOf(
            "\uBAA9\uC801\uC9C0", "\uB3C4\uCC29\uC9C0", "\uBC30\uB2EC\uC9C0",
            "\uC8FC\uC18C", "\uC704\uCE58", "\uC7A5\uC18C"
        ).any { line.contains(it) }
    }

    private fun looksLikeAddress(line: String): Boolean {
        // 행정단위 글자가 단어 끝에 붙어야 주소 — "완료 시 최대"의 '시'처럼 접속사로 쓰인 경우 배제
        val pattern = Regex(
            "(?:[가-힣]+(?:시|도|군|구|읍|면|동|로|길|대로))" +
            "|\\d+[-\\s]?\\d*[동층호]"
        )
        return pattern.containsMatchIn(line)
    }

    private fun scheduleResumeAfterDeliveryExit(packageName: String, delayMs: Long) {
        cancelPendingResume()
        pendingResumePackage = packageName
        val runnable = Runnable {
            if (pendingResumePackage != packageName) return@Runnable
            val currentPackage = AppPrefs.lastForegroundPackage(this)
            if (currentPackage in AppConstants.DELIVERY_PACKAGES ||
                currentPackage in AppConstants.SYSTEM_DIALOG_PACKAGES ||
                currentPackage in AppConstants.OVERLAY_TRANSITION_PACKAGES) {
                pendingResumeRunnable?.let { handler.postDelayed(it, delayMs) }
                return@Runnable
            }
            pendingResumePackage = null
            pendingResumeRunnable = null
            MusicSessionHelper.resumeIfAutoPaused(this)
        }
        pendingResumeRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun cancelPendingResume() {
        pendingResumeRunnable?.let { handler.removeCallbacks(it) }
        pendingResumeRunnable = null
        pendingResumePackage = null
    }

    // [변경 2026-11-27] 아래 배너 클릭 코드는 OrderScreenSession.kt 로 옮기며 비활성화 (이력 보존)
    //   - 배민: "찾았는데 clicked=false" 이면 재시도하지 않았음
    //   - 쿠팡: 클릭 결과와 관계없이 1회로 끝났고, 바로 뜬 수락 화면도 실패로 기록했음
    //   - rootInActiveWindow 가 null 이면 로그/재시도 없이 끝났음

    // // [추가 2026-11-10] 배민 신규배달 배너 자동 클릭
    // // 배민 앱 전환 직후 주황색 배너("신규배달 N건을 수락해주세요")를 찾아 클릭.
    // // 배너가 아직 렌더링 안 됐을 수 있으므로 최대 3회 재시도 (500ms 간격).
    // private fun tryClickBaeminAcceptBanner(packageName: String, attempt: Int) {
    //     if (attempt >= BAEMIN_BANNER_MAX_RETRY) {
    //         NotificationLogWriter.appendDebugEvent(
    //             this, "baemin_banner_click_failed",
    //             "package" to packageName,
    //             "reason" to "max_retry_reached",
    //             "attempts" to attempt
    //         )
    //         return
    //     }

    //     handler.postDelayed({
    //         try {
    //             val root = rootInActiveWindow ?: return@postDelayed
    //             val bannerNode = findBaeminAcceptBanner(root)
    //             if (bannerNode != null) {
    //                 val clicked = clickNodeOrParent(bannerNode)
    //                 NotificationLogWriter.appendDebugEvent(
    //                     this, "baemin_banner_click_result",
    //                     "package" to packageName,
    //                     "text" to (bannerNode.text?.toString() ?: bannerNode.contentDescription?.toString()).orEmpty(),
    //                     "clicked" to clicked,
    //                     "attempt" to attempt
    //                 )
    //                 bannerNode.recycle()
    //             } else {
    //                 NotificationLogWriter.appendDebugEvent(
    //                     this, "baemin_banner_not_found",
    //                     "package" to packageName,
    //                     "attempt" to attempt
    //                 )
    //                 // 배너 아직 안 뜸 → 재시도
    //                 tryClickBaeminAcceptBanner(packageName, attempt + 1)
    //             }
    //             root.recycle()
    //         } catch (_: Exception) {
    //             tryClickBaeminAcceptBanner(packageName, attempt + 1)
    //         }
    //     }, BAEMIN_BANNER_CLICK_DELAY_MS)
    // }

    // /** "수락해주세요" 텍스트가 포함된 배민 신규배달 배너 노드를 찾는다 */
    // // [이전 2026-11-10] 텍스트 노드를 그대로 반환 → clickable이 아닌 텍스트 노드라 클릭 실패
    // // [변경 2026-11-23] 텍스트 노드를 찾은 뒤, 해당 노드 또는 부모 중 clickable한 노드를 반환
    // //   배민 앱 업데이트로 "수락해주세요" 텍스트 노드 자체가 clickable이 아니게 변경됨.
    // //   텍스트 노드를 찾되, clickable한 조상 노드를 찾아 반환하도록 수정.
    // //   그래도 없으면 텍스트 노드 자체를 반환 (ACTION_CLICK 시도라도 함).
    // private fun findBaeminAcceptBanner(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    //     // 방법1: 텍스트로 검색 — "수락해주세요" 포함 노드
    //     val nodes = root.findAccessibilityNodeInfosByText("수락해주세요")
    //     if (!nodes.isNullOrEmpty()) {
    //         val textNode = nodes[0]
    //         // [추가 2026-11-23] clickable한 부모를 먼저 찾아 반환
    //         val clickableAncestor = findClickableAncestor(textNode)
    //         if (clickableAncestor != null) {
    //             textNode.recycle()
    //             return clickableAncestor
    //         }
    //         // clickable 부모 없으면 텍스트 노드 자체 반환 (기존 동작)
    //         return textNode
    //     }
    //     // 방법2: contentDescription으로 검색 — "ai-mode-notification-item" 패턴
    //     return findNodeByDescription(root, "ai-mode-notification-item", 0)
    // }

    // // [추가 2026-11-23] clickable한 조상 노드를 찾아 반환
    // private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    //     var parent = node.parent
    //     var depth = 0
    //     while (parent != null && depth < 10) {
    //         if (parent.isClickable) return parent
    //         val grandParent = parent.parent
    //         parent.recycle()
    //         parent = grandParent
    //         depth++
    //     }
    //     parent?.recycle()
    //     return null
    // }

    // private fun findNodeByDescription(node: AccessibilityNodeInfo?, descPrefix: String, depth: Int): AccessibilityNodeInfo? {
    //     if (node == null || depth > 10) return null
    //     val desc = node.contentDescription?.toString().orEmpty()
    //     if (desc.startsWith(descPrefix)) return node
    //     for (i in 0 until node.childCount) {
    //         try {
    //             val child = node.getChild(i) ?: continue
    //             val found = findNodeByDescription(child, descPrefix, depth + 1)
    //             if (found != null) return found
    //             child.recycle()
    //         } catch (_: Exception) { }
    //     }
    //     return null
    // }

    // /** 노드 자체를 클릭하고, 안 되면 클릭 가능한 부모를 찾아 클릭 */
    // private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
    //     if (node.isClickable) {
    //         return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    //     }
    //     // 자기 자신이 클릭 불가면 부모를 타고 올라감
    //     var parent = node.parent
    //     var depth = 0
    //     while (parent != null && depth < 5) {
    //         if (parent.isClickable) {
    //             val result = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    //             parent.recycle()
    //             return result
    //         }
    //         val grandParent = parent.parent
    //         parent.recycle()
    //         parent = grandParent
    //         depth++
    //     }
    //     parent?.recycle()
    //     return false
    // }

    // // [추가 2026-11-23] 쿠팡 신규주문 배너 자동 클릭
    // // 배달 중 추가 주문이 오면 쿠팡은 화면 상단에 파란색 배너를 표시함.
    // // 예: "[1건 단일] 2,572원 / 0.9km", "[즉시] 2건 묶음 / 9,168원 / 7.0km"
    // // 이 배너는 ImageView clickable 노드이며, contentDescription에 "원 /" 패턴이 포함됨.
    // // 배너를 찾아 클릭하면 수락/거절 화면으로 이동.
    // private fun tryClickCoupangOrderBanner(packageName: String, attempt: Int) {
    //     if (attempt >= COUPANG_BANNER_MAX_RETRY) {
    //         NotificationLogWriter.appendDebugEvent(
    //             this, "coupang_banner_click_failed",
    //             "package" to packageName,
    //             "reason" to "max_retry_reached",
    //             "attempts" to attempt
    //         )
    //         return
    //     }

    //     handler.postDelayed({
    //         try {
    //             val root = rootInActiveWindow ?: return@postDelayed
    //             val bannerNode = findCoupangOrderBanner(root)
    //             if (bannerNode != null) {
    //                 val clicked = bannerNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    //                 NotificationLogWriter.appendDebugEvent(
    //                     this, "coupang_banner_click_result",
    //                     "package" to packageName,
    //                     "desc" to (bannerNode.contentDescription?.toString()).orEmpty(),
    //                     "clicked" to clicked,
    //                     "attempt" to attempt
    //                 )
    //                 bannerNode.recycle()
    //             } else {
    //                 NotificationLogWriter.appendDebugEvent(
    //                     this, "coupang_banner_not_found",
    //                     "package" to packageName,
    //                     "attempt" to attempt
    //                 )
    //                 // 배너 아직 안 뜸 → 재시도
    //                 tryClickCoupangOrderBanner(packageName, attempt + 1)
    //             }
    //             root.recycle()
    //         } catch (_: Exception) {
    //             tryClickCoupangOrderBanner(packageName, attempt + 1)
    //         }
    //     }, COUPANG_BANNER_CLICK_DELAY_MS)
    // }

    // /** 쿠팡 신규주문 배너 노드를 찾는다 — "원 /" 패턴이 포함된 clickable ImageView */
    // // 로그 근거:
    // //   desc="[1건 단일] 2,572원 / 0.9km" | class=ImageView | clickable
    // //   desc="9,168원" (이건 수락화면 내부 금액이므로 "원 /" 패턴으로 구분)
    // private fun findCoupangOrderBanner(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    //     return findCoupangBannerNode(root, 0)
    // }

    // private fun findCoupangBannerNode(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
    //     if (node == null || depth > 15) return null
    //     val desc = node.contentDescription?.toString().orEmpty()
    //     // 배너 식별: "원 /" 패턴 포함 + clickable (예: "[1건 단일] 2,572원 / 0.9km")
    //     if (desc.contains("원 /") && node.isClickable) {
    //         return node
    //     }
    //     for (i in 0 until node.childCount) {
    //         try {
    //             val child = node.getChild(i) ?: continue
    //             val found = findCoupangBannerNode(child, depth + 1)
    //             if (found != null) return found
    //             child.recycle()
    //         } catch (_: Exception) { }
    //     }
    //     return null
    // }

    // companion object {
    //     private const val BAEMIN_BANNER_CLICK_DELAY_MS = 500L
    //     private const val BAEMIN_BANNER_MAX_RETRY = 3
    //     private const val COUPANG_BANNER_CLICK_DELAY_MS = 800L  // Flutter 렌더링이 느려 배민보다 길게
    //     private const val COUPANG_BANNER_MAX_RETRY = 3
    // }

    companion object {
        // 알림 수신 서비스가 접근성 서비스에 직접 요청하기 위한 참조 (연결 중일 때만 값이 있음)
        @Volatile
        private var instance: ForegroundAppAccessibilityService? = null

        /** 신규주문의 수락/거절 화면 띄우기를 시작한다. 접근성 서비스가 꺼져 있으면 알람으로 알린다. */
        fun requestOrderScreen(context: Context, packageName: String) {
            val service = instance
            if (service == null) {
                NotificationLogWriter.appendDebugEvent(
                    context, "order_screen_result",
                    "package" to packageName,
                    "result" to "failed",
                    "reason" to "accessibility_service_not_connected"
                )
                OrderAlertPlayer.play(context, packageName)
                return
            }
            service.orderScreenSession.start(packageName)
        }
    }

    // [추가 2026-11-27] 성공 시에는 수락 화면이 그려질 시간을 준 뒤, 실패 시에는 바로 덤프
    private fun scheduleUiNodeDump(packageName: String, success: Boolean) {
        val delayMs = if (success) AppConstants.ORDER_SCREEN_DUMP_DELAY_MS else 0L
        handler.postDelayed({ dumpUiNodesForDiagnostics(packageName) }, delayMs)
    }

    // [추가 2026-11-02] 신규주문 앱전환 직후 화면 UI 노드 덤프 (진단용)
    // 배달앱의 수락/거절 버튼 텍스트, 클래스명, 클릭 가능 여부를 로그에 기록.
    // AccessibilityService로 수락/거절 화면 자동 포커싱 구현 시 참고 데이터.
    private fun dumpUiNodesForDiagnostics(packageName: String) {
        try {
            val root = rootInActiveWindow ?: return
            // [추가 2026-11-27] 다른 앱 화면의 글자는 기록하지 않음
            if (root.packageName?.toString() != packageName) return
            val nodes = mutableListOf<String>()
            collectUiNodes(root, nodes, 0)
            if (nodes.isEmpty()) return

            NotificationLogWriter.appendDebugEvent(
                this,
                "ui_node_dump",
                "package" to packageName,
                "nodeCount" to nodes.size,
                "nodes" to nodes.joinToString("\n")
            )
        } catch (e: Exception) {
            NotificationLogWriter.appendDebugEvent(
                this, "ui_node_dump_error",
                "package" to packageName,
                "error" to "${e.javaClass.simpleName}: ${e.message}"
            )
        }
    }

    private fun collectUiNodes(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 15) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val className = node.className?.toString()?.substringAfterLast('.').orEmpty()
        val clickable = node.isClickable
        val enabled = node.isEnabled

        // 텍스트나 contentDescription이 있는 노드, 또는 클릭 가능한 노드만 기록
        if (text.isNotEmpty() || desc.isNotEmpty() || clickable) {
            val indent = "  ".repeat(depth)
            val props = mutableListOf<String>()
            if (text.isNotEmpty()) props.add("text=\"$text\"")
            if (desc.isNotEmpty()) props.add("desc=\"$desc\"")
            props.add("class=$className")
            if (clickable) props.add("clickable")
            if (!enabled) props.add("disabled")
            out.add("$indent${props.joinToString(" | ")}")
        }

        for (i in 0 until node.childCount) {
            try {
                collectUiNodes(node.getChild(i), out, depth + 1)
            } catch (_: Exception) { }
        }
    }

    // 이벤트가 실제 포그라운드(활성) 윈도우에서 온 것인지 확인
    // 내비 앱만 선별 필터링:
    //   - 창이 활성 상태면 항상 통과
    //   - 창이 비활성이고 직전 포그라운드가 배달앱이면 오버레이로 판단 → 무시
    //   - 창이 비활성이고 직전 포그라운드가 배달앱이 아니면 전환 중으로 판단 → 통과
    // 내비 외 앱은 필터링 없이 처리
    private fun isActiveWindow(event: AccessibilityEvent): Boolean {
        val packageName = event.packageName?.toString() ?: return true
        if (packageName !in AppConstants.NAVIGATION_PACKAGES) return true

        return try {
            val windowId = event.windowId
            if (windowId == -1) return true
            val window = windows?.find { it.id == windowId } ?: return true
            if (window.isActive) return true
            // 비활성 창 — 배달앱이 직전 포그라운드이거나 grace 기간 내이면 오버레이로 판단 → 무시
            // grace 기간 이후라면 전환 중으로 판단 → 허용
            val lastForeground = AppPrefs.lastForegroundPackage(this)
            if (lastForeground in AppConstants.DELIVERY_PACKAGES) return false
            if (SystemClock.elapsedRealtime() < deliveryExitGraceUntil) return false
            true
        } catch (_: Exception) {
            true
        }
    }

}
