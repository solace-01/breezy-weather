package org.breezyweather.personal.ui.common

import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import com.patrykandpatrick.vico.compose.common.Fill
import kotlinx.collections.immutable.ImmutableMap
import java.util.Collections
import kotlin.math.roundToInt

/**
 * Caches a multi-stop vertical [LinearGradientShader] across draw frames as long as
 * the chart's vertical layer bounds (`top`, `bottom`) and Y-axis range (`minY`, `maxY`) remain
 * unchanged.
 *
 * Eliminates the 120–240 Hz per-frame `LinkedHashMap` + sorting + JNI `LinearGradientShader`
 * allocation storm inside Vico's default `ColorScaleLineFill` / `ColorScaleAreaFill` when
 * scrubbing a marker across multi-colored charts (UV Index, Air Quality, Temperature, Wind).
 */
internal class CachedColorScaleShaderHolder(
    colors: Map<Float, Color>,
    private val verticalAxisPosition: Axis.Position.Vertical?,
) {
    // Pre-sorted ONCE descending by Y-value (top of chart -> bottom of chart).
    private val sortedStops: List<Pair<Float, Color>> = colors.entries
        .sortedByDescending { it.key }
        .map { it.key to it.value }

    private var cachedTop: Float = Float.NaN
    private var cachedBottom: Float = Float.NaN
    private var cachedMinY: Double = Double.NaN
    private var cachedMaxY: Double = Double.NaN
    private var cachedShader: Shader? = null

    fun getOrCreateShader(context: CartesianDrawingContext): Shader {
        val bounds = context.layerBounds
        val yRange = context.ranges.getYRange(verticalAxisPosition)
        val top = bounds.top
        val bottom = bounds.bottom
        val minY = yRange.minY
        val maxY = yRange.maxY

        val existing = cachedShader
        if (existing != null &&
            top == cachedTop &&
            bottom == cachedBottom &&
            minY == cachedMinY &&
            maxY == cachedMaxY
        ) {
            return existing
        }

        val (gradColors, gradStops) = buildClampedGradientStops(
            sortedDescStops = sortedStops,
            minY = minY,
            maxY = maxY
        )
        val safeBottom = if (bottom > top) bottom else top + 1f
        val created = LinearGradientShader(
            from = Offset(0f, top),
            to = Offset(0f, safeBottom),
            colors = gradColors,
            colorStops = gradStops,
            tileMode = TileMode.Clamp
        )
        cachedTop = top
        cachedBottom = bottom
        cachedMinY = minY
        cachedMaxY = maxY
        cachedShader = created
        return created
    }

    companion object {
        internal fun buildClampedGradientStops(
            sortedDescStops: List<Pair<Float, Color>>,
            minY: Double,
            maxY: Double,
        ): Pair<List<Color>, List<Float>> {
            if (sortedDescStops.isEmpty()) {
                return listOf(Color.Gray, Color.Gray) to listOf(0f, 1f)
            }
            if (sortedDescStops.size == 1 || !minY.isFinite() || !maxY.isFinite() || maxY <= minY) {
                val c = sortedDescStops.first().second
                return listOf(c, c) to listOf(0f, 1f)
            }

            fun sampleColorAt(y: Double): Color {
                val first = sortedDescStops.first()
                if (y >= first.first) return first.second
                val last = sortedDescStops.last()
                if (y <= last.first) return last.second
                for (i in 0 until sortedDescStops.lastIndex) {
                    val (yHi, cHi) = sortedDescStops[i]
                    val (yLo, cLo) = sortedDescStops[i + 1]
                    if (y <= yHi && y >= yLo) {
                        val span = (yHi - yLo).toDouble()
                        if (span <= 0.0) return cHi
                        val fraction = ((yHi - y) / span).toFloat().coerceIn(0f, 1f)
                        return lerp(cHi, cLo, fraction)
                    }
                }
                return last.second
            }

            val spanY = maxY - minY
            val outColors = ArrayList<Color>(sortedDescStops.size + 2)
            val outPositions = ArrayList<Float>(sortedDescStops.size + 2)

            // Exact color at top of layer (pos = 0f, y = maxY)
            outColors.add(sampleColorAt(maxY))
            outPositions.add(0f)

            // Interior stops strictly within (minY, maxY)
            for ((yVal, color) in sortedDescStops) {
                if (yVal < maxY && yVal > minY) {
                    val pos = ((maxY - yVal) / spanY).toFloat().coerceIn(0f, 1f)
                    if (pos > outPositions.last()) {
                        outColors.add(color)
                        outPositions.add(pos)
                    }
                }
            }

            // Exact color at bottom of layer (pos = 1f, y = minY)
            outColors.add(sampleColorAt(minY))
            outPositions.add(1f)

            return outColors to outPositions
        }
    }
}

