package com.gambitpulse.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.DashPathEffect
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.min

/** Lightweight non-touchable overlay driven by normalized Fenshot board corners. */
internal class BestMoveArrowOverlay(
    context: Context,
    private val windowManager: WindowManager
) {
    private val view = ArrowView(context)
    private var attached = false

    init {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        windowManager.addView(view, params)
        attached = true
    }

    fun update(
        geometry: BoardPositionDecoder.BoardGeometry?,
        bestMove: String?,
        enemyReply: String?,
        accentColor: Int,
        showArrows: Boolean,
        customColors: Boolean
    ) {
        view.post {
            view.geometry = geometry
            view.bestMove = bestMove
            view.enemyReply = enemyReply
            view.accent = if (customColors) accentColor else Color.rgb(181, 138, 255)
            view.arrowsVisible = showArrows && geometry != null && !bestMove.isNullOrBlank()
            view.invalidate()
        }
    }

    fun clear() {
        view.post {
            view.bestMove = null
            view.enemyReply = null
            view.arrowsVisible = false
            view.invalidate()
        }
    }

    fun close() {
        if (attached) {
            try { windowManager.removeView(view) } catch (_: Exception) { }
            attached = false
        }
    }

    private class ArrowView(context: Context) : View(context) {
        init {
            // Match MediaProjection's full-display coordinate space, including
            // the status/navigation-bar regions captured in the source frame.
            @Suppress("DEPRECATION")
            systemUiVisibility = SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or SYSTEM_UI_FLAG_LAYOUT_STABLE
        }

        var geometry: BoardPositionDecoder.BoardGeometry? = null
        var bestMove: String? = null
        var enemyReply: String? = null
        var accent: Int = Color.MAGENTA
        var arrowsVisible: Boolean = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!arrowsVisible) return
            val board = geometry ?: return
            // Fenshot corners are normalized against the captured full-screen
            // frame. The overlay is laid out edge-to-edge so the same normalized
            // coordinates map to the same physical screen locations.
            val screenLocation = IntArray(2)
            getLocationOnScreen(screenLocation)
            val left = board.left * width - screenLocation[0]
            val top = board.top * height - screenLocation[1]
            val right = board.right * width - screenLocation[0]
            val bottom = board.bottom * height - screenLocation[1]
            val squareW = (right - left) / 8f
            val squareH = (bottom - top) / 8f
            if (squareW <= 0f || squareH <= 0f) return
            val primary = bestMove?.let { parseMove(it, board, left, top, squareW, squareH) } ?: return
            drawSquareGlow(canvas, primary.first, left, top, squareW, squareH, accent)
            drawSquareGlow(canvas, primary.second, left, top, squareW, squareH, accent)
            drawArrow(canvas, primary.first, primary.second, squareW, squareH, accent, false)
            val reply = enemyReply?.let { parseMove(it, board, left, top, squareW, squareH) }
            if (reply != null) {
                drawArrow(canvas, reply.first, reply.second, squareW, squareH, Color.rgb(255, 170, 65), true)
            }
        }

        private fun parseMove(
            uci: String,
            board: BoardPositionDecoder.BoardGeometry,
            left: Float,
            top: Float,
            squareW: Float,
            squareH: Float
        ): Pair<Pair<Float, Float>, Pair<Float, Float>>? {
            if (uci.length < 4) return null
            fun center(square: String): Pair<Float, Float>? {
                if (square.length < 2 || square[0] !in 'a'..'h' || square[1] !in '1'..'8') return null
                val file = square[0] - 'a'
                val rank = square[1].digitToInt()
                val col = if (board.blackAtBottom) 7 - file else file
                val row = if (board.blackAtBottom) rank - 1 else 8 - rank
                return (left + (col + .5f) * squareW) to (top + (row + .5f) * squareH)
            }
            val from = center(uci.substring(0, 2)) ?: return null
            val to = center(uci.substring(2, 4)) ?: return null
            return from to to
        }

        private fun drawSquareGlow(
            canvas: Canvas,
            point: Pair<Float, Float>,
            left: Float,
            top: Float,
            squareW: Float,
            squareH: Float,
            color: Int
        ) {
            val col = ((point.first - left) / squareW).toInt().coerceIn(0, 7)
            val row = ((point.second - top) / squareH).toInt().coerceIn(0, 7)
            val rect = RectF(left + col * squareW, top + row * squareH, left + (col + 1) * squareW, top + (row + 1) * squareH)
            fill.color = (color and 0x00FFFFFF) or 0x30000000
            canvas.drawRoundRect(rect, squareW * .08f, squareH * .08f, fill)
            paint.pathEffect = null
            paint.color = (color and 0x00FFFFFF) or 0xAA000000.toInt()
            paint.strokeWidth = min(squareW, squareH) * .045f
            canvas.drawRoundRect(RectF(rect).apply { inset(paint.strokeWidth / 2, paint.strokeWidth / 2) }, squareW * .07f, squareH * .07f, paint)
        }

        private fun drawArrow(
            canvas: Canvas,
            from: Pair<Float, Float>,
            to: Pair<Float, Float>,
            squareW: Float,
            squareH: Float,
            color: Int,
            secondary: Boolean
        ) {
            val dx = to.first - from.first
            val dy = to.second - from.second
            val distance = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (distance < 1f) return
            val ux = dx / distance
            val uy = dy / distance
            val unit = min(squareW, squareH)
            val inset = unit * .34f
            val endX = to.first - ux * inset
            val endY = to.second - uy * inset
            val dxCells = kotlin.math.abs(dx / squareW)
            val dyCells = kotlin.math.abs(dy / squareH)
            val knightLike = (kotlin.math.abs(dxCells - 1f) < .15f && kotlin.math.abs(dyCells - 2f) < .15f) ||
                (kotlin.math.abs(dxCells - 2f) < .15f && kotlin.math.abs(dyCells - 1f) < .15f)
            val horizontalFirst = dxCells < dyCells
            val radius = unit * .22f
            val path = Path().apply {
                moveTo(from.first, from.second)
                if (knightLike && horizontalFirst) {
                    val cornerX = endX
                    val cornerY = from.second
                    lineTo(cornerX - kotlin.math.sign(dx) * radius, cornerY)
                    quadTo(cornerX, cornerY, cornerX, cornerY + kotlin.math.sign(dy) * radius)
                } else if (knightLike) {
                    val cornerX = from.first
                    val cornerY = endY
                    lineTo(cornerX, cornerY - kotlin.math.sign(dy) * radius)
                    quadTo(cornerX, cornerY, cornerX + kotlin.math.sign(dx) * radius, cornerY)
                }
                lineTo(endX, endY)
            }
            val arrowUx = if (knightLike && horizontalFirst) 0f else if (knightLike) kotlin.math.sign(dx) else ux
            val arrowUy = if (knightLike && horizontalFirst) kotlin.math.sign(dy) else if (knightLike) 0f else uy
            val head = unit * if (secondary) .17f else .22f
            val wing = unit * if (secondary) .12f else .16f
            val baseX = endX - arrowUx * head
            val baseY = endY - arrowUy * head
            val headPath = Path().apply {
                moveTo(endX, endY)
                lineTo(baseX - arrowUy * wing, baseY + arrowUx * wing)
                lineTo(baseX + arrowUy * wing, baseY - arrowUx * wing)
                close()
            }
            paint.style = Paint.Style.STROKE
            paint.pathEffect = if (secondary) DashPathEffect(floatArrayOf(unit * .22f, unit * .16f), 0f) else null
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = (color and 0x00FFFFFF) or 0x66000000
            paint.strokeWidth = unit * if (secondary) .10f else .22f
            canvas.drawPath(path, paint)
            paint.color = (color and 0x00FFFFFF) or (if (secondary) 0xCC000000.toInt() else 0xEE000000.toInt())
            paint.strokeWidth = unit * if (secondary) .055f else .095f
            canvas.drawPath(path, paint)
            paint.pathEffect = null
            fill.color = (color and 0x00FFFFFF) or 0xFF000000.toInt()
            canvas.drawPath(headPath, fill)
            if (!secondary) {
                paint.color = Color.WHITE
                paint.strokeWidth = unit * .025f
                canvas.drawPath(path, paint)
            }
        }
    }
}
