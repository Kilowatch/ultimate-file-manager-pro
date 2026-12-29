package za.kilowatch.ultimatefilemanager.ui

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.util.Collections
import java.util.WeakHashMap

/**
 * Centralized, non-destructive long-press tooltip utility for icon-only buttons.
 *
 * Mobile-only: gated off on Android TV (`DeviceUtils.isTvDevice`) so holding OK/Select slightly
 * too long on a TV remote never suppresses a click.
 *
 * Safety invariants:
 * - Never attaches to non-clickable views (avoids stealing taps from parent rows/cards).
 * - Never attaches to views where `isLongClickable == true` (protects existing long-press menus
 *   such as `btnToggleGrid` and `btnToggleList`).
 * - Skips explicit touch-drag exclusions (`DEFAULT_EXCLUDED_IDS`, e.g. `R.id.dividerHandle`).
 * - Never attaches to `RecyclerView` item root containers (protects multi-select & tab drag),
 *   while automatically wiring inline icon-only buttons inside attached RecyclerView children.
 */
object IconTooltipHelper {

    val DEFAULT_EXCLUDED_IDS: Set<Int> = setOf(
        R.id.dividerHandle
    )

    private val attachedRecyclerViews: MutableSet<RecyclerView> =
        Collections.newSetFromMap(WeakHashMap())

    /**
     * Pure-Kotlin qualification predicate (unit-testable without Android framework).
     */
    internal fun shouldAttachTooltip(
        isClickable: Boolean,
        isLongClickable: Boolean,
        hasExistingTooltip: Boolean,
        isExcluded: Boolean,
        isZeroSizeGone: Boolean,
        isIconOnlyControl: Boolean,
        contentDescription: CharSequence?
    ): Boolean {
        if (!isClickable) return false
        if (isLongClickable) return false
        if (hasExistingTooltip) return false
        if (isExcluded) return false
        if (isZeroSizeGone) return false
        if (!isIconOnlyControl) return false
        return !contentDescription.isNullOrBlank()
    }

    /**
     * Walks [root] and attaches long-press tooltips from `contentDescription` to all qualifying
     * icon-only clickable views. No-op on Android TV.
     */
    fun attachTooltips(root: View?, excludeIds: Set<Int> = DEFAULT_EXCLUDED_IDS) {
        if (root == null) return
        if (DeviceUtils.isTvDevice(root.context)) return
        traverse(root, excludeIds, isRecyclerItemRoot = false)
    }

    private fun traverse(view: View, excludeIds: Set<Int>, isRecyclerItemRoot: Boolean) {
        if (view.id != View.NO_ID && view.id in excludeIds) return

        if (view is RecyclerView) {
            attachRecyclerViewListener(view, excludeIds)
            for (i in 0 until view.childCount) {
                traverse(view.getChildAt(i), excludeIds, isRecyclerItemRoot = true)
            }
            return
        }

        if (!isRecyclerItemRoot) {
            maybeAttachToView(view, excludeIds)
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                traverse(view.getChildAt(i), excludeIds, isRecyclerItemRoot = false)
            }
        }
    }

    private fun attachRecyclerViewListener(rv: RecyclerView, excludeIds: Set<Int>) {
        if (!attachedRecyclerViews.add(rv)) return
        rv.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                if (DeviceUtils.isTvDevice(view.context)) return
                traverse(view, excludeIds, isRecyclerItemRoot = true)
            }

            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })
    }

    private fun maybeAttachToView(view: View, excludeIds: Set<Int>) {
        val isZeroSizeGone = view.visibility == View.GONE &&
            view.layoutParams?.let { it.width == 0 && it.height == 0 } == true

        val isIconOnly = isIconOnlyControl(view)
        val label = resolveLabel(view)

        val qualify = shouldAttachTooltip(
            isClickable = view.isClickable,
            isLongClickable = view.isLongClickable,
            hasExistingTooltip = view.tooltipText != null,
            isExcluded = view.id != View.NO_ID && view.id in excludeIds,
            isZeroSizeGone = isZeroSizeGone,
            isIconOnlyControl = isIconOnly,
            contentDescription = label
        )

        if (qualify && label != null) {
            TooltipCompat.setTooltipText(view, label)
        }
    }

    private fun isIconOnlyControl(view: View): Boolean = when (view) {
        is EditText, is CompoundButton -> false
        is FloatingActionButton -> true
        is ImageView -> true
        is MaterialButton -> view.text.isNullOrBlank()
        is Button -> view.text.isNullOrBlank()
        is TextView -> false
        is ViewGroup -> view.childCount == 1 && view.getChildAt(0) is ImageView
        else -> false
    }

    private fun resolveLabel(view: View): CharSequence? {
        val own = view.contentDescription
        if (!own.isNullOrBlank()) return own
        if (view is ViewGroup && view.childCount == 1) {
            val child = view.getChildAt(0)
            if (child is ImageView && !child.contentDescription.isNullOrBlank()) {
                return child.contentDescription
            }
        }
        return null
    }
}

/**
 * Updates both `contentDescription` (always, for TalkBack on Mobile & TV) and long-press tooltip
 * (on Mobile only, when `!isLongClickable`). Use for dynamic icon buttons such as `btnSelectAll`
 * and `btnCanvasEdit`.
 */
fun View.setAccessibleTooltip(text: CharSequence?) {
    contentDescription = text
    if (!isLongClickable && !DeviceUtils.isTvDevice(context)) {
        TooltipCompat.setTooltipText(this, text)
    }
}