/**
 * Zero-allocation-per-scrub [LineCartesianLayer.LineFill] backed by a cached multi-stop vertical
 * gradient shader.
 */
class CachedColorScaleLineFill(
    colors: Map<Float, Color>,
    verticalAxisPosition: Axis.Position.Vertical?,
) : LineCartesianLayer.LineFill {

    private val shaderHolder = CachedColorScaleShaderHolder(colors, verticalAxisPosition)
    private val paint = Paint()
    private var lastAppliedShader: Shader? = null

    override fun draw(
        context: CartesianDrawingContext,
        halfLineThickness: Float,
        verticalAxisPosition: Axis.Position.Vertical?,
    ) {
        val shader = shaderHolder.getOrCreateShader(context)
        if (lastAppliedShader !== shader) {
            paint.shader = shader
            lastAppliedShader = shader
        }
        val bounds = context.layerBounds
        context.canvas.drawRect(
            left = bounds.left,
            top = bounds.top - halfLineThickness,
            right = bounds.right,
            bottom = bounds.bottom + halfLineThickness,
            paint = paint
        )
    }
}

/**
 * Zero-allocation-per-scrub [LineCartesianLayer.AreaFill] backed by a cached multi-stop vertical
 * gradient shader and a single reusable [Path].
 */
class CachedColorScaleAreaFill(
    colors: Map<Float, Color>,
    private val verticalAxisPosition: Axis.Position.Vertical?,
    alphaFactor: Float = 0.5f,
) : LineCartesianLayer.AreaFill {

    private val translucentColors: Map<Float, Color> = buildMap(colors.size) {
        val alphaInt = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
        colors.forEach { (stop, color) ->
            put(stop, Color(ColorUtils.setAlphaComponent(color.toArgb(), alphaInt)))
        }
    }

    private val shaderHolder = CachedColorScaleShaderHolder(translucentColors, verticalAxisPosition)
    private val paint = Paint()
    private val areaPath = Path()
    private var lastAppliedShader: Shader? = null

    override fun draw(
        context: CartesianDrawingContext,
        linePath: Path,
        halfLineThickness: Float,
        verticalAxisPosition: Axis.Position.Vertical?,
    ) {
        val bounds = context.layerBounds
        if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return

        val yRange = context.ranges.getYRange(this.verticalAxisPosition ?: verticalAxisPosition)
        val splitY = if (yRange.length > 0.0) {
            val fractionFromBottom = ((0.0 - yRange.minY) / yRange.length).toFloat()
            (bounds.bottom - fractionFromBottom * (bounds.bottom - bounds.top))
                .coerceIn(bounds.top, bounds.bottom)
        } else {
            bounds.bottom
        }

        val lineBounds = linePath.getBounds()
        if (lineBounds.isEmpty) return

        areaPath.rewind()
        areaPath.addPath(linePath)
        val endX = if (context.isLtr) lineBounds.right else lineBounds.left
        val startX = if (context.isLtr) lineBounds.left else lineBounds.right
        areaPath.lineTo(endX, splitY)
        areaPath.lineTo(startX, splitY)
        areaPath.close()

        val shader = shaderHolder.getOrCreateShader(context)
        if (lastAppliedShader !== shader) {
            paint.shader = shader
            lastAppliedShader = shader
        }
        context.canvas.drawPath(areaPath, paint)
    }
}

@Composable
fun rememberCachedColorScaleLineFill(
    colors: ImmutableMap<Float, Color>,
    verticalAxisPosition: Axis.Position.Vertical?,
): LineCartesianLayer.LineFill {
    return remember(colors, verticalAxisPosition) {
        CachedColorScaleLineFill(colors, verticalAxisPosition)
    }
}

@Composable
fun rememberCachedColorScaleAreaFill(
    colors: ImmutableMap<Float, Color>,
    verticalAxisPosition: Axis.Position.Vertical?,
    alphaFactor: Float = 0.5f,
): LineCartesianLayer.AreaFill {
    return remember(colors, verticalAxisPosition, alphaFactor) {
        CachedColorScaleAreaFill(colors, verticalAxisPosition, alphaFactor)
    }
}

/**
 * Wraps any [CartesianMarkerVisibilityListener] so high-frequency 120–240 Hz sub-pixel touch moves
 * only forward `onUpdated` when the snapped target X-value (hour) actually changes.
 */
