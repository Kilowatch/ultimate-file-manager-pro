package za.kilowatch.ultimatefilemanager.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * Deterministic 1:1 square [FrameLayout] that derives its height directly from
 * its measured width during [onMeasure], avoiding `ConstraintLayout` dimension-ratio
 * solver drift inside `RecyclerView` grid items.
 */
class SquareFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        if (widthMode != MeasureSpec.UNSPECIFIED) {
            val size = MeasureSpec.getSize(widthMeasureSpec)
            val squareSpec = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
            super.onMeasure(widthMeasureSpec, squareSpec)
        } else if (heightMode != MeasureSpec.UNSPECIFIED) {
            val size = MeasureSpec.getSize(heightMeasureSpec)
            val squareSpec = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
            super.onMeasure(squareSpec, heightMeasureSpec)
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}
