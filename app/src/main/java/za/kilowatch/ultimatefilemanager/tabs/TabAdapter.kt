package za.kilowatch.ultimatefilemanager.tabs

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.ui.setAccessibleTooltip
import kotlin.math.abs

class TabAdapter(
    private val tabs: MutableList<TabModel>,
    private var activeTabId: String?,
    private val onTabSelected: (tab: TabModel, position: Int) -> Unit,
    private val onTabClose: (tab: TabModel, position: Int) -> Unit,
    private val onTabDuplicate: (tab: TabModel, position: Int) -> Unit,
    private val onTabRenamed: (tab: TabModel, newName: String, position: Int) -> Unit,
    private val onAddTabClicked: () -> Unit,
    private val onStartDrag: (holder: RecyclerView.ViewHolder) -> Unit = {},
    private val onTabEditStarted: () -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val VIEW_TYPE_TAB = 0
        private const val VIEW_TYPE_ADD = 1
    }

    // Persisted tap timestamp & tab ID to survive ViewHolder re-binding on tap
    private var lastTappedTabId: String? = null
    private var lastTapTimestamp: Long = 0L

    override fun getItemCount(): Int = tabs.size + 1

    override fun getItemViewType(position: Int): Int {
        return if (position == tabs.size) VIEW_TYPE_ADD else VIEW_TYPE_TAB
    }

    private var attachedRecyclerView: RecyclerView? = null

    private val clipboardListener = za.kilowatch.ultimatefilemanager.storage.FileClipboard.ClipboardChangeListener {
        val rv = attachedRecyclerView ?: return@ClipboardChangeListener
        rv.post {
            if (!isEditing()) {
                notifyDataSetChanged()
            }
        }
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerView = recyclerView
        za.kilowatch.ultimatefilemanager.storage.FileClipboard.addListener(clipboardListener)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.setHasTransientState(false)
        if (holder is TabViewHolder) {
            holder.clearPendingCallbacks()
        }
    }

    override fun onFailedToRecycleView(holder: RecyclerView.ViewHolder): Boolean {
        holder.itemView.animate().cancel()
        holder.itemView.setHasTransientState(false)
        if (holder is TabViewHolder) {
            holder.clearPendingCallbacks()
        }
        return true
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        za.kilowatch.ultimatefilemanager.storage.FileClipboard.removeListener(clipboardListener)
        attachedRecyclerView = null
    }

    fun safeNotifyItemChanged(pos: Int, fallbackView: View? = null) {
        if (pos !in tabs.indices) return
        val rv = attachedRecyclerView
        if (rv != null) {
            if (rv.isComputingLayout) {
                rv.post {
                    if (pos in tabs.indices) {
                        notifyItemChanged(pos)
                    }
                }
            } else {
                notifyItemChanged(pos)
            }
        } else if (fallbackView != null) {
            fallbackView.post {
                if (pos in tabs.indices) {
                    notifyItemChanged(pos)
                }
            }
        } else {
            notifyItemChanged(pos)
        }
    }

    fun setActiveTabId(id: String, recyclerView: RecyclerView? = null) {
        if (activeTabId == id) return
        val oldPos = tabs.indexOfFirst { it.id == activeTabId }
        val newPos = tabs.indexOfFirst { it.id == id }
        activeTabId = id
        safeNotifyItemChanged(oldPos)
        safeNotifyItemChanged(newPos)
    }

    fun startEditingTab(pos: Int) {
        if (pos in tabs.indices) {
            tabs.forEachIndexed { idx, t ->
                if (t.isEditing && idx != pos) {
                    t.isEditing = false
                    safeNotifyItemChanged(idx)
                }
            }
            tabs[pos].isEditing = true
            safeNotifyItemChanged(pos)
            onTabEditStarted()
        }
    }

    fun isEditing(): Boolean = tabs.any { it.isEditing }

    fun commitAllEdits() {
        var hidIme = false
        tabs.forEachIndexed { idx, t ->
            if (t.isEditing) {
                val holder = attachedRecyclerView?.findViewHolderForAdapterPosition(idx) as? TabViewHolder
                if (holder != null) {
                    holder.commitCurrentEdit()
                    hidIme = true
                } else {
                    t.isEditing = false
                    safeNotifyItemChanged(idx)
                }
            }
        }
        if (!hidIme) {
            hideImeFromRecyclerView()
        }
    }

    /**
     * Cancels any active inline tab rename without committing partial edits,
     * hides the soft keyboard, and restores the previous tab title.
     * @return true if an active rename was cancelled, false otherwise.
     */
    fun cancelAllEdits(): Boolean {
        var cancelled = false
        var hidIme = false
        tabs.forEachIndexed { idx, t ->
            if (t.isEditing) {
                cancelled = true
                // Clear editing flag and focus listener BEFORE clearing focus so OnFocusChangeListener doesn't commit.
                t.isEditing = false
                val holder = attachedRecyclerView?.findViewHolderForAdapterPosition(idx) as? TabViewHolder
                if (holder != null) {
                    holder.cancelEditUi()
                    hidIme = true
                }
                safeNotifyItemChanged(idx)
            }
        }
        if (cancelled && !hidIme) {
            hideImeFromRecyclerView()
        }
        return cancelled
    }

    private fun hideImeFromRecyclerView() {
        val rv = attachedRecyclerView ?: return
        val imm = rv.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(rv.windowToken, 0)
        (rv.context as? Activity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, rv).hide(WindowInsetsCompat.Type.ime())
        }
    }

    private val activeBgCache = mutableMapOf<Pair<Int, Boolean>, Drawable.ConstantState>()

    private fun getActiveTabBackground(context: Context, accentColor: Int): Drawable {
        val nightMode = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val state = activeBgCache.getOrPut(accentColor to nightMode) {
            val density = context.resources.displayMetrics.density
            val cornerRadius = 10f * density
            val radii = floatArrayOf(cornerRadius, cornerRadius, cornerRadius, cornerRadius, 0f, 0f, 0f, 0f)

            val bgShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = radii
                setColor(ContextCompat.getColor(context, R.color.mobile_glass_card_thick))
                setStroke((1f * density).toInt(), ContextCompat.getColor(context, R.color.mobile_glass_stroke))
            }

            val stripeShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(accentColor)
            }

            val layers = LayerDrawable(arrayOf(bgShape, stripeShape)).apply {
                setLayerHeight(1, (2.5f * density).toInt())
                setLayerGravity(1, Gravity.BOTTOM)
            }

            val ripple = RippleDrawable(
                ColorStateList.valueOf(ContextCompat.getColor(context, R.color.mobile_glass_ripple)),
                layers,
                null
            )
            ripple.constantState!!
        }
        return state.newDrawable(context.resources).mutate()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_ADD) {
            val view = inflater.inflate(R.layout.item_tab_add, parent, false)
            AddTabViewHolder(view)
        } else {
            val view = inflater.inflate(R.layout.item_tab_pill, parent, false)
            TabViewHolder(view)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is AddTabViewHolder) {
            holder.itemView.setOnClickListener { onAddTabClicked() }
            holder.itemView.setAccessibleTooltip(holder.itemView.context.getString(R.string.new_tab))
        } else if (holder is TabViewHolder) {
            val tab = tabs[position]
            val isActive = tab.id == activeTabId
            holder.bind(tab, isActive, position)
        }
    }

    inner class AddTabViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView)

    inner class TabViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val container: LinearLayout = itemView.findViewById(R.id.tabPillContainer)
        private val imgIcon: ImageView = itemView.findViewById(R.id.imgTabIcon)
        private val txtTitle: TextView = itemView.findViewById(R.id.txtTabTitle)
        private val edtTitle: EditText = itemView.findViewById(R.id.edtTabTitle)
        private val imgTabClipBadge: ImageView? = itemView.findViewById(R.id.imgTabClipBadge)
        private val btnClose: ImageView? = itemView.findViewById(R.id.btnTabClose)

        private var boundTab: TabModel? = null
        private var pendingFocusRunnable: Runnable? = null

        private val gestureDetector = GestureDetector(
            itemView.context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onLongPress(e: MotionEvent) {
                    val tab = boundTab ?: return
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION && !tab.isEditing) {
                        isItemDragging = true
                        isDraggingVertical = false
                        container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        onStartDrag(this@TabViewHolder)
                    }
                }
            }
        )

        fun commitCurrentEdit() {
            val tab = boundTab ?: return
            if (!tab.isEditing) return
            val newName = edtTitle.text.toString().trim()
            val finalName = if (newName.isNotEmpty()) newName else tab.title
            tab.title = finalName
            tab.isCustomName = true
            tab.isEditing = false

            cancelEditUi()

            val pos = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: tabs.indexOf(tab)
            if (pos >= 0) {
                onTabRenamed(tab, finalName, pos)
                safeNotifyItemChanged(pos, itemView)
            }
        }

        fun clearPendingCallbacks() {
            pendingFocusRunnable?.let { edtTitle.removeCallbacks(it) }
            pendingFocusRunnable = null
        }

        fun cancelEditUi() {
            pendingFocusRunnable?.let { edtTitle.removeCallbacks(it) }
            pendingFocusRunnable = null
            edtTitle.onFocusChangeListener = null
            edtTitle.setOnEditorActionListener(null)
            edtTitle.setOnKeyListener(null)
            val context = itemView.context
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(edtTitle.windowToken, 0)
            (context as? Activity)?.window?.let { window ->
                WindowCompat.getInsetsController(window, edtTitle).hide(WindowInsetsCompat.Type.ime())
            }
            edtTitle.clearFocus()
        }

        private var startX = 0f
        private var startY = 0f
        private var isDraggingVertical = false
        private var isDraggingHorizontal = false
        private var isItemDragging = false

        fun bind(tab: TabModel, isActive: Boolean, position: Int) {
            boundTab = tab
            val context = itemView.context
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

            // Cancel any in-flight swipe animations & pending focus runnables before rebinding
            itemView.animate().cancel()
            itemView.setHasTransientState(false)
            pendingFocusRunnable?.let { edtTitle.removeCallbacks(it) }
            pendingFocusRunnable = null

            // Clear listeners first to prevent recycled views from firing stale callbacks
            edtTitle.onFocusChangeListener = null
            edtTitle.setOnEditorActionListener(null)
            edtTitle.setOnKeyListener(null)

            // Reset translation & scale in case view was recycled
            itemView.translationY = 0f
            itemView.scaleX = 1f
            itemView.scaleY = 1f
            itemView.alpha = 1f
            isDraggingVertical = false
            isDraggingHorizontal = false
            isItemDragging = false

            val accentColor = tab.getAccentColor()
            val readableAccent = TabModel.resolveReadableAccentColor(context, accentColor)

            // Background & Styling: Google Chrome style with dynamic storage-coded accent
            if (isActive) {
                container.background = getActiveTabBackground(context, accentColor)
                txtTitle.setTextColor(ContextCompat.getColor(context, R.color.mobile_text_primary))
                imgIcon.setColorFilter(readableAccent)
            } else {
                container.setBackgroundResource(R.drawable.bg_tab_pill_inactive)
                txtTitle.setTextColor(ContextCompat.getColor(context, R.color.mobile_text_secondary))
                // Subtly tinted icon: gives an instant visual cue of the storage type even on inactive tabs!
                imgIcon.setColorFilter(ColorUtils.setAlphaComponent(readableAccent, 180))
            }

            imgIcon.setImageResource(tab.getIconRes())

            // Active tab close button (hidden when inactive or while inline renaming)
            if (isActive && !tab.isEditing) {
                btnClose?.apply {
                    visibility = View.VISIBLE
                    imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.mobile_icon_tint))
                    setOnClickListener {
                        val pos = bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION) {
                            onTabClose(tab, pos)
                        }
                    }
                    setAccessibleTooltip(context.getString(R.string.cd_close_tab))
                }
            } else {
                btnClose?.apply {
                    visibility = View.GONE
                    setOnClickListener(null)
                }
            }

            // Clipboard indicator badge (Cut/Copy)
            val clipOp = za.kilowatch.ultimatefilemanager.storage.FileClipboard.hasItemsFromPath(
                tab.currentPath,
                tab.shareId
            )
            if (clipOp != null) {
                imgTabClipBadge?.apply {
                    visibility = View.VISIBLE
                    if (clipOp == za.kilowatch.ultimatefilemanager.storage.FileClipboard.Operation.MOVE) {
                        setBackgroundResource(R.drawable.bg_badge_bubble_cut)
                        setImageResource(R.drawable.ic_cut)
                    } else {
                        setBackgroundResource(R.drawable.bg_badge_bubble_copy)
                        setImageResource(R.drawable.ic_copy)
                    }
                    imageTintList = ColorStateList.valueOf(Color.parseColor("#0F172A"))
                }
            } else {
                imgTabClipBadge?.apply {
                    visibility = View.GONE
                    setImageDrawable(null)
                    background = null
                }
            }

            // Editing State
            if (tab.isEditing) {
                txtTitle.visibility = View.GONE
                edtTitle.visibility = View.VISIBLE
                edtTitle.isFocusable = true
                edtTitle.isFocusableInTouchMode = true
                edtTitle.setText(tab.title)

                container.setOnTouchListener(null)
                container.setOnClickListener(null)
                container.setOnLongClickListener(null)

                // Request focus & soft keyboard asynchronously with postDelayed
                val focusRunnable = Runnable {
                    if (tab.isEditing && edtTitle.isAttachedToWindow) {
                        edtTitle.requestFocus()
                        edtTitle.selectAll()
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showSoftInput(edtTitle, 0)
                        (context as? Activity)?.window?.let { window ->
                            WindowCompat.getInsetsController(window, edtTitle).show(WindowInsetsCompat.Type.ime())
                        }
                    }
                }
                pendingFocusRunnable = focusRunnable
                edtTitle.postDelayed(focusRunnable, 150)

                edtTitle.setOnEditorActionListener { _, actionId, event ->
                    if (actionId == EditorInfo.IME_ACTION_DONE ||
                        actionId == EditorInfo.IME_ACTION_GO ||
                        actionId == EditorInfo.IME_ACTION_NEXT ||
                        actionId == EditorInfo.IME_ACTION_UNSPECIFIED ||
                        (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER)
                    ) {
                        commitCurrentEdit()
                        true
                    } else false
                }

                edtTitle.setOnKeyListener { _, keyCode, event ->
                    when {
                        keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP -> {
                            commitCurrentEdit()
                            true
                        }
                        keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP -> {
                            cancelAllEdits()
                            true
                        }
                        else -> false
                    }
                }

                edtTitle.setOnFocusChangeListener { _, hasFocus ->
                    if (!hasFocus && tab.isEditing) {
                        commitCurrentEdit()
                    }
                }
            } else {
                edtTitle.setOnFocusChangeListener(null)
                edtTitle.setOnEditorActionListener(null)
                edtTitle.setOnKeyListener(null)
                txtTitle.visibility = View.VISIBLE
                edtTitle.visibility = View.GONE
                txtTitle.text = tab.title

                container.setOnTouchListener { _, event ->
                    if (tab.isEditing) return@setOnTouchListener false

                    gestureDetector.onTouchEvent(event)

                    if (isItemDragging) {
                        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                            isItemDragging = false
                        }
                        return@setOnTouchListener false
                    }

                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            startX = event.rawX
                            startY = event.rawY
                            isDraggingVertical = false
                            isDraggingHorizontal = false
                            isItemDragging = false
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = event.rawX - startX
                            val dy = event.rawY - startY

                            if (!isDraggingVertical && !isDraggingHorizontal) {
                                if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.1f) {
                                    isDraggingVertical = true
                                    itemView.parent.requestDisallowInterceptTouchEvent(true)
                                } else if (abs(dx) > touchSlop) {
                                    isDraggingHorizontal = true
                                    itemView.parent.requestDisallowInterceptTouchEvent(false)
                                }
                            }

                            if (isDraggingVertical) {
                                itemView.translationY = dy
                                if (dy < 0) {
                                    // Swiping UP: progressive fade to close
                                    val progress = (abs(dy) / (itemView.height * 2.2f)).coerceIn(0f, 0.85f)
                                    itemView.alpha = 1f - progress
                                    itemView.scaleX = 1f
                                    itemView.scaleY = 1f
                                } else {
                                    // Swiping DOWN: slight scale to duplicate
                                    itemView.alpha = 1f
                                    val scale = 1f + (dy / 800f).coerceIn(0f, 0.08f)
                                    itemView.scaleX = scale
                                    itemView.scaleY = scale
                                }
                                true
                            } else {
                                false
                            }
                        }
                        MotionEvent.ACTION_UP -> {
                            if (isDraggingVertical) {
                                itemView.parent.requestDisallowInterceptTouchEvent(false)
                                val density = context.resources.displayMetrics.density
                                val closeThreshold = -36f * density
                                val dupThreshold = 36f * density

                                if (itemView.translationY < closeThreshold) {
                                    // Swiped Up: animate upwards and close
                                    itemView.animate()
                                        .translationY(-160f * density)
                                        .alpha(0f)
                                        .setDuration(180)
                                        .withEndAction {
                                            itemView.translationY = 0f
                                            itemView.alpha = 1f
                                            itemView.scaleX = 1f
                                            itemView.scaleY = 1f
                                            val pos = bindingAdapterPosition
                                            if (pos != RecyclerView.NO_POSITION) {
                                                onTabClose(tab, pos)
                                            }
                                        }.start()
                                } else if (itemView.translationY > dupThreshold) {
                                    // Swiped Down: animate bounce back and duplicate
                                    itemView.animate()
                                        .translationY(0f)
                                        .scaleX(1f)
                                        .scaleY(1f)
                                        .alpha(1f)
                                        .setDuration(200)
                                        .withEndAction {
                                            val pos = bindingAdapterPosition
                                            if (pos != RecyclerView.NO_POSITION) {
                                                onTabDuplicate(tab, pos)
                                            }
                                        }.start()
                                } else {
                                    // Reset back
                                    itemView.animate()
                                        .translationY(0f)
                                        .scaleX(1f)
                                        .scaleY(1f)
                                        .alpha(1f)
                                        .setDuration(150)
                                        .start()
                                }
                                true
                            } else {
                                // Tap gesture: Check for double-tap vs single-tap
                                val pos = bindingAdapterPosition
                                if (pos != RecyclerView.NO_POSITION && !tab.isEditing) {
                                    val now = android.os.SystemClock.uptimeMillis()
                                    val timeout = ViewConfiguration.getDoubleTapTimeout().toLong().coerceAtLeast(350L)

                                    if (lastTappedTabId == tab.id && (now - lastTapTimestamp) <= timeout) {
                                        // DOUBLE TAP CONFIRMED!
                                        lastTappedTabId = null
                                        lastTapTimestamp = 0L
                                        startEditingTab(pos)
                                    } else {
                                        // FIRST TAP: record timestamp and select tab
                                        lastTappedTabId = tab.id
                                        lastTapTimestamp = now
                                        if (tab.id != activeTabId) {
                                            onTabSelected(tab, pos)
                                        }
                                    }
                                }
                                true
                            }
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            if (isDraggingVertical) {
                                itemView.parent.requestDisallowInterceptTouchEvent(false)
                                itemView.animate()
                                    .translationY(0f)
                                    .scaleX(1f)
                                    .scaleY(1f)
                                    .alpha(1f)
                                    .setDuration(150)
                                    .start()
                            }
                            false
                        }
                        else -> false
                    }
                }
            }
        }
    }
}