@Composable
fun rememberXSnappedMarkerVisibilityListener(
    delegate: CartesianMarkerVisibilityListener?,
): CartesianMarkerVisibilityListener? {
    if (delegate == null) return null
    val currentDelegate = rememberUpdatedState(delegate)
    return remember(delegate) {
        object : CartesianMarkerVisibilityListener {
            private var lastSnappedX: Double = Double.NaN

            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                val x = targets.firstOrNull()?.x ?: Double.NaN
                if (x == lastSnappedX) return
                lastSnappedX = x
                currentDelegate.value.onShown(marker, targets)
            }

            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                val x = targets.firstOrNull()?.x ?: Double.NaN
                if (x == lastSnappedX) return
                lastSnappedX = x
                currentDelegate.value.onUpdated(marker, targets)
            }

            override fun onHidden(marker: CartesianMarker) {
                if (lastSnappedX.isNaN()) return
                lastSnappedX = Double.NaN
                currentDelegate.value.onHidden(marker)
            }
        }
    }
}

/**
 * Transparent solid [LineCartesianLayer.LineFill] that activates Vico 3.4's direct hardware-GPU
 * `Line.draw` fast path (`getFillColor() != null`), completely bypassing Vico's 2x full-screen
 * CPU software `ImageBitmap` + `BlendMode.SrcIn` + GPU texture upload + `getPixel()` readback
 * pipeline that caused 5–11 FPS (90–200 ms/frame) lag during finger scrubbing and pager swipes.
 *
 * Pair with [GpuColorScaleAreaAndLineFill] in `areaFill` to draw both the translucent vertical
 * gradient area and the crisp multi-stop vertical gradient stroke directly on the GPU canvas.
 */
val TRANSPARENT_GPU_FAST_PATH_LINE_FILL: LineCartesianLayer.LineFill =
    LineCartesianLayer.LineFill.single(Fill(Color.Transparent))

/**
 * 100% hardware-accelerated GPU [LineCartesianLayer.AreaFill] that renders:
 * 1. Optional translucent multi-stop vertical gradient area fill beneath `linePath`
 * 2. Crisp multi-stop vertical gradient line stroke directly onto `context.canvas`
 *
 * Zero offscreen software bitmaps, zero CPU `SrcIn` compositing, zero per-frame shader allocations.
 */
class GpuColorScaleAreaAndLineFill(
    lineColors: Map<Float, Color>,
    private val verticalAxisPosition: Axis.Position.Vertical?,
    private val drawAreaFill: Boolean = true,
    areaColors: Map<Float, Color>? = null,
    alphaFactor: Float = 0.5f,
    private val areaBaselineY: Double = 0.0,
) : LineCartesianLayer.AreaFill {

    private val solidLineColor: Color? = lineColors.values
        .distinct()
        .singleOrNull()
    private val lineShaderHolder: CachedColorScaleShaderHolder? = if (solidLineColor == null) {
        CachedColorScaleShaderHolder(lineColors, verticalAxisPosition)
    } else {
        null
    }
    private val strokePaint = Paint().apply {
        isAntiAlias = true
        style = PaintingStyle.Stroke
        strokeCap = StrokeCap.Round
        strokeJoin = StrokeJoin.Round
        if (solidLineColor != null) {
            color = solidLineColor
        }
    }
    private var lastAppliedLineShader: Shader? = null

    private val solidAreaColor: Color? = if (drawAreaFill) {
        val resolved = areaColors ?: buildMap(lineColors.size) {
            val alphaInt = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
            lineColors.forEach { (stop, color) ->
                put(stop, Color(ColorUtils.setAlphaComponent(color.toArgb(), alphaInt)))
            }
        }
        resolved.values.distinct().singleOrNull()
    } else {
        null
    }
    private val areaShaderHolder: CachedColorScaleShaderHolder? = if (drawAreaFill && solidAreaColor == null) {
        val resolvedAreaColors = areaColors ?: buildMap(lineColors.size) {
            val alphaInt = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
            lineColors.forEach { (stop, color) ->
                put(stop, Color(ColorUtils.setAlphaComponent(color.toArgb(), alphaInt)))
            }
        }
        CachedColorScaleShaderHolder(resolvedAreaColors, verticalAxisPosition)
    } else {
        null
    }
    private val areaPaint = Paint().apply {
        isAntiAlias = true
        if (solidAreaColor != null) {
            color = solidAreaColor
        }
    }
    private val areaPath = Path()
    private var lastAppliedAreaShader: Shader? = null

    override fun draw(
        context: CartesianDrawingContext,
        linePath: Path,
        halfLineThickness: Float,
        verticalAxisPosition: Axis.Position.Vertical?,
    ) {
        val bounds = context.layerBounds
        if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return

        if (drawAreaFill) {
            val lineBounds = linePath.getBounds()
            if (!lineBounds.isEmpty) {
                val yRange = context.ranges.getYRange(this.verticalAxisPosition ?: verticalAxisPosition)
                val splitY = if (yRange.length > 0.0) {
                    val fractionFromBottom = ((areaBaselineY - yRange.minY) / yRange.length).toFloat()
                    (bounds.bottom - fractionFromBottom * (bounds.bottom - bounds.top))
                        .coerceIn(bounds.top, bounds.bottom)
                } else {
                    bounds.bottom
                }

                areaPath.rewind()
                areaPath.addPath(linePath)
                val endX = if (context.isLtr) lineBounds.right else lineBounds.left
                val startX = if (context.isLtr) lineBounds.left else lineBounds.right
                areaPath.lineTo(endX, splitY)
                areaPath.lineTo(startX, splitY)
                areaPath.close()

                val areaHolder = areaShaderHolder
                if (areaHolder != null) {
                    val areaShader = areaHolder.getOrCreateShader(context)
                    if (lastAppliedAreaShader !== areaShader) {
                        areaPaint.shader = areaShader
                        lastAppliedAreaShader = areaShader
                    }
                }
                context.canvas.drawPath(areaPath, areaPaint)
            }
        }

        val lineHolder = lineShaderHolder
        if (lineHolder != null) {
            val lineShader = lineHolder.getOrCreateShader(context)
            if (lastAppliedLineShader !== lineShader) {
                strokePaint.shader = lineShader
                lastAppliedLineShader = lineShader
            }
        }
        val strokeWidthPx = (halfLineThickness * 2f).coerceAtLeast(1f)
        if (strokePaint.strokeWidth != strokeWidthPx) {
            strokePaint.strokeWidth = strokeWidthPx
        }
        context.canvas.drawPath(linePath, strokePaint)
    }
}

