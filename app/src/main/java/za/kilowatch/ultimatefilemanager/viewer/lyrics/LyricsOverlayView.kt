package za.kilowatch.ultimatefilemanager.viewer.lyrics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Full-screen lyrics overlay rendered over dimmed album art inside audioNowPlaying.
 *
 * Supports:
 * - Synced LRC mode: RecyclerView with centered active line highlight, smooth auto-scroll,
 *   temporary auto-scroll pause when the user drags manually, and tap-to-seek on Mobile.
 * - Unsynced plain-text mode: smoothly scrollable TextView.
 */
class LyricsOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val isTv = DeviceUtils.isTvDevice(context)
    private val recyclerView: RecyclerView
    private val plainScrollView: ScrollView
    private val plainTextView: TextView
    private val cdgImageView: ImageView
    private val layoutManager: LinearLayoutManager
    private val adapter: SyncedLyricsAdapter

    private var currentTrack: LyricTrack? = null
    private var cdgDecoder: CdgDecoder? = null
    private var cdgBitmap: Bitmap? = null
    private var activeIndex: Int = -1
    private var textSizeMode: Int = PlayerPreferencesManager.LYRICS_SIZE_MEDIUM
    private var userScrolling: Boolean = false
    private var pauseAutoScrollUntilMs: Long = 0L

    var onLineSeekRequested: ((timestampMs: Long) -> Unit)? = null

    private val resumeAutoScrollRunnable = Runnable {
        userScrolling = false
    }

    init {
        layoutManager = LinearLayoutManager(context)
        adapter = SyncedLyricsAdapter()

        recyclerView = RecyclerView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            layoutManager = this@LyricsOverlayView.layoutManager
            adapter = this@LyricsOverlayView.adapter
            clipToPadding = false
            val verticalPad = dp(96)
            val horizontalPad = dp(if (isTv) 64 else 24)
            setPadding(horizontalPad, verticalPad, horizontalPad, verticalPad)
            overScrollMode = OVER_SCROLL_NEVER
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                        userScrolling = true
                        pauseAutoScrollUntilMs = System.currentTimeMillis() + 3000L
                        removeCallbacks(resumeAutoScrollRunnable)
                        postDelayed(resumeAutoScrollRunnable, 3000L)
                    }
                }
            })
        }

        plainTextView = TextView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_HORIZONTAL
            setLineSpacing(dp(6).toFloat(), 1.15f)
            setShadowLayer(4f, 0f, 1f, 0xAA000000.toInt())
        }

        plainScrollView = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            clipToPadding = false
            val verticalPad = dp(48)
            val horizontalPad = dp(if (isTv) 64 else 24)
            setPadding(horizontalPad, verticalPad, horizontalPad, verticalPad)
            isVerticalScrollBarEnabled = false
            addView(plainTextView)
        }

        cdgImageView = ImageView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(if (isTv) 48 else 16)
            setPadding(pad, pad, pad, pad)
            visibility = View.GONE
        }

        addView(recyclerView)
        addView(plainScrollView)
        addView(cdgImageView)
        applyTextSize(PlayerPreferencesManager.getLyricsTextSize(context))
    }

    fun setTrack(track: LyricTrack?) {
        currentTrack = track
        activeIndex = -1
        userScrolling = false
        pauseAutoScrollUntilMs = 0L
        removeCallbacks(resumeAutoScrollRunnable)

        if (track == null) {
            cdgDecoder = null
            adapter.submitLines(emptyList())
            plainTextView.text = ""
            recyclerView.visibility = View.GONE
            plainScrollView.visibility = View.GONE
            cdgImageView.visibility = View.GONE
            return
        }

        if (track.isCdg && track.cdgData != null) {
            recyclerView.visibility = View.GONE
            plainScrollView.visibility = View.GONE
            cdgImageView.visibility = View.VISIBLE
            val decoder = CdgDecoder(track.cdgData)
            cdgDecoder = decoder
            val bmp = cdgBitmap ?: Bitmap.createBitmap(
                CdgDecoder.WIDTH,
                CdgDecoder.HEIGHT,
                Bitmap.Config.ARGB_8888
            ).also { cdgBitmap = it }
            bmp.setPixels(decoder.pixels, 0, CdgDecoder.WIDTH, 0, 0, CdgDecoder.WIDTH, CdgDecoder.HEIGHT)
            cdgImageView.setImageBitmap(bmp)
        } else if (track.isSynced && track.lines.isNotEmpty()) {
            cdgDecoder = null
            cdgImageView.visibility = View.GONE
            plainScrollView.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
            adapter.submitLines(track.lines)
            recyclerView.scrollToPosition(0)
        } else {
            cdgDecoder = null
            cdgImageView.visibility = View.GONE
            recyclerView.visibility = View.GONE
            plainScrollView.visibility = View.VISIBLE
            plainTextView.text = track.plainText
            plainScrollView.scrollTo(0, 0)
        }
    }

    fun applyTextSize(sizeMode: Int) {
        textSizeMode = sizeMode.coerceIn(
            PlayerPreferencesManager.LYRICS_SIZE_SMALL,
            PlayerPreferencesManager.LYRICS_SIZE_LARGE
        )
        val plainSp = when (textSizeMode) {
            PlayerPreferencesManager.LYRICS_SIZE_SMALL -> if (isTv) 20f else 15f
            PlayerPreferencesManager.LYRICS_SIZE_LARGE -> if (isTv) 28f else 21f
            else -> if (isTv) 24f else 18f
        }
        plainTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, plainSp)
        adapter.notifyDataSetChanged()
    }

    fun updatePosition(positionMs: Long, userOffsetMs: Long) {
        val track = currentTrack ?: return
        if (track.isCdg) {
            val decoder = cdgDecoder ?: return
            val bmp = cdgBitmap ?: return
            val effectiveMs = (positionMs + userOffsetMs).coerceAtLeast(0L)
            if (decoder.decodeToTimeMs(effectiveMs)) {
                bmp.setPixels(decoder.pixels, 0, CdgDecoder.WIDTH, 0, 0, CdgDecoder.WIDTH, CdgDecoder.HEIGHT)
                cdgImageView.invalidate()
            }
            return
        }
        if (!track.isSynced || track.lines.isEmpty()) return

        // LRC [offset:] positive value means lyrics appear earlier; userOffsetMs positive shifts earlier too
        val totalOffset = track.lrcOffsetMs + userOffsetMs
        val newIndex = LrcParser.findActiveLineIndex(track.lines, positionMs, totalOffset)
        if (newIndex == activeIndex) return

        val oldIndex = activeIndex
        activeIndex = newIndex
        if (oldIndex >= 0) adapter.notifyItemChanged(oldIndex)
        if (newIndex >= 0) {
            adapter.notifyItemChanged(newIndex)
            if (!userScrolling && System.currentTimeMillis() >= pauseAutoScrollUntilMs) {
                smoothScrollToCenter(newIndex)
            }
        }
    }

    private fun smoothScrollToCenter(position: Int) {
        val scroller = object : LinearSmoothScroller(context) {
            override fun calculateDtToFit(
                viewStart: Int,
                viewEnd: Int,
                boxStart: Int,
                boxEnd: Int,
                snapPreference: Int
            ): Int {
                return (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2)
            }

            override fun calculateSpeedPerPixel(displayMetrics: android.util.DisplayMetrics): Float {
                return 120f / displayMetrics.densityDpi
            }
        }
        scroller.targetPosition = position
        layoutManager.startSmoothScroll(scroller)
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private inner class SyncedLyricsAdapter : RecyclerView.Adapter<SyncedLyricsAdapter.LineHolder>() {
        private var items: List<LyricLine> = emptyList()

        fun submitLines(lines: List<LyricLine>) {
            items = lines
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LineHolder {
            val tv = TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                )
                gravity = Gravity.CENTER
                val vPad = dp(10)
                setPadding(dp(8), vPad, dp(8), vPad)
                setShadowLayer(4f, 0f, 1f, 0xAA000000.toInt())
            }
            return LineHolder(tv)
        }

        override fun onBindViewHolder(holder: LineHolder, position: Int) {
            val line = items[position]
            val isActive = position == activeIndex
            val tv = holder.textView
            tv.text = if (line.text.isEmpty()) "♪" else line.text

            val baseSp = when (textSizeMode) {
                PlayerPreferencesManager.LYRICS_SIZE_SMALL -> if (isTv) 20f else 15f
                PlayerPreferencesManager.LYRICS_SIZE_LARGE -> if (isTv) 28f else 21f
                else -> if (isTv) 24f else 18f
            }
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isActive) baseSp + 3f else baseSp)
            tv.setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
            tv.setTextColor(if (isActive) Color.WHITE else 0x99FFFFFF.toInt())

            if (!isTv) {
                tv.setOnClickListener {
                    userScrolling = false
                    pauseAutoScrollUntilMs = 0L
                    onLineSeekRequested?.invoke(line.timestampMs)
                }
            } else {
                tv.setOnClickListener(null)
            }
        }

        override fun getItemCount(): Int = items.size

        inner class LineHolder(val textView: TextView) : RecyclerView.ViewHolder(textView)
    }
}
