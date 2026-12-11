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
 * lines: an outer P10–P90 envelope (low alpha) and an inner P25–P75 interquartile band (medium alpha).
 */
class PercentileRibbonDecoration(
    private val points: List<SpreadChartPoint>,
    private val outerFillColor: Color,
    private val innerFillColor: Color,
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

    override fun drawUnderLayers(context: CartesianDrawingContext) {
        if (points.size < 2) return

        val yRange = context.ranges.getYRange(verticalAxisPosition)
        val xStep = context.ranges.xStep
        val bounds = context.layerBounds
        val height = bounds.bottom - bounds.top
        if (yRange.length <= 0.0 || xStep <= 0.0 || height <= 0f) return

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

        val outerPath = buildRibbonPath(
            xToPx = ::xToPx,
            yToPx = ::yToPx,
            upperSelector = { it.stats.p90 },
            lowerSelector = { it.stats.p10 }
        )
        val innerPath = buildRibbonPath(
            xToPx = ::xToPx,
            yToPx = ::yToPx,
            upperSelector = { it.stats.p75 },
            lowerSelector = { it.stats.p25 }
        )

        context.canvas.save()
        context.canvas.clipRect(bounds)
        context.canvas.drawPath(outerPath, outerPaint)
        context.canvas.drawPath(innerPath, innerPaint)
        context.canvas.restore()
    }

    private inline fun buildRibbonPath(
        xToPx: (Double) -> Float,
        yToPx: (Double) -> Float,
        upperSelector: (SpreadChartPoint) -> Double,
        lowerSelector: (SpreadChartPoint) -> Double,
    ): Path {
        val path = Path()
        val first = points.first()
        path.moveTo(xToPx(first.timestampEpochMs.toDouble()), yToPx(upperSelector(first)))
        for (i in 1 until points.size) {
            val pt = points[i]
            path.lineTo(xToPx(pt.timestampEpochMs.toDouble()), yToPx(upperSelector(pt)))
        }
        for (i in points.lastIndex downTo 0) {
            val pt = points[i]
            path.lineTo(xToPx(pt.timestampEpochMs.toDouble()), yToPx(lowerSelector(pt)))
        }
        path.close()
        return path
    }
}
