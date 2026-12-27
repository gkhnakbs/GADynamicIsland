package com.gkhnakbs.gadynamicisland.core.ui.island.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Stitch "Dynamic Island Bento Spec" (Obsidian Island System) içinde kullanılan
 * tüm Material Symbols ikonlarının sıfır-tahsisli (Zero-Allocation) vektörel karşılıkları.
 */
@Immutable
enum class ObsidianSymbol {
    TERMINAL,
    TUNE,
    PERSON,
    TRANSITION_PUSH,
    TURN_RIGHT,
    TIMER,
    ARROW_DOWNWARD,
    FULLSCREEN,
    BLUETOOTH_AUDIO,
    LYRICS,
    FAVORITE,
    SKIP_PREVIOUS,
    PAUSE,
    PLAY,
    SKIP_NEXT,
    NAVIGATION,
    CLOSE,
    TWO_WHEELER,
    MIC_OFF,
    CALL_END,
    CALL,
    SEND,
    WIDGETS,
    DRAG_INDICATOR,
    CONTENT_COPY,
    ADD_CIRCLE,
    FLASHLIGHT_ON,
    POWER_SETTINGS_NEW,
    DOCUMENT_SCANNER,
    SHARE,
    DELETE,
    REPLAY,
    VIDEOCAM,
    BOLT,
    VERIFIED_USER,
    HEADPHONES,
    BATTERY_FULL,
    NOTIFICATIONS_OFF,
    CONTACTLESS,
    CHECK,
    VIEW_CAROUSEL,
    NOTIFICATION_IMPORTANT,
    LAYERS,
    SPEED,
    VOLUME_UP,
    VOLUME_OFF,
    VIBRATION,
    SWAP_HORIZ
}

/**
 * XML VectorDrawable veya ImageVector tahsisi yapmadan, Path geometrisini
 * Modifier.drawWithCache aşamasında yalnızca bir kez hesaplayıp (Zero-Allocation)
 * GPU üzerinde çizen yüksek performanslı sembol bileşeni.
 */
@Composable
fun ObsidianSymbolGlyph(
    symbol: ObsidianSymbol,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp
) {
    val currentSymbol by rememberUpdatedState(symbol)
    val currentTint by rememberUpdatedState(tint)

    Spacer(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val activeSymbol = currentSymbol
                val w = this.size.width
                val h = this.size.height
                val strokePx = (this.size.minDimension * 0.105f).coerceAtLeast(1.4f)
                val stroke = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                val primaryPath = Path()
                val secondaryPath = Path()
                buildSymbolPaths(
                    symbol = activeSymbol,
                    w = w,
                    h = h,
                    primary = primaryPath,
                    secondary = secondaryPath
                )

                onDrawBehind {
                    drawCachedSymbol(
                        symbol = activeSymbol,
                        tint = currentTint,
                        w = w,
                        h = h,
                        strokePx = strokePx,
                        stroke = stroke,
                        primary = primaryPath,
                        secondary = secondaryPath
                    )
                }
            }
    )
}