/**
 * Ultra-lightweight [CartesianMarker] that draws ONLY a crisp vertical guideline on the GPU
 * canvas when a chart uses an external Compose header readout (no floating pill). Eliminates
 * Vico's per-frame `DefaultCartesianMarker.ValueFormatter` + `TextMeasurer` layout overhead.
 */
class GuidelineOnlyCartesianMarker(
    private val lineColor: Color,
    private val strokeWidth: Dp = 1.dp,
) : CartesianMarker {

    private val paint = Paint().apply {
        color = lineColor
        isAntiAlias = true
        style = PaintingStyle.Stroke
    }

    override fun drawUnderLayers(
        context: CartesianDrawingContext,
        targets: List<CartesianMarker.Target>,
    ) {
        val target = targets.firstOrNull() ?: return
        val bounds = context.layerBounds
        val x = target.canvasX.coerceIn(bounds.left, bounds.right)
        with(context) {
            val px = strokeWidth.pixels
            if (paint.strokeWidth != px) {
                paint.strokeWidth = px
            }
            canvas.drawLine(
                p1 = Offset(x, bounds.top),
                p2 = Offset(x, bounds.bottom),
                paint = paint
            )
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GuidelineOnlyCartesianMarker) return false
        return lineColor == other.lineColor && strokeWidth == other.strokeWidth
    }

    override fun hashCode(): Int {
        return 31 * lineColor.hashCode() + strokeWidth.hashCode()
    }
}

/**
 * Bounded LRU cache for Sun/Moon ephemeris altitude points so horizontal pager swipes
 * never re-run SunCalc trigonometry on the main thread for already-visited days.
 */
object SunMoonAstroCache {
    private const val MAX_ENTRIES = 64
    private val cache: MutableMap<String, ImmutableMap<Long, Double>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImmutableMap<Long, Double>>(MAX_ENTRIES + 1, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, ImmutableMap<Long, Double>>?,
            ): Boolean = size > MAX_ENTRIES
        }
    )

    fun getOrCompute(
        latitude: Double,
        longitude: Double,
        startMs: Long,
        endMs: Long,
        isSun: Boolean,
        compute: () -> ImmutableMap<Long, Double>,
    ): ImmutableMap<Long, Double> {
        val latBucket = (latitude * 100.0).roundToInt()
        val lonBucket = (longitude * 100.0).roundToInt()
        val key = "$latBucket:$lonBucket:$startMs:$endMs:$isSun"
        cache[key]?.let { return it }
        return compute().also { cache[key] = it }
    }
}
