package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

import android.content.Context
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import za.kilowatch.ultimatefilemanager.R

/**
 * Reusable controller that binds [view_swipe_cleaner_overlay.xml] to [SwipeCleanerStateMachine]
 * and [SwipeCleanerCardView] inside either ImageViewerActivity or SlideShowActivity (mobile-only).
 */
class SwipeCleanerOverlayController(
    private val context: Context,
    private val container: ViewGroup,
    private val callbacks: HostCallbacks
) {

    interface HostCallbacks {
        fun onToggleControls()
        fun onControlsInteraction()
        fun onDisableModeRequested()
        fun onOpenReviewRequested(queuedItems: List<SwipeCleanerItem>)
        fun onCurrentItemChanged(item: SwipeCleanerItem?, index: Int, total: Int)
        fun onLoadCardPreview(imageView: ImageView, item: SwipeCleanerItem)
        fun onProtectedFileBlocked(item: SwipeCleanerItem)
    }

    private var stateMachine: SwipeCleanerStateMachine? = null
    private var rootView: View? = null

    private lateinit var imgNextCardPeek: ImageView
    private lateinit var swipeCardView: SwipeCleanerCardView
    private lateinit var btnDeleteCountBadge: LinearLayout
    private lateinit var txtDeleteCountBadge: TextView
    private lateinit var summaryCard: LinearLayout
    private lateinit var txtSummaryKept: TextView
    private lateinit var txtSummarySkipped: TextView
    private lateinit var txtSummaryQueued: TextView
    private lateinit var btnSummaryReview: MaterialButton
    private lateinit var btnSummaryRestartSkipped: MaterialButton
    private lateinit var btnSummaryRestartAll: MaterialButton
    private lateinit var btnSummaryExitMode: MaterialButton
    private lateinit var bottomBar: LinearLayout
    private lateinit var btnSwipePrevious: View
    private lateinit var btnSwipeDelete: View
    private lateinit var btnSwipeSkip: View
    private lateinit var btnSwipeKeep: View

    private var controlsVisible = true

    fun show(items: List<SwipeCleanerItem>, startIndex: Int) {
        ensureInflated()
        stateMachine = SwipeCleanerStateMachine(items, startIndex)
        container.visibility = View.VISIBLE
        render(stateMachine!!.snapshot())
    }

    fun hide() {
        container.visibility = View.GONE
        stateMachine = null
    }

    fun isActive(): Boolean = stateMachine != null && container.visibility == View.VISIBLE

    fun getQueuedCount(): Int = stateMachine?.snapshot()?.queuedDeleteCount ?: 0

    fun getQueuedItems(): List<SwipeCleanerItem> = stateMachine?.snapshot()?.queuedDeleteItems.orEmpty()

    fun getCurrentItemId(): String? = stateMachine?.getCurrentItemId()

    fun getCurrentItem(): SwipeCleanerItem? = stateMachine?.snapshot()?.currentItem

    fun clearQueue() {
        val sm = stateMachine ?: return
        render(sm.clearDeleteQueue())
    }

    fun reconcileItems(fullOrderedList: List<SwipeCleanerItem>) {
        val sm = stateMachine ?: return
        render(sm.reconcileDiscoveredItems(fullOrderedList))
    }

    fun applyReviewResult(remainingQueuedIds: Set<String>, deletedIds: Set<String>): SwipeCleanerSnapshot? {
        val sm = stateMachine ?: return null
        val snap = sm.applyReviewResult(remainingQueuedIds, deletedIds)
        render(snap)
        return snap
    }

    fun applyBottomInsets(bottomInsetPx: Int) {
        if (rootView == null) return
        val basePad = (10 * context.resources.displayMetrics.density).toInt()
        bottomBar.setPadding(bottomBar.paddingLeft, basePad, bottomBar.paddingRight, basePad + bottomInsetPx)
    }

    fun setControlsVisible(visible: Boolean, animate: Boolean) {
        controlsVisible = visible
        if (rootView == null) return
        val snap = stateMachine?.snapshot()
        val shouldShowBottomBar = visible && snap != null && !snap.isDeckComplete

        bottomBar.animate().cancel()
        if (!animate) {
            bottomBar.alpha = if (shouldShowBottomBar) 1f else 0f
            bottomBar.visibility = if (shouldShowBottomBar) View.VISIBLE else View.GONE
            return
        }

        if (shouldShowBottomBar) {
            bottomBar.visibility = View.VISIBLE
            bottomBar.animate().alpha(1f).setDuration(200L).withEndAction(null).start()
        } else {
            bottomBar.animate().alpha(0f).setDuration(200L).withEndAction {
                if (!controlsVisible) bottomBar.visibility = View.GONE
            }.start()
        }
    }

    private fun ensureInflated() {
        if (rootView != null) return
        val view = LayoutInflater.from(context)
            .inflate(R.layout.view_swipe_cleaner_overlay, container, false)
        container.removeAllViews()
        container.addView(view)
        rootView = view

        imgNextCardPeek = view.findViewById(R.id.imgNextCardPeek)
        swipeCardView = view.findViewById(R.id.swipeCardView)
        btnDeleteCountBadge = view.findViewById(R.id.btnDeleteCountBadge)
        txtDeleteCountBadge = view.findViewById(R.id.txtDeleteCountBadge)
        summaryCard = view.findViewById(R.id.swipeCleanerSummaryCard)
        txtSummaryKept = view.findViewById(R.id.txtSummaryKept)
        txtSummarySkipped = view.findViewById(R.id.txtSummarySkipped)
        txtSummaryQueued = view.findViewById(R.id.txtSummaryQueued)
        btnSummaryReview = view.findViewById(R.id.btnSummaryReview)
        btnSummaryRestartSkipped = view.findViewById(R.id.btnSummaryRestartSkipped)
        btnSummaryRestartAll = view.findViewById(R.id.btnSummaryRestartAll)
        btnSummaryExitMode = view.findViewById(R.id.btnSummaryExitMode)
        bottomBar = view.findViewById(R.id.swipeCleanerBottomBar)
        btnSwipePrevious = view.findViewById(R.id.btnSwipePrevious)
        btnSwipeDelete = view.findViewById(R.id.btnSwipeDelete)
        btnSwipeSkip = view.findViewById(R.id.btnSwipeSkip)
        btnSwipeKeep = view.findViewById(R.id.btnSwipeKeep)

        swipeCardView.gestureListener = object : SwipeCleanerCardView.GestureListener {
            override fun onSwipeRightKeep() {
                performKeep()
            }

            override fun onSwipeLeftDelete() {
                performQueueDelete()
            }

            override fun onSwipeDownSkip() {
                performSkip()
            }

            override fun onSwipeUpPrevious() {
                performGoBackPrevious()
            }

            override fun onSingleTap() {
                callbacks.onToggleControls()
            }
        }

        btnSwipeKeep.setOnClickListener {
            callbacks.onControlsInteraction()
            if (stateMachine?.snapshot()?.currentItem != null) {
                swipeCardView.animateSwipeRight { performKeep() }
            }
        }

        btnSwipeDelete.setOnClickListener {
            callbacks.onControlsInteraction()
            val current = stateMachine?.snapshot()?.currentItem ?: return@setOnClickListener
            if (current.isProtected) {
                swipeCardView.bounceBack()
                callbacks.onProtectedFileBlocked(current)
            } else {
                swipeCardView.animateSwipeLeft { performQueueDelete() }
            }
        }

        btnSwipeSkip.setOnClickListener {
            callbacks.onControlsInteraction()
            if (stateMachine?.snapshot()?.currentItem != null) {
                swipeCardView.animateSwipeDown { performSkip() }
            }
        }

        btnSwipePrevious.setOnClickListener {
            callbacks.onControlsInteraction()
            val sm = stateMachine ?: return@setOnClickListener
            if (!sm.snapshot().canUndo) {
                Toast.makeText(context, R.string.swipe_cleaner_at_start_toast, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (sm.snapshot().isDeckComplete) {
                performGoBackPrevious()
            } else {
                swipeCardView.animateSwipeUpPrevious { performGoBackPrevious() }
            }
        }

        btnDeleteCountBadge.setOnClickListener {
            val queued = getQueuedItems()
            if (queued.isNotEmpty()) {
                callbacks.onOpenReviewRequested(queued)
            }
        }

        btnSummaryReview.setOnClickListener {
            val queued = getQueuedItems()
            if (queued.isNotEmpty()) {
                callbacks.onOpenReviewRequested(queued)
            }
        }

        btnSummaryRestartSkipped.setOnClickListener {
            val sm = stateMachine ?: return@setOnClickListener
            render(sm.restartSkippedOnly())
        }

        btnSummaryRestartAll.setOnClickListener {
            val sm = stateMachine ?: return@setOnClickListener
            render(sm.restartAll())
        }

        btnSummaryExitMode.setOnClickListener {
            callbacks.onDisableModeRequested()
        }
    }

    private fun performKeep() {
        val sm = stateMachine ?: return
        render(sm.keepCurrent())
    }

    private fun performQueueDelete() {
        val sm = stateMachine ?: return
        when (val result = sm.queueDeleteCurrent()) {
            is QueueDeleteResult.Queued -> render(result.snapshot)
            is QueueDeleteResult.ProtectedBlocked -> {
                swipeCardView.resetCardInstant()
                callbacks.onProtectedFileBlocked(result.item)
            }
            is QueueDeleteResult.NoCurrentItem -> render(result.snapshot)
        }
    }

    private fun performSkip() {
        val sm = stateMachine ?: return
        render(sm.skipCurrent())
    }

    private fun performGoBackPrevious() {
        val sm = stateMachine ?: return
        when (val result = sm.goBackPrevious()) {
            is GoBackPreviousResult.Restored -> render(result.snapshot)
            is GoBackPreviousResult.AtStart -> {
                swipeCardView.resetCardInstant()
                Toast.makeText(context, R.string.swipe_cleaner_at_start_toast, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun render(snapshot: SwipeCleanerSnapshot) {
        // 1. Always-visible on-screen Delete Count Badge when queuedCount > 0
        if (snapshot.queuedDeleteCount > 0) {
            btnDeleteCountBadge.visibility = View.VISIBLE
            txtDeleteCountBadge.text = snapshot.queuedDeleteCount.toString()
            btnDeleteCountBadge.contentDescription = context.getString(
                R.string.swipe_cleaner_cd_delete_badge,
                snapshot.queuedDeleteCount
            )
        } else {
            btnDeleteCountBadge.visibility = View.GONE
        }

        // 2. Deck active vs Deck Complete summary
        if (snapshot.isDeckComplete || snapshot.currentItem == null) {
            swipeCardView.visibility = View.GONE
            imgNextCardPeek.visibility = View.GONE
            summaryCard.visibility = View.VISIBLE
            bottomBar.visibility = View.GONE

            txtSummaryKept.text = context.getString(R.string.swipe_cleaner_summary_kept, snapshot.keptCount)
            txtSummarySkipped.text = context.getString(R.string.swipe_cleaner_summary_skipped, snapshot.skippedCount)
            val formattedSize = Formatter.formatShortFileSize(context, snapshot.queuedDeleteTotalBytes)
            txtSummaryQueued.text = context.getString(
                R.string.swipe_cleaner_summary_queued,
                snapshot.queuedDeleteCount,
                formattedSize
            )

            btnSummaryReview.visibility = if (snapshot.queuedDeleteCount > 0) View.VISIBLE else View.GONE
            btnSummaryReview.text = context.getString(
                R.string.swipe_cleaner_summary_review_btn,
                snapshot.queuedDeleteCount
            )
            btnSummaryRestartSkipped.visibility = if (snapshot.skippedCount > 0) View.VISIBLE else View.GONE
            btnSummaryRestartSkipped.text = context.getString(
                R.string.swipe_cleaner_summary_restart_skipped_btn,
                snapshot.skippedCount
            )
            btnSummaryRestartAll.visibility = if (snapshot.totalCount > 0) View.VISIBLE else View.GONE

            callbacks.onCurrentItemChanged(null, snapshot.totalCount, snapshot.totalCount)
            return
        }

        summaryCard.visibility = View.GONE
        swipeCardView.visibility = View.VISIBLE
        swipeCardView.resetCardInstant()
        swipeCardView.zoomEnabled = !snapshot.currentItem.isVideo
        swipeCardView.setVideoIndicatorVisible(snapshot.currentItem.isVideo)
        callbacks.onLoadCardPreview(swipeCardView.imageView, snapshot.currentItem)

        if (snapshot.nextItem != null) {
            imgNextCardPeek.visibility = View.VISIBLE
            callbacks.onLoadCardPreview(imgNextCardPeek, snapshot.nextItem)
        } else {
            imgNextCardPeek.visibility = View.GONE
            imgNextCardPeek.setImageDrawable(null)
        }

        btnSwipePrevious.alpha = if (snapshot.canUndo) 1f else 0.4f
        bottomBar.visibility = if (controlsVisible) View.VISIBLE else View.GONE
        bottomBar.alpha = if (controlsVisible) 1f else 0f

        callbacks.onCurrentItemChanged(snapshot.currentItem, snapshot.currentIndex, snapshot.totalCount)
    }
}
