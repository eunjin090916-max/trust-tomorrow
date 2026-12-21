package com.trusttomorrow.app.guard

import com.trusttomorrow.app.core.Mode

/**
 * 독서실 타이머처럼 빠져나갈 길을 막는 판정. 안드로이드에 기대지 않는 순수 함수만 둬서 단위 테스트로 검사한다.
 */
object Strict {
    enum class ShadeAction { NONE, DISMISS, BACK }

    /**
     * 시스템 UI 창이 떴을 때 알림창(빠른 설정 포함)을 닫을지 정한다.
     * 통화 중이거나 벨이 울릴 때, 잠금 화면에서는 닫지 않는다 (전화와 잠금 해제는 막지 않는다).
     * 전원 메뉴(긴급 전화가 있다)와 볼륨 창도 건드리지 않는다.
     */
    fun shadeAction(mode: Mode, cls: String, inCall: Boolean, keyguardLocked: Boolean, sdk: Int): ShadeAction {
        if (mode == Mode.FREE || inCall || keyguardLocked) return ShadeAction.NONE
        val c = cls.lowercase()
        if ("globalactions" in c || "volume" in c || "power" in c || "emergency" in c) return ShadeAction.NONE
        return if (sdk >= 31) ShadeAction.DISMISS else ShadeAction.BACK
    }

    /** 최근 앱 화면: 여기서 분할 화면과 팝업 창을 열 수 있어서 보호 시간에는 홈으로 보낸다 */
    fun isRecents(cls: String): Boolean = "recents" in cls.lowercase()

    /**
     * 사용 기록(시간순)에서 지금 맨 앞의 앱을 찾는다. 키보드, 상태 표시줄처럼 잠깐 뜨는 창은 건너뛴다.
     * 찾지 못하면 이전 값을 그대로 쓴다.
     */
    fun lastForeground(
        events: List<Pair<String, String>>,
        previous: Pair<String, String>?,
        transient: (String, String) -> Boolean,
    ): Pair<String, String>? = events.lastOrNull { !transient(it.first, it.second) } ?: previous
}
