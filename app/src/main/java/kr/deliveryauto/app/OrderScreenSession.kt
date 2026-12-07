package kr.deliveryauto.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo

// [추가 2026-11-27] 신규주문 1건의 "수락/거절 화면 띄우기"를 끝까지 책임진다.
//   [문제 2026-11-27 18:06] 배민 배너 클릭이 clicked=false 였는데 재시도 없이 끝나 수락 화면이 안 뜸.
//   [변경] ForegroundAppAccessibilityService 의 tryClickBaeminAcceptBanner / tryClickCoupangOrderBanner 를 대체.
//     - "이번 주문 처리 중" 상태는 여기(progress) 한 곳에서만 관리
//     - 수락 화면이 보이거나, 누른 배너가 사라질 때까지 재시도
//     - ACTION_CLICK 이 안 먹으면 화면 터치로 대체
//     - 최종 실패 시 알람
//   자동 수락 금지: 수락/거절 버튼이 보이면 아무것도 누르지 않고 종료한다.
class OrderScreenSession(
    private val service: AccessibilityService,
    private val onFinished: (packageName: String, success: Boolean) -> Unit
) {

    private class Progress(val packageName: String, val deadline: Long) {
        var attempt = 0
        var tapped = false
        var lastActionClickAccepted = false
        var missingCount = 0
    }

    private val handler = Handler(Looper.getMainLooper())
    private var progress: Progress? = null

    fun start(packageName: String) {
        val current = progress
        if (current?.packageName == packageName) {
            log("order_screen_already_in_progress", "package" to packageName)
            return
        }
        if (current != null) finish(current, success = false, reason = "replaced_by_other_app_order")

        val next = Progress(packageName, SystemClock.elapsedRealtime() + AppConstants.ORDER_SCREEN_TIMEOUT_MS)
        progress = next
        log("order_screen_started", "package" to packageName)
        schedule(next, AppConstants.ORDER_SCREEN_RETRY_INTERVAL_MS)
    }

    /** 서비스 종료 등으로 더 진행할 수 없을 때 — 실패 처리하여 사용자에게 알린다 */
    fun cancel(reason: String) {
        progress?.let { finish(it, success = false, reason = reason) }
    }

    private fun schedule(target: Progress, delayMs: Long) {
        handler.postDelayed({ check(target) }, delayMs)
    }

    private fun check(target: Progress) {
        if (progress !== target) return
        try {
            inspectScreen(target)
        } catch (e: Exception) {
            log(
                "order_screen_check_error",
                "package" to target.packageName,
                "error" to "${e.javaClass.simpleName}: ${e.message}"
            )
            retryOrFail(target, "exception")
        }
    }

    private fun inspectScreen(target: Progress) {
        target.attempt++
        val root = service.rootInActiveWindow
            ?.takeIf { it.packageName?.toString() == target.packageName }
        if (root == null) {
            target.missingCount = 0
            logAttempt(target, "app_not_foreground")
            retryOrFail(target, "app_not_foreground")
            return
        }
        // 반드시 배너 탐색보다 먼저 — 수락 버튼이 보이는 화면은 절대 누르지 않는다
        if (isAcceptScreen(root)) {
            finish(target, success = true, reason = "accept_screen_visible")
            return
        }
        val banner = findBanner(root, target.packageName)
        if (banner != null) handleBannerVisible(target, banner) else handleBannerMissing(target)
    }

    private fun handleBannerVisible(target: Progress, banner: AccessibilityNodeInfo) {
        target.missingCount = 0
        if (isExpired(target)) {
            finish(target, success = false, reason = "banner_still_visible")
            return
        }
        pressBanner(target, banner)
        // 화면이 넘어가기 전에 또 누르지 않도록 재시도 간격보다 길게 기다린다
        schedule(target, AppConstants.ORDER_SCREEN_VERIFY_DELAY_MS)
    }

    private fun handleBannerMissing(target: Progress) {
        if (!target.tapped) {
            logAttempt(target, "banner_not_found")
            retryOrFail(target, "banner_not_found")
            return
        }
        // 화면 전환 중 잠깐 안 보이는 경우를 성공으로 오판하지 않도록 연속 확인
        target.missingCount++
        logAttempt(target, "banner_disappeared", "count" to target.missingCount)
        if (target.missingCount >= AppConstants.ORDER_SCREEN_GONE_CONFIRM_COUNT) {
            finish(target, success = true, reason = "banner_disappeared")
        } else {
            schedule(target, AppConstants.ORDER_SCREEN_RETRY_INTERVAL_MS)
        }
    }

    private fun isExpired(target: Progress): Boolean = SystemClock.elapsedRealtime() >= target.deadline

    private fun retryOrFail(target: Progress, reason: String) {
        if (isExpired(target)) {
            finish(target, success = false, reason = reason)
        } else {
            schedule(target, AppConstants.ORDER_SCREEN_RETRY_INTERVAL_MS)
        }
    }

    private fun finish(target: Progress, success: Boolean, reason: String) {
        progress = null
        handler.removeCallbacksAndMessages(null)
        log(
            "order_screen_result",
            "package" to target.packageName,
            "result" to if (success) "success" else "failed",
            "reason" to reason,
            "attempts" to target.attempt
        )
        if (success) {
            OrderAlertPlayer.stop(target.packageName)
        } else {
            OrderAlertPlayer.play(service, target.packageName)
        }
        onFinished(target.packageName, success)
    }

    // ── 누르기 ──────────────────────────────────────────

    /** ACTION_CLICK 을 먼저 시도하고, 실패했거나 지난번 ACTION_CLICK 이 효과가 없었으면 화면 터치 */
    private fun pressBanner(target: Progress, banner: AccessibilityNodeInfo) {
        val clickable = findClickableSelfOrAncestor(banner)
        val nodeType = when {
            clickable == null -> "text_only"
            banner.isClickable -> "self_clickable"
            else -> "clickable_ancestor"
        }
        val useActionClick = clickable != null && !target.lastActionClickAccepted
        val clicked = useActionClick &&
            clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        target.lastActionClickAccepted = clicked

        val gestureSent = !clicked && tapByGesture(target.packageName, banner)
        target.tapped = target.tapped || clicked || gestureSent

        logAttempt(
            target, "banner_pressed",
            "nodeType" to nodeType,
            "actionClickTried" to useActionClick,
            "actionClick" to clicked,
            "gestureSent" to gestureSent
        )
    }

    private fun tapByGesture(packageName: String, node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        if (!node.isVisibleToUser || bounds.isEmpty) {
            log("order_screen_tap_blocked", "package" to packageName, "reason" to "not_visible")
            return false
        }
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        if (isCoveredByOtherWindow(node.windowId, bounds.centerX(), bounds.centerY())) {
            log("order_screen_tap_blocked", "package" to packageName, "reason" to "covered_by_other_window")
            return false
        }
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, AppConstants.ORDER_SCREEN_TAP_DURATION_MS)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return service.dispatchGesture(gesture, gestureCallback(packageName), handler)
    }

    private fun gestureCallback(packageName: String) =
        object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                log("order_screen_gesture_result", "package" to packageName, "result" to "completed")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                log("order_screen_gesture_result", "package" to packageName, "result" to "cancelled")
            }
        }

    /** 터치할 좌표의 맨 위 창이 배너가 있는 창이 아니면 true (다른 팝업을 누르는 것 방지) */
    private fun isCoveredByOtherWindow(windowId: Int, x: Int, y: Int): Boolean {
        // windows 는 위에 있는 창부터 정렬되어 있다
        val topWindow = service.windows.firstOrNull { window ->
            Rect().also { window.getBoundsInScreen(it) }.contains(x, y)
        } ?: return false
        return topWindow.id != windowId
    }

    // ── 화면에서 찾기 ──────────────────────────────────

    private fun isAcceptScreen(root: AccessibilityNodeInfo): Boolean =
        findNode(root) { node ->
            node.isVisibleToUser && labelsOf(node).any { it in AppConstants.ORDER_ACCEPT_SCREEN_LABELS }
        } != null

    // 배민: "신규배달 N건을 수락해주세요" 카드. 두 문구를 모두 요구 — 다른 화면의 "수락해주세요"는 누르지 않음
    // 쿠팡: contentDescription 에 "원 /" 가 있는 clickable 노드 (예: "[1건 단일] 2,572원 / 0.9km")
    private fun findBanner(root: AccessibilityNodeInfo, packageName: String): AccessibilityNodeInfo? =
        when (packageName) {
            AppConstants.PKG_BAEMIN -> findNode(root) { node ->
                labelsOf(node).any {
                    it.contains(AppConstants.BAEMIN_BANNER_TEXT_NEW_ORDER) &&
                        it.contains(AppConstants.BAEMIN_BANNER_TEXT_ACCEPT)
                }
            }
            AppConstants.PKG_COUPANG_EATS -> findNode(root) { node ->
                node.isClickable &&
                    node.contentDescription?.contains(AppConstants.COUPANG_BANNER_DESC) == true
            }
            else -> null
        }

    private fun labelsOf(node: AccessibilityNodeInfo): List<String> =
        listOfNotNull(node.text, node.contentDescription).map { it.toString().trim() }

    // findAccessibilityNodeInfosByText 대신 직접 순회 — Flutter(쿠팡) 화면에서도 동작
    private fun findNode(
        node: AccessibilityNodeInfo,
        depth: Int = 0,
        matches: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (matches(node)) return node
        if (depth >= AppConstants.ORDER_SCREEN_NODE_DEPTH_LIMIT) return null
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findNode(child, depth + 1, matches)?.let { return it }
        }
        return null
    }

    private fun findClickableSelfOrAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth <= AppConstants.ORDER_SCREEN_CLICKABLE_PARENT_LIMIT) {
            if (current.isClickable) return current
            current = current.parent
            depth++
        }
        return null
    }

    // ── 로그 ────────────────────────────────────────────

    private fun logAttempt(target: Progress, state: String, vararg fields: Pair<String, Any?>) {
        log(
            "order_screen_attempt",
            "package" to target.packageName,
            "attempt" to target.attempt,
            "state" to state,
            *fields
        )
    }

    private fun log(event: String, vararg fields: Pair<String, Any?>) {
        NotificationLogWriter.appendDebugEvent(service, event, *fields)
    }
}
