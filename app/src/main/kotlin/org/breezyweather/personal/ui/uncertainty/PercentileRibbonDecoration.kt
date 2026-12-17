package org.breezyweather.personal.ui.uncertainty

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration

/**
 * Vico [Decoration] rendering Weather Lab–style nested percentile ribbons beneath the mean/median
 * lines: an outer P10–P90 envelope (low alpha + subtle boundary hairlines) and an inner P25–P75
 * interquartile band (medium alpha).
 *
 * Geometry paths are cached across identical draw frames so finger scrubbing incurs 0 path
 * allocations and 0 vertex rebuilds.
 */
class PercentileRibbonDecoration(
    private val points: List<SpreadChartPoint>,
    private val outerFillColor: Color,
    private val innerFillColor: Color,
    private val outerBorderColor: Color = outerFillColor.copy(
        alpha = (outerFillColor.alpha * 2.4f).coerceAtMost(0.65f)
    ),
    private val outerBorderStrokeWidthPx: Float = 2.2f,
    private val verticalAxisPosition: Axis.Position.Vertical = Axis.Position.Vertical.End,
) : Decoration {

    private val outerPaint = Paint().apply {
        color = outerFillColor
        style = PaintingStyle.Fill
        isAntiAlias = true
    }

    private val innerPaint = Paint().apply {
        color = innerFillColor
        style = PaintingStyle.Fill
        isAntiAlias = true
    }

    private val outerBorderPaint = Paint().apply {
        color = outerBorderColor
        style = PaintingStyle.Stroke
        strokeWidth = outerBorderStrokeWidthPx
        isAntiAlias = true
    }

    private val outerPath = Path()
    private val innerPath = Path()
    private val upperHairlinePath = Path()
    private val lowerHairlinePath = Path()

    private var hasCachedGeometry = false
    private var cachedLeft = Float.NaN
    private var cachedTop = Float.NaN
    private var cachedRight = Float.NaN
    private var cachedBottom = Float.NaN
    private var cachedMinX = Double.NaN
    private var cachedMaxX = Double.NaN
    private var cachedMinY = Double.NaN
    private var cachedMaxY = Double.NaN
    private var cachedXStep = Double.NaN
    private var cachedXSpacing = Float.NaN
    private var cachedStartPadding = Float.NaN
    private var cachedScroll = Float.NaN
    private var cachedIsLtr = true

    override fun drawUnderLayers(context: CartesianDrawingContext) {
        if (points.size < 2) return

        val yRange = context.ranges.getYRange(verticalAxisPosition)
        val xStep = context.ranges.xStep
        val bounds = context.layerBounds
        val height = bounds.bottom - bounds.top
        if (yRange.length <= 0.0 || xStep <= 0.0 || height <= 0f) return

        val geometryChanged = !hasCachedGeometry ||
            cachedLeft != bounds.left ||
            cachedTop != bounds.top ||
            cachedRight != bounds.right ||
            cachedBottom != bounds.bottom ||
            cachedMinX != context.ranges.minX ||
            cachedMaxX != context.ranges.maxX ||
            cachedMinY != yRange.minY ||
            cachedMaxY != yRange.maxY ||
            cachedXStep != xStep ||
            cachedXSpacing != context.layerDimensions.xSpacing ||
            cachedStartPadding != context.layerDimensions.startPadding ||
            cachedScroll != context.scroll ||
            cachedIsLtr != context.isLtr

        if (geometryChanged) {
            val dir = context.layoutDirectionMultiplier.toFloat()
            val drawingStart = (if (context.isLtr) bounds.left else bounds.right) +
                dir * (context.layerDimensions.startPadding - context.scroll)

            fun xToPx(x: Double): Float {
                val stepOffset = ((x - context.ranges.minX) / xStep) * context.layerDimensions.xSpacing
                return drawingStart + dir * stepOffset.toFloat()
            }

            fun yToPx(y: Double): Float {
                val fraction = ((y - yRange.minY) / yRange.length).toFloat()
                return bounds.bottom - fraction * height
            }

            rebuildRibbonPath(
                target = outerPath,
                xToPx = ::xToPx,
                yToPx = ::yToPx,
                upperSelector = { it.stats.p90 },
                lowerSelector = { it.stats.p10 }
            )
            rebuildRibbonPath(
                target = innerPath,
                xToPx = ::xToPx,
                yToPx = ::yToPx,
                upperSelector = { it.stats.p75 },
                lowerSelector = { it.stats.p25 }
            )
            rebuildPolylinePath(
                target = upperHairlinePath,
                xToPx = ::xToPx,
                yToPx = ::yToPx,
                selector = { it.stats.p90 }
            )
            rebuildPolylinePath(
                target = lowerHairlinePath,
                xToPx = ::xToPx,
                yToPx = ::yToPx,
                selector = { it.stats.p10 }
            )

            hasCachedGeometry = true
            cachedLeft = bounds.left
            cachedTop = bounds.top
            cachedRight = bounds.right
            cachedBottom = bounds.bottom
            cachedMinX = context.ranges.minX
            cachedMaxX = context.ranges.maxX
            cachedMinY = yRange.minY
            cachedMaxY = yRange.maxY
            cachedXStep = xStep
            cachedXSpacing = context.layerDimensions.xSpacing
            cachedStartPadding = context.layerDimensions.startPadding
            cachedScroll = context.scroll
            cachedIsLtr = context.isLtr
        }

        context.canvas.save()
        context.canvas.clipRect(bounds)
        context.canvas.drawPath(outerPath, outerPaint)
        context.canvas.drawPath(innerPath, innerPaint)
        if (outerBorderStrokeWidthPx > 0f && outerBorderColor.alpha > 0f) {
            context.canvas.drawPath(upperHairlinePath, outerBorderPaint)
            context.canvas.drawPath(lowerHairlinePath, outerBorderPaint)
        }
        context.canvas.restore()
    }

    private inline fun rebuildRibbonPath(
        target: Path,
        xToPx: (Double) -> Float,
        yToPx: (Double) -> Float,
        upperSelector: (SpreadChartPoint) -> Double,
        lowerSelector: (SpreadChartPoint) -> Double,
    ) {
        target.reset()
        val first = points.first()
        target.moveTo(xToPx(first.timestampEpochMs.toDouble()), yToPx(upperSelector(first)))
        for (i in 1 until points.size) {
            val pt = points[i]
            target.lineTo(xToPx(pt.timestampEpochMs.toDouble()), yToPx(upperSelector(pt)))
        }
        for (i in points.lastIndex downTo 0) {
            val pt = points[i]
            target.lineTo(xToPx(pt.timestampEpochMs.toDouble()), yToPx(lowerSelector(pt)))
        }
        target.close()
    }

    private inline fun rebuildPolylinePath(
        target: Path,
        xToPx: (Double) -> Float,
        yToPx: (Double) -> Float,
        selector: (SpreadChartPoint) -> Double,
    ) {
        target.reset()
        val first = points.first()
        target.moveTo(xToPx(first.timestampEpochMs.toDouble()), yToPx(selector(first)))
        for (i in 1 until points.size) {
            val pt = points[i]
            target.lineTo(xToPx(pt.timestampEpochMs.toDouble()), yToPx(selector(pt)))
        }
    }
}