private fun buildSymbolPaths(
    symbol: ObsidianSymbol,
    w: Float,
    h: Float,
    primary: Path,
    secondary: Path
) {
    primary.reset()
    secondary.reset()

    when (symbol) {
        ObsidianSymbol.TERMINAL -> {
            primary.moveTo(w * 0.24f, h * 0.34f)
            primary.lineTo(w * 0.44f, h * 0.50f)
            primary.lineTo(w * 0.24f, h * 0.66f)
            primary.moveTo(w * 0.50f, h * 0.66f)
            primary.lineTo(w * 0.76f, h * 0.66f)
        }

        ObsidianSymbol.TRANSITION_PUSH -> {
            primary.moveTo(w * 0.48f, h * 0.30f)
            primary.lineTo(w * 0.70f, h * 0.50f)
            primary.lineTo(w * 0.48f, h * 0.70f)
            primary.moveTo(w * 0.22f, h * 0.50f)
            primary.lineTo(w * 0.68f, h * 0.50f)
        }

        ObsidianSymbol.TURN_RIGHT -> {
            primary.moveTo(w * 0.28f, h * 0.76f)
            primary.lineTo(w * 0.28f, h * 0.42f)
            primary.lineTo(w * 0.72f, h * 0.42f)
            primary.moveTo(w * 0.54f, h * 0.24f)
            primary.lineTo(w * 0.74f, h * 0.42f)
            primary.lineTo(w * 0.54f, h * 0.60f)
        }

        ObsidianSymbol.ARROW_DOWNWARD -> {
            primary.moveTo(w * 0.50f, h * 0.22f)
            primary.lineTo(w * 0.50f, h * 0.76f)
            primary.moveTo(w * 0.30f, h * 0.56f)
            primary.lineTo(w * 0.50f, h * 0.78f)
            primary.lineTo(w * 0.70f, h * 0.56f)
        }

        ObsidianSymbol.FULLSCREEN -> {
            // 4 köşe braketi
            primary.moveTo(w * 0.22f, h * 0.38f)
            primary.lineTo(w * 0.22f, h * 0.22f)
            primary.lineTo(w * 0.38f, h * 0.22f)

            primary.moveTo(w * 0.62f, h * 0.22f)
            primary.lineTo(w * 0.78f, h * 0.22f)
            primary.lineTo(w * 0.78f, h * 0.38f)

            primary.moveTo(w * 0.78f, h * 0.62f)
            primary.lineTo(w * 0.78f, h * 0.78f)
            primary.lineTo(w * 0.62f, h * 0.78f)

            primary.moveTo(w * 0.38f, h * 0.78f)
            primary.lineTo(w * 0.22f, h * 0.78f)
            primary.lineTo(w * 0.22f, h * 0.62f)
        }

        ObsidianSymbol.BLUETOOTH_AUDIO -> {
            primary.moveTo(w * 0.32f, h * 0.32f)
            primary.lineTo(w * 0.66f, h * 0.66f)
            primary.lineTo(w * 0.48f, h * 0.82f)
            primary.lineTo(w * 0.48f, h * 0.18f)
            primary.lineTo(w * 0.66f, h * 0.34f)
            primary.lineTo(w * 0.32f, h * 0.68f)
        }

        ObsidianSymbol.LYRICS -> {
            primary.moveTo(w * 0.38f, h * 0.68f)
            primary.lineTo(w * 0.38f, h * 0.26f)
            primary.lineTo(w * 0.74f, h * 0.20f)
            primary.lineTo(w * 0.74f, h * 0.60f)
        }

        ObsidianSymbol.FAVORITE -> {
            val sx = w / 24f
            val sy = h / 24f
            primary.moveTo(12.0f * sx, 20.15f * sy)
            primary.lineTo(10.65f * sx, 18.92f * sy)
            primary.cubicTo(5.8f * sx, 14.52f * sy, 2.8f * sx, 11.72f * sy, 2.8f * sx, 8.4f * sy)
            primary.cubicTo(2.8f * sx, 5.65f * sy, 4.95f * sx, 3.5f * sy, 7.7f * sx, 3.5f * sy)
            primary.cubicTo(9.35f * sx, 3.5f * sy, 10.95f * sx, 4.3f * sy, 12.0f * sx, 5.6f * sy)
            primary.cubicTo(13.05f * sx, 4.3f * sy, 14.65f * sx, 3.5f * sy, 16.3f * sx, 3.5f * sy)
            primary.cubicTo(19.05f * sx, 3.5f * sy, 21.2f * sx, 5.65f * sy, 21.2f * sx, 8.4f * sy)
            primary.cubicTo(21.2f * sx, 11.72f * sy, 18.2f * sx, 14.52f * sy, 13.35f * sx, 18.92f * sy)
            primary.close()
        }

        ObsidianSymbol.CONTENT_COPY -> {
            val sx = w / 24f
            val sy = h / 24f
            // Sol-alt L şeklindeki arka sayfa çizgisi (Görsel 1 ile birebir)
            primary.moveTo(4.0f * sx, 6.5f * sy)
            primary.lineTo(4.0f * sx, 18.5f * sy)
            primary.quadraticTo(4.0f * sx, 20.5f * sy, 6.0f * sx, 20.5f * sy)
            primary.lineTo(15.5f * sx, 20.5f * sy)
        }

        ObsidianSymbol.SKIP_PREVIOUS -> {
            primary.moveTo(w * 0.74f, h * 0.26f)
            primary.lineTo(w * 0.38f, h * 0.50f)
            primary.lineTo(w * 0.74f, h * 0.74f)
            primary.close()
        }

        ObsidianSymbol.PLAY -> {
            primary.moveTo(w * 0.34f, h * 0.24f)
            primary.lineTo(w * 0.76f, h * 0.50f)
            primary.lineTo(w * 0.34f, h * 0.76f)
            primary.close()
        }

        ObsidianSymbol.SKIP_NEXT -> {
            primary.moveTo(w * 0.26f, h * 0.26f)
            primary.lineTo(w * 0.62f, h * 0.50f)
            primary.lineTo(w * 0.26f, h * 0.74f)
            primary.close()
        }

        ObsidianSymbol.NAVIGATION -> {
            primary.moveTo(w * 0.50f, h * 0.18f)
            primary.lineTo(w * 0.78f, h * 0.80f)
            primary.lineTo(w * 0.50f, h * 0.66f)
            primary.lineTo(w * 0.22f, h * 0.80f)
            primary.close()
        }

        ObsidianSymbol.CLOSE -> {
            primary.moveTo(w * 0.28f, h * 0.28f)
            primary.lineTo(w * 0.72f, h * 0.72f)
            primary.moveTo(w * 0.72f, h * 0.28f)
            primary.lineTo(w * 0.28f, h * 0.72f)
        }

        ObsidianSymbol.TWO_WHEELER -> {
            primary.moveTo(w * 0.26f, h * 0.64f)
            primary.lineTo(w * 0.44f, h * 0.40f)
            primary.lineTo(w * 0.64f, h * 0.40f)
            primary.lineTo(w * 0.74f, h * 0.64f)
        }

        ObsidianSymbol.SEND -> {
            primary.moveTo(w * 0.20f, h * 0.24f)
            primary.lineTo(w * 0.82f, h * 0.50f)
            primary.lineTo(w * 0.20f, h * 0.76f)
            primary.lineTo(w * 0.32f, h * 0.50f)
            primary.close()
        }

        ObsidianSymbol.FLASHLIGHT_ON -> {
            primary.moveTo(w * 0.34f, h * 0.20f)
            primary.lineTo(w * 0.66f, h * 0.20f)
            primary.lineTo(w * 0.58f, h * 0.42f)
            primary.lineTo(w * 0.58f, h * 0.80f)
            primary.lineTo(w * 0.42f, h * 0.80f)
            primary.lineTo(w * 0.42f, h * 0.42f)
            primary.close()
        }

        ObsidianSymbol.BOLT -> {
            primary.moveTo(w * 0.56f, h * 0.14f)
            primary.lineTo(w * 0.26f, h * 0.54f)
            primary.lineTo(w * 0.48f, h * 0.54f)
            primary.lineTo(w * 0.42f, h * 0.86f)
            primary.lineTo(w * 0.74f, h * 0.46f)
            primary.lineTo(w * 0.52f, h * 0.46f)
            primary.close()
        }

        ObsidianSymbol.VERIFIED_USER -> {
            primary.moveTo(w * 0.50f, h * 0.16f)
            primary.lineTo(w * 0.80f, h * 0.28f)
            primary.lineTo(w * 0.80f, h * 0.54f)
            primary.cubicTo(w * 0.80f, h * 0.72f, w * 0.66f, h * 0.82f, w * 0.50f, h * 0.86f)
            primary.cubicTo(w * 0.34f, h * 0.82f, w * 0.20f, h * 0.72f, w * 0.20f, h * 0.54f)
            primary.lineTo(w * 0.20f, h * 0.28f)
            primary.close()

            secondary.moveTo(w * 0.36f, h * 0.52f)
            secondary.lineTo(w * 0.46f, h * 0.62f)
            secondary.lineTo(w * 0.64f, h * 0.42f)
        }

        ObsidianSymbol.CHECK -> {
            primary.moveTo(w * 0.24f, h * 0.52f)
            primary.lineTo(w * 0.42f, h * 0.70f)
            primary.lineTo(w * 0.76f, h * 0.32f)
        }

        ObsidianSymbol.LAYERS -> {
            primary.moveTo(w * 0.50f, h * 0.20f)
            primary.lineTo(w * 0.82f, h * 0.38f)
            primary.lineTo(w * 0.50f, h * 0.56f)
            primary.lineTo(w * 0.18f, h * 0.38f)
            primary.close()

            secondary.moveTo(w * 0.20f, h * 0.56f)
            secondary.lineTo(w * 0.50f, h * 0.74f)
            secondary.lineTo(w * 0.80f, h * 0.56f)
        }

        ObsidianSymbol.CALL -> {
            val sx = w / 24f
            val sy = h / 24f
            primary.moveTo(6.62f * sx, 10.79f * sy)
            primary.cubicTo(8.06f * sx, 13.62f * sy, 10.38f * sx, 15.93f * sy, 13.21f * sx, 17.38f * sy)
            primary.lineTo(15.41f * sx, 15.18f * sy)
            primary.cubicTo(15.68f * sx, 14.91f * sy, 16.08f * sx, 14.82f * sy, 16.43f * sx, 14.94f * sy)
            primary.cubicTo(17.55f * sx, 15.31f * sy, 18.76f * sx, 15.51f * sy, 20.00f * sx, 15.51f * sy)
            primary.cubicTo(20.55f * sx, 15.51f * sy, 21.00f * sx, 15.96f * sy, 21.00f * sx, 16.51f * sy)
            primary.lineTo(21.00f * sx, 20.00f * sy)
            primary.cubicTo(21.00f * sx, 20.55f * sy, 20.55f * sx, 21.00f * sy, 20.00f * sx, 21.00f * sy)
            primary.cubicTo(10.61f * sx, 21.00f * sy, 3.00f * sx, 13.39f * sy, 3.00f * sx, 4.00f * sy)
            primary.cubicTo(3.00f * sx, 3.45f * sy, 3.45f * sx, 3.00f * sy, 4.00f * sx, 3.00f * sy)
            primary.lineTo(7.50f * sx, 3.00f * sy)
            primary.cubicTo(8.05f * sx, 3.00f * sy, 8.50f * sx, 3.45f * sy, 8.50f * sx, 4.00f * sy)
            primary.cubicTo(8.50f * sx, 5.25f * sy, 8.70f * sx, 6.45f * sy, 9.07f * sx, 7.57f * sy)
            primary.cubicTo(9.18f * sx, 7.92f * sy, 9.10f * sx, 8.31f * sy, 8.82f * sx, 8.59f * sy)
            primary.lineTo(6.62f * sx, 10.79f * sy)
            primary.close()
        }

        ObsidianSymbol.CALL_END -> {
            val sx = w / 24f
            val sy = h / 24f
            primary.moveTo(12.00f * sx, 9.00f * sy)
            primary.cubicTo(10.40f * sx, 9.00f * sy, 8.85f * sx, 9.25f * sy, 7.40f * sx, 9.72f * sy)
            primary.lineTo(7.40f * sx, 12.82f * sy)
            primary.cubicTo(7.40f * sx, 13.21f * sy, 7.17f * sx, 13.56f * sy, 6.84f * sx, 13.72f * sy)
            primary.cubicTo(5.86f * sx, 14.21f * sy, 4.97f * sx, 14.84f * sy, 4.18f * sx, 15.57f * sy)
            primary.cubicTo(4.00f * sx, 15.75f * sy, 3.75f * sx, 15.85f * sy, 3.48f * sx, 15.85f * sy)
            primary.cubicTo(3.20f * sx, 15.85f * sy, 2.95f * sx, 15.74f * sy, 2.77f * sx, 15.56f * sy)
            primary.lineTo(0.80f * sx, 13.58f * sy)
            primary.cubicTo(0.62f * sx, 13.41f * sy, 0.51f * sx, 13.16f * sy, 0.51f * sx, 12.88f * sy)
            primary.cubicTo(0.51f * sx, 12.60f * sy, 0.62f * sx, 12.35f * sy, 0.80f * sx, 12.17f * sy)
            primary.cubicTo(3.76f * sx, 9.35f * sy, 7.68f * sx, 7.60f * sy, 12.00f * sx, 7.60f * sy)
            primary.cubicTo(16.32f * sx, 7.60f * sy, 20.24f * sx, 9.35f * sy, 23.20f * sx, 12.17f * sy)
            primary.cubicTo(23.38f * sx, 12.35f * sy, 23.49f * sx, 12.60f * sy, 23.49f * sx, 12.88f * sy)
            primary.cubicTo(23.49f * sx, 13.16f * sy, 23.38f * sx, 13.41f * sy, 23.20f * sx, 13.59f * sy)
            primary.lineTo(21.23f * sx, 15.57f * sy)
            primary.cubicTo(21.05f * sx, 15.75f * sy, 20.80f * sx, 15.86f * sy, 20.52f * sx, 15.86f * sy)
            primary.cubicTo(20.25f * sx, 15.86f * sy, 20.00f * sx, 15.75f * sy, 19.82f * sx, 15.58f * sy)
            primary.cubicTo(19.03f * sx, 14.84f * sy, 18.13f * sx, 14.22f * sy, 17.15f * sx, 13.73f * sy)
            primary.cubicTo(16.82f * sx, 13.57f * sy, 16.59f * sx, 13.23f * sy, 16.59f * sx, 12.83f * sy)
            primary.lineTo(16.59f * sx, 9.73f * sy)
            primary.cubicTo(15.15f * sx, 9.25f * sy, 13.60f * sx, 9.00f * sy, 12.00f * sx, 9.00f * sy)
            primary.close()
        }

        ObsidianSymbol.VOLUME_UP -> {
            val sx = w / 24f
            val sy = h / 24f
            primary.moveTo(3.0f * sx, 9.0f * sy)
            primary.lineTo(7.0f * sx, 9.0f * sy)
            primary.lineTo(12.0f * sx, 4.0f * sy)
            primary.lineTo(12.0f * sx, 20.0f * sy)
            primary.lineTo(7.0f * sx, 15.0f * sy)
            primary.lineTo(3.0f * sx, 15.0f * sy)
            primary.close()
        }

        ObsidianSymbol.VOLUME_OFF -> {
            val sx = w / 24f
            val sy = h / 24f
            // Sol-alt hoparlör gövdesi (diyagonal kesim çizgisi y = x boyunca kesilmiş)
            primary.moveTo(3.0f * sx, 9.0f * sy)
            primary.lineTo(8.2f * sx, 9.0f * sy)
            primary.lineTo(12.0f * sx, 12.8f * sy)
            primary.lineTo(12.0f * sx, 20.0f * sy)
            primary.lineTo(7.0f * sx, 15.0f * sy)
            primary.lineTo(3.0f * sx, 15.0f * sy)
            primary.close()

            // Sağ-üst hoparlör konisi ucu (diyagonal çizginin üstünde net siyah boşlukla ayrılmış)
            secondary.moveTo(9.8f * sx, 6.2f * sy)
            secondary.lineTo(12.0f * sx, 4.0f * sy)
            secondary.lineTo(12.0f * sx, 8.4f * sy)
            secondary.close()
        }

        ObsidianSymbol.NOTIFICATIONS_OFF -> {
            val sx = w / 24f
            val sy = h / 24f
            // Bağlı çan gövdesi (üst kubbe + yan duvarlar + alt etek)
            primary.moveTo(6.0f * sx, 16.5f * sy)
            primary.lineTo(6.0f * sx, 10.5f * sy)
            primary.cubicTo(6.0f * sx, 7.0f * sy, 8.6f * sx, 4.5f * sy, 12.0f * sx, 4.5f * sy)
            primary.cubicTo(15.4f * sx, 4.5f * sy, 18.0f * sx, 7.0f * sy, 18.0f * sx, 10.5f * sy)
            primary.lineTo(18.0f * sx, 16.5f * sy)
            primary.moveTo(4.5f * sx, 16.5f * sy)
            primary.lineTo(19.5f * sx, 16.5f * sy)
        }

        else -> Unit
    }
}

