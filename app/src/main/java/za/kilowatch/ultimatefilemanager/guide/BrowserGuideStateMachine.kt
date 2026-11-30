package za.kilowatch.ultimatefilemanager.guide

/**
 * Pure-Kotlin state machine for the Mobile Browser Toolbar & More Menu Quick Guide.
 * Intentionally free of Android framework imports and android.util.Log so it can be
 * thoroughly exercised by plain-JUnit tests.
 */
class BrowserGuideStateMachine {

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

    private var activeSteps: List<BrowserGuideStep> = emptyList()

    var isActive: Boolean = false
        private set

    var isReplay: Boolean = false
        private set

    private var currentIndex: Int = -1
    private var tapAcknowledgedForCurrentStep: Boolean = false

    fun start(
        steps: List<BrowserGuideStep>,
        isReplay: Boolean,
        initialIndex: Int = 0
    ): Boolean {
        if (steps.isEmpty()) return false
        this.activeSteps = steps.toList()
        this.isActive = true
        this.isReplay = isReplay
        this.currentIndex = initialIndex.coerceIn(0, activeSteps.lastIndex)
        this.tapAcknowledgedForCurrentStep = false
        return true
    }

    fun currentStep(): BrowserGuideStep? {
        if (!isActive || currentIndex !in activeSteps.indices) return null
        return activeSteps[currentIndex]
    }

    fun currentPhase(): BrowserGuidePhase? = currentStep()?.phase

    fun isMoreMenuRequired(): Boolean = currentPhase() == BrowserGuidePhase.MORE_MENU

    fun currentStepIndex(): Int = if (isActive) currentIndex else -1

    fun stepNumber(): Int = if (isActive && currentIndex >= 0) currentIndex + 1 else 0

    fun totalSteps(): Int = activeSteps.size

    fun isFirstStep(): Boolean = isActive && currentIndex == 0

    fun isLastStep(): Boolean = isActive && currentIndex == activeSteps.lastIndex

    fun shouldMarkSeenOnDismiss(): Boolean = !isReplay

    fun next(): TransitionResult {
        if (!isActive) return TransitionResult.INACTIVE
        return if (currentIndex < activeSteps.lastIndex) {
            currentIndex++
            tapAcknowledgedForCurrentStep = false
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
            tapAcknowledgedForCurrentStep = false
            TransitionResult.SHOW_STEP
        } else {
            TransitionResult.SHOW_STEP
        }
    }

    fun handleBackPress(): BackAction {
        if (!isActive) return BackAction.NOT_HANDLED
        return if (currentIndex > 0) {
            currentIndex--
            tapAcknowledgedForCurrentStep = false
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
     * Records a safe preview tap matching the current step (Steps 1–5 and all MORE_MENU steps).
     * Fires once per step so the controller can display checkmark confirmation and auto-advance.
     */
    fun onPreviewTap(step: BrowserGuideStep): Boolean {
        if (!isActive || tapAcknowledgedForCurrentStep) return false
        if (step == BrowserGuideStep.MORE) return false
        if (currentStep() != step) return false
        tapAcknowledgedForCurrentStep = true
        return true
    }

    /**
     * Handles the live tap on the More (⋮) button during [BrowserGuideStep.MORE].
     * Advances immediately to the first MORE_MENU step so the controller can open the menu.
     */
    fun onMoreButtonTapped(): TransitionResult {
        if (!isActive || currentStep() != BrowserGuideStep.MORE) {
            return TransitionResult.INACTIVE
        }
        return next()
    }

    private fun finish() {
        isActive = false
        currentIndex = -1
        tapAcknowledgedForCurrentStep = false
    }
}
