package za.kilowatch.ultimatefilemanager.tabs

/**
 * Pure-Kotlin state machine for the interactive mobile Tab Gestures Guide.
 * Intentionally free of Android framework dependencies so it can be thoroughly
 * exercised by plain-JUnit tests.
 */
class TabGuideStateMachine(
    private val steps: List<TabGuideStep> = TabGuideStep.ORDERED_STEPS
) {

    enum class TransitionResult {
        INACTIVE,
        SHOW_STEP,
        COMPLETED
    }

    enum class BackAction {
        NOT_HANDLED,
        PREVIOUS_STEP,
        DISMISS
    }

    var isActive: Boolean = false
        private set

    var isReplay: Boolean = false
        private set

    var originalTabId: String? = null
        private set

    private var currentIndex: Int = -1
    private var liveGestureAcknowledgedForCurrentStep: Boolean = false

    fun start(originalTabId: String?, isReplay: Boolean): Boolean {
        if (steps.isEmpty()) return false
        this.isActive = true
        this.isReplay = isReplay
        this.originalTabId = originalTabId
        this.currentIndex = 0
        this.liveGestureAcknowledgedForCurrentStep = false
        return true
    }

    fun currentStep(): TabGuideStep? {
        if (!isActive || currentIndex !in steps.indices) return null
        return steps[currentIndex]
    }

    fun currentStepIndex(): Int = if (isActive) currentIndex else -1

    fun stepNumber(): Int = if (isActive && currentIndex >= 0) currentIndex + 1 else 0

    fun totalSteps(): Int = steps.size

    fun isFirstStep(): Boolean = isActive && currentIndex == 0

    fun isLastStep(): Boolean = isActive && currentIndex == steps.lastIndex

    fun next(): TransitionResult {
        if (!isActive) return TransitionResult.INACTIVE
        return if (currentIndex < steps.lastIndex) {
            currentIndex++
            liveGestureAcknowledgedForCurrentStep = false
            TransitionResult.SHOW_STEP
        } else {
            finish()
            TransitionResult.COMPLETED
        }
    }

    fun previous(): TransitionResult {
        if (!isActive) return TransitionResult.INACTIVE
        return if (currentIndex > 0) {
            currentIndex--
            liveGestureAcknowledgedForCurrentStep = false
            TransitionResult.SHOW_STEP
        } else {
            TransitionResult.SHOW_STEP
        }
    }

    fun handleBackPress(): BackAction {
        if (!isActive) return BackAction.NOT_HANDLED
        return if (currentIndex > 0) {
            currentIndex--
            liveGestureAcknowledgedForCurrentStep = false
            BackAction.PREVIOUS_STEP
        } else {
            finish()
            BackAction.DISMISS
        }
    }

    fun skip() {
        finish()
    }

    /**
     * Records a live gesture matching the current step.
     * Returns true once per step so the UI can show brief confirmation and auto-advance.
     */
    fun onLiveGesture(step: TabGuideStep): Boolean {
        if (!isActive || liveGestureAcknowledgedForCurrentStep) return false
        if (currentStep() != step) return false
        liveGestureAcknowledgedForCurrentStep = true
        return true
    }

    /**
     * Picks the safest tab index to target on the "Swipe up to close" step:
     * prefers a secondary/duplicate tab (any tab whose ID != [originalTabId]) so
     * the user's original tab is never closed during practice.
     */
    fun selectCloseTargetIndex(tabIds: List<String>, activeTabId: String?): Int {
        if (tabIds.isEmpty()) return -1
        if (tabIds.size > 1 && originalTabId != null) {
            // Prefer the active tab if it is NOT the original tab
            if (activeTabId != null && activeTabId != originalTabId) {
                val activeIdx = tabIds.indexOf(activeTabId)
                if (activeIdx >= 0) return activeIdx
            }
            // Otherwise prefer the last non-original tab (typically the most recently created duplicate)
            val nonOriginalIdx = tabIds.indexOfLast { it != originalTabId }
            if (nonOriginalIdx >= 0) return nonOriginalIdx
        }
        val activeIdx = if (activeTabId != null) tabIds.indexOf(activeTabId) else -1
        return if (activeIdx >= 0) activeIdx else 0
    }

    /**
     * Returns true when closing the last remaining tab should be intercepted during
     * the "Swipe up to close" step so the user's sole tab is never lost (FR-13 / Q5).
     */
    fun shouldProtectLastTabOnClose(tabCount: Int): Boolean {
        return isActive && currentStep() == TabGuideStep.SWIPE_UP_CLOSE && tabCount <= 1
    }

    private fun finish() {
        isActive = false
        currentIndex = -1
        liveGestureAcknowledgedForCurrentStep = false
    }
}