private fun DrawScope.drawCachedSymbol(
    symbol: ObsidianSymbol,
    tint: Color,
    w: Float,
    h: Float,
    strokePx: Float,
    stroke: Stroke,
    primary: Path,
    secondary: Path
) {
    when (symbol) {
        ObsidianSymbol.TERMINAL,
        ObsidianSymbol.TRANSITION_PUSH,
        ObsidianSymbol.TURN_RIGHT,
        ObsidianSymbol.ARROW_DOWNWARD,
        ObsidianSymbol.FULLSCREEN,
        ObsidianSymbol.BLUETOOTH_AUDIO,
        ObsidianSymbol.FAVORITE,
        ObsidianSymbol.CLOSE,
        ObsidianSymbol.CHECK -> {
            drawPath(path = primary, color = tint, style = stroke)
        }

        ObsidianSymbol.PLAY,
        ObsidianSymbol.NAVIGATION,
        ObsidianSymbol.SEND,
        ObsidianSymbol.FLASHLIGHT_ON,
        ObsidianSymbol.BOLT,
        ObsidianSymbol.CALL,
        ObsidianSymbol.CALL_END -> {
            drawPath(path = primary, color = tint)
        }

        ObsidianSymbol.VERIFIED_USER -> {
            drawPath(path = primary, color = tint, style = stroke)
            drawPath(path = secondary, color = tint, style = stroke)
        }

        ObsidianSymbol.LAYERS -> {
            drawPath(path = primary, color = tint, style = stroke)
            drawPath(path = secondary, color = tint, style = stroke)
        }

        ObsidianSymbol.LYRICS -> {
            drawPath(path = primary, color = tint, style = stroke)
            drawCircle(color = tint, radius = w * 0.11f, center = Offset(w * 0.30f, h * 0.68f))
            drawCircle(color = tint, radius = w * 0.11f, center = Offset(w * 0.66f, h * 0.60f))
        }

        ObsidianSymbol.SKIP_PREVIOUS -> {
            drawPath(path = primary, color = tint)
            drawLine(
                color = tint,
                start = Offset(w * 0.28f, h * 0.26f),
                end = Offset(w * 0.28f, h * 0.74f),
                strokeWidth = strokePx * 1.1f,
                cap = StrokeCap.Round
            )
        }

        ObsidianSymbol.SKIP_NEXT -> {
            drawPath(path = primary, color = tint)
            drawLine(
                color = tint,
                start = Offset(w * 0.72f, h * 0.26f),
                end = Offset(w * 0.72f, h * 0.74f),
                strokeWidth = strokePx * 1.1f,
                cap = StrokeCap.Round
            )
        }

        ObsidianSymbol.PAUSE -> {
            val barW = w * 0.15f
            val barH = h * 0.52f
            val topY = (h - barH) * 0.5f
            val r = CornerRadius(barW * 0.5f, barW * 0.5f)
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.28f, topY),
                size = Size(barW, barH),
                cornerRadius = r
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.57f, topY),
                size = Size(barW, barH),
                cornerRadius = r
            )
        }

        ObsidianSymbol.TUNE -> {
            drawLine(tint, Offset(w * 0.20f, h * 0.32f), Offset(w * 0.80f, h * 0.32f), strokePx, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.20f, h * 0.68f), Offset(w * 0.80f, h * 0.68f), strokePx, StrokeCap.Round)
            drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.62f, h * 0.32f))
            drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.38f, h * 0.68f))
        }

        ObsidianSymbol.PERSON -> {
            drawCircle(tint, radius = w * 0.17f, center = Offset(w * 0.50f, h * 0.34f))
            drawArc(
                color = tint,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.22f, h * 0.56f),
                size = Size(w * 0.56f, h * 0.36f),
                style = stroke
            )
        }

        ObsidianSymbol.TIMER -> {
            drawCircle(tint, radius = w * 0.32f, center = Offset(w * 0.50f, h * 0.54f), style = stroke)
            drawLine(tint, Offset(w * 0.40f, h * 0.16f), Offset(w * 0.60f, h * 0.16f), strokePx, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.50f, h * 0.54f), Offset(w * 0.62f, h * 0.42f), strokePx, StrokeCap.Round)
        }

        ObsidianSymbol.TWO_WHEELER -> {
            drawPath(path = primary, color = tint, style = stroke)
            drawCircle(tint, radius = w * 0.13f, center = Offset(w * 0.26f, h * 0.66f), style = stroke)
            drawCircle(tint, radius = w * 0.13f, center = Offset(w * 0.74f, h * 0.66f), style = stroke)
        }

        ObsidianSymbol.MIC_OFF -> {
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.38f, h * 0.20f),
                size = Size(w * 0.24f, h * 0.38f),
                cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
                style = stroke
            )
            drawArc(
                color = tint,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.26f, h * 0.34f),
                size = Size(w * 0.48f, h * 0.38f),
                style = stroke
            )
            drawLine(tint, Offset(w * 0.22f, h * 0.22f), Offset(w * 0.78f, h * 0.78f), strokePx, StrokeCap.Round)
        }

        ObsidianSymbol.WIDGETS -> {
            val s = w * 0.26f
            val r = CornerRadius(w * 0.06f, w * 0.06f)
            drawRoundRect(tint, Offset(w * 0.20f, h * 0.20f), Size(s, s), r, style = stroke)
            drawRoundRect(tint, Offset(w * 0.54f, h * 0.20f), Size(s, s), r, style = stroke)
            drawRoundRect(tint, Offset(w * 0.20f, h * 0.54f), Size(s, s), r, style = stroke)
            drawRoundRect(tint, Offset(w * 0.54f, h * 0.54f), Size(s, s), r)
        }

        ObsidianSymbol.DRAG_INDICATOR -> {
            val r = w * 0.065f
            for (row in 0..2) {
                val cy = h * (0.28f + row * 0.22f)
                drawCircle(tint, radius = r, center = Offset(w * 0.36f, cy))
                drawCircle(tint, radius = r, center = Offset(w * 0.64f, cy))
            }
        }

        ObsidianSymbol.CONTENT_COPY -> {
            val sx = w / 24f
            val sy = h / 24f
            val r = CornerRadius(2.0f * sx, 2.0f * sy)
            // Sağ-üst yuvarlatılmış dikdörtgen ön sayfa + sol-alt L arka sayfa
            drawRoundRect(
                color = tint,
                topLeft = Offset(8.0f * sx, 2.5f * sy),
                size = Size(11.5f * sx, 14.0f * sy),
                cornerRadius = r,
                style = stroke
            )
            drawPath(path = primary, color = tint, style = stroke)
        }

        ObsidianSymbol.ADD_CIRCLE -> {
            drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
            drawLine(tint, Offset(w * 0.50f, h * 0.34f), Offset(w * 0.50f, h * 0.66f), strokePx, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.34f, h * 0.50f), Offset(w * 0.66f, h * 0.50f), strokePx, StrokeCap.Round)
        }

        ObsidianSymbol.POWER_SETTINGS_NEW -> {
            drawArc(
                color = tint,
                startAngle = -55f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = Offset(w * 0.22f, h * 0.24f),
                size = Size(w * 0.56f, h * 0.56f),
                style = stroke
            )
            drawLine(tint, Offset(w * 0.50f, h * 0.16f), Offset(w * 0.50f, h * 0.48f), strokePx, StrokeCap.Round)
        }

        ObsidianSymbol.DOCUMENT_SCANNER -> {
            val r = CornerRadius(w * 0.08f, w * 0.08f)
            drawRoundRect(tint, Offset(w * 0.22f, h * 0.22f), Size(w * 0.56f, h * 0.56f), r, style = stroke)
            drawLine(tint, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.86f, h * 0.50f), strokePx, StrokeCap.Round)
        }

        ObsidianSymbol.SHARE -> {
            val p1 = Offset(w * 0.28f, h * 0.50f)
            val p2 = Offset(w * 0.70f, h * 0.26f)
            val p3 = Offset(w * 0.70f, h * 0.74f)
            drawLine(tint, p1, p2, strokePx, StrokeCap.Round)
            drawLine(tint, p1, p3, strokePx, StrokeCap.Round)
            drawCircle(tint, radius = w * 0.10f, center = p1)
            drawCircle(tint, radius = w * 0.10f, center = p2)
            drawCircle(tint, radius = w * 0.10f, center = p3)
        }

        ObsidianSymbol.DELETE -> {
            drawLine(tint, Offset(w * 0.24f, h * 0.28f), Offset(w * 0.76f, h * 0.28f), strokePx, StrokeCap.Round)
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.30f, h * 0.28f),
                size = Size(w * 0.40f, h * 0.52f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                style = stroke
            )
        }

        ObsidianSymbol.REPLAY -> {
            drawArc(
                color = tint,
                startAngle = -60f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = Offset(w * 0.22f, h * 0.22f),
                size = Size(w * 0.56f, h * 0.56f),
                style = stroke
            )
            drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.62f, h * 0.24f))
        }

        ObsidianSymbol.VIDEOCAM -> {
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.16f, h * 0.28f),
                size = Size(w * 0.48f, h * 0.44f),
                cornerRadius = CornerRadius(w * 0.08f, w * 0.08f)
            )
            drawLine(tint, Offset(w * 0.64f, h * 0.44f), Offset(w * 0.84f, h * 0.32f), strokePx * 1.2f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.64f, h * 0.56f), Offset(w * 0.84f, h * 0.68f), strokePx * 1.2f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.84f, h * 0.32f), Offset(w * 0.84f, h * 0.68f), strokePx * 1.2f, StrokeCap.Round)
        }

        ObsidianSymbol.HEADPHONES -> {
            drawArc(
                color = tint,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.20f, h * 0.20f),
                size = Size(w * 0.60f, h * 0.56f),
                style = stroke
            )
            val earW = w * 0.15f
            val earH = h * 0.28f
            val r = CornerRadius(earW * 0.5f, earW * 0.5f)
            drawRoundRect(tint, Offset(w * 0.18f, h * 0.48f), Size(earW, earH), r)
            drawRoundRect(tint, Offset(w * 0.67f, h * 0.48f), Size(earW, earH), r)
        }

        ObsidianSymbol.BATTERY_FULL -> {
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.18f, h * 0.30f),
                size = Size(w * 0.56f, h * 0.40f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f)
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.74f, h * 0.40f),
                size = Size(w * 0.08f, h * 0.20f),
                cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
            )
        }

        ObsidianSymbol.NOTIFICATIONS_OFF -> {
            val sx = w / 24f
            val sy = h / 24f
            drawPath(path = primary, color = tint, style = stroke)
            drawArc(
                color = tint,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(10.0f * sx, 16.5f * sy),
                size = Size(4.0f * sx, 3.6f * sy),
                style = stroke
            )
            drawLine(
                color = tint,
                start = Offset(4.0f * sx, 4.0f * sy),
                end = Offset(20.0f * sx, 20.0f * sy),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        ObsidianSymbol.CONTACTLESS -> {
            for (i in 1..3) {
                val span = w * (0.22f * i)
                val offset = (w - span) * 0.5f
                drawArc(
                    color = tint,
                    startAngle = -45f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(offset - w * 0.10f, offset),
                    size = Size(span, span),
                    style = stroke
                )
            }
        }

        ObsidianSymbol.VIEW_CAROUSEL -> {
            val r = CornerRadius(w * 0.06f, w * 0.06f)
            drawRoundRect(tint, Offset(w * 0.32f, h * 0.22f), Size(w * 0.36f, h * 0.56f), r, style = stroke)
            drawLine(tint, Offset(w * 0.18f, h * 0.30f), Offset(w * 0.18f, h * 0.70f), strokePx, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.82f, h * 0.30f), Offset(w * 0.82f, h * 0.70f), strokePx, StrokeCap.Round)
        }

        ObsidianSymbol.NOTIFICATION_IMPORTANT -> {
            drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
            drawLine(tint, Offset(w * 0.50f, h * 0.30f), Offset(w * 0.50f, h * 0.52f), strokePx, StrokeCap.Round)
            drawCircle(tint, radius = strokePx * 0.6f, center = Offset(w * 0.50f, h * 0.66f))
        }

        ObsidianSymbol.SPEED -> {
            drawArc(
                color = tint,
                startAngle = 150f,
                sweepAngle = 240f,
                useCenter = false,
                topLeft = Offset(w * 0.18f, h * 0.22f),
                size = Size(w * 0.64f, h * 0.64f),
                style = stroke
            )
            drawLine(tint, Offset(w * 0.50f, h * 0.54f), Offset(w * 0.68f, h * 0.36f), strokePx, StrokeCap.Round)
        }

        ObsidianSymbol.VOLUME_UP -> {
            drawPath(path = primary, color = tint)
            drawArc(
                color = tint,
                startAngle = -45f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(w * 0.28f, h * 0.31f),
                size = Size(w * 0.38f, h * 0.38f),
                style = stroke
            )
            drawArc(
                color = tint,
                startAngle = -50f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(w * 0.14f, h * 0.17f),
                size = Size(w * 0.66f, h * 0.66f),
                style = stroke
            )
        }

        ObsidianSymbol.VOLUME_OFF -> {
            val sx = w / 24f
            val sy = h / 24f
            drawPath(path = primary, color = tint)
            drawPath(path = secondary, color = tint)
            // Üst-sağ kesilmemiş ses dalgası yayları (diyagonal çizgiyle çakışmadan ayrık durur)
            drawArc(
                color = tint,
                startAngle = -48f,
                sweepAngle = 40f,
                useCenter = false,
                topLeft = Offset(w * 0.28f, h * 0.31f),
                size = Size(w * 0.38f, h * 0.38f),
                style = stroke
            )
            drawArc(
                color = tint,
                startAngle = -50f,
                sweepAngle = 62f,
                useCenter = false,
                topLeft = Offset(w * 0.14f, h * 0.17f),
                size = Size(w * 0.66f, h * 0.66f),
                style = stroke
            )
            // Diyagonal sessize alma çizgisi
            drawLine(
                color = tint,
                start = Offset(3.5f * sx, 3.5f * sy),
                end = Offset(20.5f * sx, 20.5f * sy),
                strokeWidth = strokePx * 0.95f,
                cap = StrokeCap.Round
            )
        }

        ObsidianSymbol.VIBRATION -> {
            val sx = w / 24f
            val sy = h / 24f
            val vibStrokePx = (strokePx * 0.82f).coerceAtLeast(1.3f)
            val phoneStroke = Stroke(
                width = vibStrokePx,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
            // Merkez dikey akıllı telefon gövdesi
            drawRoundRect(
                color = tint,
                topLeft = Offset(7.5f * sx, 4.2f * sy),
                size = Size(9.0f * sx, 15.6f * sy),
                cornerRadius = CornerRadius(2.0f * sx, 2.0f * sy),
                style = phoneStroke
            )
            // Sol iç ve dış titreşim dalga çizgileri
            drawLine(
                color = tint,
                start = Offset(4.1f * sx, 7.2f * sy),
                end = Offset(4.1f * sx, 16.8f * sy),
                strokeWidth = vibStrokePx,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(1.0f * sx, 9.6f * sy),
                end = Offset(1.0f * sx, 14.4f * sy),
                strokeWidth = vibStrokePx,
                cap = StrokeCap.Round
            )
            // Sağ iç ve dış titreşim dalga çizgileri
            drawLine(
                color = tint,
                start = Offset(19.9f * sx, 7.2f * sy),
                end = Offset(19.9f * sx, 16.8f * sy),
                strokeWidth = vibStrokePx,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(23.0f * sx, 9.6f * sy),
                end = Offset(23.0f * sx, 14.4f * sy),
                strokeWidth = vibStrokePx,
                cap = StrokeCap.Round
            )
        }

        ObsidianSymbol.SWAP_HORIZ -> {
            val sx = w / 24f
            val sy = h / 24f
            val arrowStrokePx = (strokePx * 0.90f).coerceAtLeast(1.4f)
            // Top right-pointing arrow
            drawLine(
                color = tint,
                start = Offset(5f * sx, 8.5f * sy),
                end = Offset(19f * sx, 8.5f * sy),
                strokeWidth = arrowStrokePx,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(15.2f * sx, 4.8f * sy),
                end = Offset(19f * sx, 8.5f * sy),
                strokeWidth = arrowStrokePx,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(15.2f * sx, 12.2f * sy),
                end = Offset(19f * sx, 8.5f * sy),
                strokeWidth = arrowStrokePx,
                cap = StrokeCap.Round
            )
            // Bottom left-pointing arrow
            drawLine(
                color = tint,
                start = Offset(19f * sx, 15.5f * sy),
                end = Offset(5f * sx, 15.5f * sy),
                strokeWidth = arrowStrokePx,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(8.8f * sx, 11.8f * sy),
                end = Offset(5f * sx, 15.5f * sy),
                strokeWidth = arrowStrokePx,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(8.8f * sx, 19.2f * sy),
                end = Offset(5f * sx, 15.5f * sy),
                strokeWidth = arrowStrokePx,
                cap = StrokeCap.Round
            )
        }
    }
}
