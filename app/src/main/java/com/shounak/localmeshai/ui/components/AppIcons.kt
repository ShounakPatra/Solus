package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Unified modern geometric line-icon registry for Solus.
 * Every icon uses the same 24x24 grid, 1.85f rounded-cap stroke language so all buttons
 * share one modern style and identical actions never render separate icons across screens.
 */
object AppIcons {

    private val strokeBrush = SolidColor(Color.Black)

    private inline fun lineIcon(
        name: String,
        autoMirror: Boolean = false,
        crossinline block: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror
    ).apply(block).build()

    private inline fun ImageVector.Builder.stroke(
        width: Float = 1.85f,
        crossinline builder: PathBuilder.() -> Unit
    ) {
        path(
            fill = null,
            fillAlpha = 1f,
            stroke = strokeBrush,
            strokeAlpha = 1f,
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            strokeLineMiter = 4f,
            pathFillType = PathFillType.NonZero
        ) {
            builder()
        }
    }

    private fun PathBuilder.circlePath(cx: Float, cy: Float, r: Float) {
        moveTo(cx + r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + r, cy)
        close()
    }

    private fun PathBuilder.roundedRectPath(l: Float, t: Float, r: Float, b: Float, rad: Float) {
        val k = rad.coerceAtMost(minOf(r - l, b - t) / 2f)
        moveTo(l + k, t)
        lineTo(r - k, t)
        arcTo(k, k, 0f, false, true, r, t + k)
        lineTo(r, b - k)
        arcTo(k, k, 0f, false, true, r - k, b)
        lineTo(l + k, b)
        arcTo(k, k, 0f, false, true, l, b - k)
        lineTo(l, t + k)
        arcTo(k, k, 0f, false, true, l + k, t)
        close()
    }

    private fun PathBuilder.dot(x: Float, y: Float) {
        moveTo(x, y)
        verticalLineToRelative(0.01f)
    }

    val Accessibility: ImageVector by lazy {
        lineIcon("Accessibility") {
            stroke {
                circlePath(12f, 5.2f, 1.7f)
                moveTo(5f, 9.5f); lineTo(19f, 9.5f)
                moveTo(12f, 9.5f); lineTo(12f, 14.2f)
                moveTo(12f, 14.2f); lineTo(8.5f, 20f)
                moveTo(12f, 14.2f); lineTo(15.5f, 20f)
            }
        }
    }

    val AccountTree: ImageVector by lazy {
        lineIcon("AccountTree") {
            stroke {
                roundedRectPath(3.5f, 4f, 8.5f, 9f, 1.5f)
                roundedRectPath(15.5f, 4f, 20.5f, 9f, 1.5f)
                roundedRectPath(15.5f, 15f, 20.5f, 20f, 1.5f)
                moveTo(8.5f, 6.5f); lineTo(15.5f, 6.5f)
                moveTo(12f, 6.5f); lineTo(12f, 17.5f); lineTo(15.5f, 17.5f)
            }
        }
    }

    val Add: ImageVector by lazy {
        lineIcon("Add") {
            stroke {
                moveTo(12f, 5f); lineTo(12f, 19f)
                moveTo(5f, 12f); lineTo(19f, 12f)
            }
        }
    }

    val AddComment: ImageVector by lazy {
        lineIcon("AddComment") {
            stroke {
                moveTo(4f, 6f)
                arcTo(2f, 2f, 0f, false, true, 6f, 4f)
                lineTo(18f, 4f)
                arcTo(2f, 2f, 0f, false, true, 20f, 6f)
                lineTo(20f, 14.5f)
                arcTo(2f, 2f, 0f, false, true, 18f, 16.5f)
                lineTo(8.5f, 16.5f)
                lineTo(4.5f, 20f)
                lineTo(4.5f, 16.5f)
                lineTo(4f, 16.5f)
                close()
                moveTo(12f, 7.8f); lineTo(12f, 12.8f)
                moveTo(9.5f, 10.3f); lineTo(14.5f, 10.3f)
            }
        }
    }

    val ArrowBack: ImageVector by lazy {
        lineIcon("ArrowBack", autoMirror = true) {
            stroke {
                moveTo(19f, 12f); lineTo(5f, 12f)
                moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f)
            }
        }
    }

    val Article: ImageVector by lazy {
        lineIcon("Article", autoMirror = true) {
            stroke {
                roundedRectPath(4.5f, 3.5f, 19.5f, 20.5f, 2.2f)
                moveTo(8f, 8.5f); lineTo(16f, 8.5f)
                moveTo(8f, 12f); lineTo(16f, 12f)
                moveTo(8f, 15.5f); lineTo(13f, 15.5f)
            }
        }
    }

    val Audiotrack: ImageVector by lazy {
        lineIcon("Audiotrack") {
            stroke {
                circlePath(8f, 17.5f, 2.5f)
                moveTo(10.5f, 17.5f); lineTo(10.5f, 5.5f); lineTo(18f, 4f); lineTo(18f, 8.5f); lineTo(10.5f, 10f)
            }
        }
    }

    val AutoAwesome: ImageVector by lazy {
        lineIcon("AutoAwesome") {
            stroke {
                moveTo(11f, 3.5f)
                quadTo(11f, 11.5f, 19f, 11.5f)
                quadTo(11f, 11.5f, 11f, 19.5f)
                quadTo(11f, 11.5f, 3f, 11.5f)
                quadTo(11f, 11.5f, 11f, 3.5f)
                close()
                moveTo(18.5f, 16f); lineTo(18.5f, 20f)
                moveTo(16.5f, 18f); lineTo(20.5f, 18f)
            }
        }
    }

    val AutoMode: ImageVector by lazy {
        lineIcon("AutoMode") {
            stroke {
                moveTo(19f, 8.5f)
                arcTo(7.5f, 7.5f, 0f, false, false, 6.2f, 7.5f)
                moveTo(5f, 15.5f)
                arcTo(7.5f, 7.5f, 0f, false, false, 17.8f, 16.5f)
                moveTo(19.5f, 4.8f); lineTo(19.5f, 8.8f); lineTo(15.5f, 8.8f)
                moveTo(4.5f, 19.2f); lineTo(4.5f, 15.2f); lineTo(8.5f, 15.2f)
                moveTo(12f, 9f); lineTo(12f, 15f)
                moveTo(9f, 12f); lineTo(15f, 12f)
            }
        }
    }

    val Bolt: ImageVector by lazy {
        lineIcon("Bolt") {
            stroke {
                moveTo(13.2f, 3f); lineTo(5.5f, 13.5f); lineTo(11.8f, 13.5f); lineTo(10.8f, 21f)
                lineTo(18.5f, 10.5f); lineTo(12.2f, 10.5f); close()
            }
        }
    }

    val BrokenImage: ImageVector by lazy {
        lineIcon("BrokenImage") {
            stroke {
                roundedRectPath(4f, 4f, 20f, 20f, 2.5f)
                moveTo(4f, 14f); lineTo(9f, 11f); lineTo(13f, 14.5f); lineTo(16.5f, 11.5f); lineTo(20f, 14f)
            }
        }
    }

    val Bug: ImageVector by lazy {
        lineIcon("Bug") {
            stroke {
                moveTo(8f, 9.5f)
                arcTo(4f, 3.5f, 0f, false, true, 16f, 9.5f)
                lineTo(16f, 15f)
                arcTo(4f, 4.5f, 0f, false, true, 8f, 15f)
                close()
                moveTo(8f, 10.5f); lineTo(16f, 10.5f)
                moveTo(9.5f, 5f); lineTo(10.8f, 6.8f)
                moveTo(14.5f, 5f); lineTo(13.2f, 6.8f)
                moveTo(4.5f, 12.5f); lineTo(8f, 12.5f)
                moveTo(16f, 12.5f); lineTo(19.5f, 12.5f)
                moveTo(5.5f, 8.5f); lineTo(8f, 10f)
                moveTo(18.5f, 8.5f); lineTo(16f, 10f)
                moveTo(5.5f, 17.5f); lineTo(8f, 15.8f)
                moveTo(18.5f, 17.5f); lineTo(16f, 15.8f)
            }
        }
    }

    val Camera: ImageVector by lazy {
        lineIcon("Camera") {
            stroke {
                moveTo(4f, 8.5f)
                arcTo(2f, 2f, 0f, false, true, 6f, 6.5f)
                lineTo(8.2f, 6.5f); lineTo(9.6f, 4.5f); lineTo(14.4f, 4.5f); lineTo(15.8f, 6.5f)
                lineTo(18f, 6.5f)
                arcTo(2f, 2f, 0f, false, true, 20f, 8.5f)
                lineTo(20f, 17.5f)
                arcTo(2f, 2f, 0f, false, true, 18f, 19.5f)
                lineTo(6f, 19.5f)
                arcTo(2f, 2f, 0f, false, true, 4f, 17.5f)
                close()
                circlePath(12f, 13f, 3.3f)
            }
        }
    }

    val Chat: ImageVector by lazy {
        lineIcon("Chat", autoMirror = true) {
            stroke {
                moveTo(4f, 6f)
                arcTo(2f, 2f, 0f, false, true, 6f, 4f)
                lineTo(18f, 4f)
                arcTo(2f, 2f, 0f, false, true, 20f, 6f)
                lineTo(20f, 14.5f)
                arcTo(2f, 2f, 0f, false, true, 18f, 16.5f)
                lineTo(9f, 16.5f); lineTo(4.5f, 20f); lineTo(4.5f, 16.5f); lineTo(4f, 16.5f); close()
                moveTo(8f, 9f); lineTo(16f, 9f)
                moveTo(8f, 12.2f); lineTo(13.5f, 12.2f)
            }
        }
    }

    val Check: ImageVector by lazy {
        lineIcon("Check") {
            stroke {
                moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7.5f)
            }
        }
    }

    val CheckCircle: ImageVector by lazy {
        lineIcon("CheckCircle") {
            stroke {
                circlePath(12f, 12f, 8.8f)
                moveTo(8.4f, 12.3f); lineTo(10.8f, 14.7f); lineTo(15.8f, 9.6f)
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        lineIcon("ChevronRight", autoMirror = true) {
            stroke {
                moveTo(9.5f, 6.5f); lineTo(15f, 12f); lineTo(9.5f, 17.5f)
            }
        }
    }

    val ClearAll: ImageVector by lazy {
        lineIcon("ClearAll") {
            stroke {
                moveTo(4f, 7f); lineTo(16f, 7f)
                moveTo(4f, 12f); lineTo(13.5f, 12f)
                moveTo(4f, 17f); lineTo(10.5f, 17f)
                moveTo(15.2f, 14.5f); lineTo(19.8f, 19.1f)
                moveTo(19.8f, 14.5f); lineTo(15.2f, 19.1f)
            }
        }
    }

    val Close: ImageVector by lazy {
        lineIcon("Close") {
            stroke {
                moveTo(6.5f, 6.5f); lineTo(17.5f, 17.5f)
                moveTo(17.5f, 6.5f); lineTo(6.5f, 17.5f)
            }
        }
    }

    val CloudDownload: ImageVector by lazy {
        lineIcon("CloudDownload") {
            stroke {
                moveTo(7.2f, 16.5f)
                arcTo(3.8f, 3.8f, 0f, false, true, 6.8f, 9.1f)
                arcTo(5f, 5f, 0f, false, true, 16.5f, 8.2f)
                arcTo(3.5f, 3.5f, 0f, false, true, 17.5f, 16.5f)
                moveTo(12f, 11.5f); lineTo(12f, 19.5f)
                moveTo(9.2f, 16.8f); lineTo(12f, 19.6f); lineTo(14.8f, 16.8f)
            }
        }
    }

    val CloudOff: ImageVector by lazy {
        lineIcon("CloudOff") {
            stroke {
                moveTo(17.5f, 16.5f)
                arcTo(3.5f, 3.5f, 0f, false, false, 16.5f, 8.2f)
                arcTo(5f, 5f, 0f, false, false, 9.4f, 6.2f)
                moveTo(6.8f, 9.1f)
                arcTo(3.8f, 3.8f, 0f, false, false, 7.2f, 16.5f)
                lineTo(14.8f, 16.5f)
                moveTo(4f, 4f); lineTo(20f, 20f)
            }
        }
    }

    val CloudUpload: ImageVector by lazy {
        lineIcon("CloudUpload") {
            stroke {
                moveTo(7.2f, 16.5f)
                arcTo(3.8f, 3.8f, 0f, false, true, 6.8f, 9.1f)
                arcTo(5f, 5f, 0f, false, true, 16.5f, 8.2f)
                arcTo(3.5f, 3.5f, 0f, false, true, 17.5f, 16.5f)
                moveTo(12f, 19.5f); lineTo(12f, 11.5f)
                moveTo(9.2f, 14.2f); lineTo(12f, 11.4f); lineTo(14.8f, 14.2f)
            }
        }
    }

    val Code: ImageVector by lazy {
        lineIcon("Code") {
            stroke {
                moveTo(8.5f, 7.5f); lineTo(4f, 12f); lineTo(8.5f, 16.5f)
                moveTo(15.5f, 7.5f); lineTo(20f, 12f); lineTo(15.5f, 16.5f)
                moveTo(13.5f, 5.5f); lineTo(10.5f, 18.5f)
            }
        }
    }

    val Copy: ImageVector by lazy {
        lineIcon("Copy") {
            stroke {
                roundedRectPath(9f, 9f, 20f, 20f, 2f)
                moveTo(6.2f, 15f)
                lineTo(5.8f, 15f)
                arcTo(2f, 2f, 0f, false, true, 3.8f, 13f)
                lineTo(3.8f, 5.8f)
                arcTo(2f, 2f, 0f, false, true, 5.8f, 3.8f)
                lineTo(13f, 3.8f)
                arcTo(2f, 2f, 0f, false, true, 15f, 5.8f)
                lineTo(15f, 6.2f)
            }
        }
    }

    val Delete: ImageVector by lazy {
        lineIcon("Delete") {
            stroke {
                moveTo(4.5f, 6.8f); lineTo(19.5f, 6.8f)
                moveTo(9.5f, 6.8f); lineTo(9.8f, 4.3f); lineTo(14.2f, 4.3f); lineTo(14.5f, 6.8f)
                moveTo(6.5f, 6.8f); lineTo(7.4f, 18.2f)
                arcTo(1.8f, 1.8f, 0f, false, false, 9.2f, 19.8f)
                lineTo(14.8f, 19.8f)
                arcTo(1.8f, 1.8f, 0f, false, false, 16.6f, 18.2f)
                lineTo(17.5f, 6.8f)
                moveTo(10.3f, 10.6f); lineTo(10.5f, 16f)
                moveTo(13.7f, 10.6f); lineTo(13.5f, 16f)
            }
        }
    }

    val Download: ImageVector by lazy {
        lineIcon("Download") {
            stroke {
                moveTo(12f, 4f); lineTo(12f, 15f)
                moveTo(7.8f, 10.8f); lineTo(12f, 15f); lineTo(16.2f, 10.8f)
                moveTo(4.5f, 15.8f); lineTo(4.5f, 18f)
                arcTo(2f, 2f, 0f, false, false, 6.5f, 20f)
                lineTo(17.5f, 20f)
                arcTo(2f, 2f, 0f, false, false, 19.5f, 18f)
                lineTo(19.5f, 15.8f)
            }
        }
    }

    val Dropdown: ImageVector by lazy {
        lineIcon("Dropdown") {
            stroke {
                moveTo(7.5f, 9.8f); lineTo(12f, 14.3f); lineTo(16.5f, 9.8f)
            }
        }
    }

    val Edit: ImageVector by lazy {
        lineIcon("Edit") {
            stroke {
                moveTo(4.5f, 16.2f); lineTo(4.5f, 19.5f); lineTo(7.8f, 19.5f)
                lineTo(18.8f, 8.5f); lineTo(15.5f, 5.2f); close()
                moveTo(13.5f, 7.2f); lineTo(16.8f, 10.5f)
            }
        }
    }

    val Eject: ImageVector by lazy {
        lineIcon("Eject") {
            stroke {
                moveTo(12f, 6f); lineTo(18.5f, 14.2f); lineTo(5.5f, 14.2f); close()
                moveTo(5.5f, 18.2f); lineTo(18.5f, 18.2f)
            }
        }
    }

    val Email: ImageVector by lazy {
        lineIcon("Email") {
            stroke {
                roundedRectPath(3.5f, 5.5f, 20.5f, 18.5f, 2.2f)
                moveTo(4.2f, 6.5f); lineTo(12f, 12.8f); lineTo(19.8f, 6.5f)
            }
        }
    }

    val ErrorOutline: ImageVector by lazy {
        lineIcon("ErrorOutline") {
            stroke {
                circlePath(12f, 12f, 8.8f)
                moveTo(12f, 8f); lineTo(12f, 12.8f)
                dot(12f, 16f)
            }
        }
    }

    val ExpandLess: ImageVector by lazy {
        lineIcon("ExpandLess") {
            stroke {
                moveTo(6.5f, 14.5f); lineTo(12f, 9f); lineTo(17.5f, 14.5f)
            }
        }
    }

    val ExpandMore: ImageVector by lazy {
        lineIcon("ExpandMore") {
            stroke {
                moveTo(6.5f, 9.5f); lineTo(12f, 15f); lineTo(17.5f, 9.5f)
            }
        }
    }

    val File: ImageVector by lazy {
        lineIcon("File", autoMirror = true) {
            stroke {
                moveTo(6f, 3.8f); lineTo(14f, 3.8f); lineTo(18.5f, 8.3f); lineTo(18.5f, 18.2f)
                arcTo(2f, 2f, 0f, false, true, 16.5f, 20.2f)
                lineTo(6.5f, 20.2f)
                arcTo(2f, 2f, 0f, false, true, 4.5f, 18.2f)
                lineTo(4.5f, 5.8f)
                arcTo(1.8f, 1.8f, 0f, false, true, 6f, 3.8f)
                moveTo(13.8f, 3.8f); lineTo(13.8f, 8.5f); lineTo(18.5f, 8.5f)
                moveTo(8f, 13f); lineTo(15f, 13f)
                moveTo(8f, 16.2f); lineTo(12.5f, 16.2f)
            }
        }
    }

    val Filter: ImageVector by lazy {
        lineIcon("Filter") {
            stroke {
                moveTo(4f, 5.5f); lineTo(20f, 5.5f); lineTo(14f, 12.6f); lineTo(14f, 18.2f)
                lineTo(10f, 19.8f); lineTo(10f, 12.6f); close()
            }
        }
    }

    val Folder: ImageVector by lazy {
        lineIcon("Folder") {
            stroke {
                moveTo(3.8f, 6.8f)
                arcTo(1.8f, 1.8f, 0f, false, true, 5.6f, 5f)
                lineTo(9.4f, 5f); lineTo(11.3f, 7.2f); lineTo(18.4f, 7.2f)
                arcTo(1.8f, 1.8f, 0f, false, true, 20.2f, 9f)
                lineTo(20.2f, 17.4f)
                arcTo(1.8f, 1.8f, 0f, false, true, 18.4f, 19.2f)
                lineTo(5.6f, 19.2f)
                arcTo(1.8f, 1.8f, 0f, false, true, 3.8f, 17.4f)
                close()
            }
        }
    }

    val Fullscreen: ImageVector by lazy {
        lineIcon("Fullscreen") {
            stroke {
                moveTo(4.5f, 9f); lineTo(4.5f, 4.5f); lineTo(9f, 4.5f)
                moveTo(15f, 4.5f); lineTo(19.5f, 4.5f); lineTo(19.5f, 9f)
                moveTo(19.5f, 15f); lineTo(19.5f, 19.5f); lineTo(15f, 19.5f)
                moveTo(9f, 19.5f); lineTo(4.5f, 19.5f); lineTo(4.5f, 15f)
            }
        }
    }

    val Gavel: ImageVector by lazy {
        lineIcon("Gavel") {
            stroke {
                moveTo(13.5f, 4.5f); lineTo(19.5f, 10.5f)
                moveTo(10f, 8f); lineTo(16f, 14f)
                moveTo(13.5f, 4.5f); lineTo(10f, 8f)
                moveTo(19.5f, 10.5f); lineTo(16f, 14f)
                moveTo(12.8f, 11.2f); lineTo(5f, 19f)
                moveTo(14f, 20f); lineTo(20.5f, 20f)
            }
        }
    }

    val History: ImageVector by lazy {
        lineIcon("History") {
            stroke {
                moveTo(4.5f, 12f)
                arcTo(7.5f, 7.5f, 0f, true, true, 6.8f, 17.4f)
                moveTo(4.5f, 7.8f); lineTo(4.5f, 12f); lineTo(8.5f, 12f)
                moveTo(12f, 8.2f); lineTo(12f, 12.2f); lineTo(15f, 13.8f)
            }
        }
    }

    val HistoryToggleOff: ImageVector by lazy {
        lineIcon("HistoryToggleOff") {
            stroke {
                circlePath(12f, 12f, 8.2f)
                moveTo(12f, 8f); lineTo(12f, 12.3f); lineTo(15.2f, 14.2f)
            }
        }
    }

    val HourglassTop: ImageVector by lazy {
        lineIcon("HourglassTop") {
            stroke {
                moveTo(6.5f, 4.2f); lineTo(17.5f, 4.2f)
                moveTo(6.5f, 19.8f); lineTo(17.5f, 19.8f)
                moveTo(7.8f, 4.2f); lineTo(7.8f, 7.5f); lineTo(12f, 12f); lineTo(16.2f, 7.5f); lineTo(16.2f, 4.2f)
                moveTo(7.8f, 19.8f); lineTo(7.8f, 16.5f); lineTo(12f, 12f); lineTo(16.2f, 16.5f); lineTo(16.2f, 19.8f)
            }
        }
    }

    val Image: ImageVector by lazy {
        lineIcon("Image") {
            stroke {
                roundedRectPath(4f, 4f, 20f, 20f, 2.5f)
                circlePath(8.8f, 9f, 1.5f)
                moveTo(4.5f, 17f); lineTo(9.5f, 12.5f); lineTo(13.5f, 16f); lineTo(16f, 13.8f); lineTo(19.8f, 17.5f)
            }
        }
    }

    val Info: ImageVector by lazy {
        lineIcon("Info") {
            stroke {
                circlePath(12f, 12f, 8.8f)
                moveTo(12f, 11.2f); lineTo(12f, 16f)
                dot(12f, 8.2f)
            }
        }
    }

    val Language: ImageVector by lazy {
        lineIcon("Language") {
            stroke {
                circlePath(12f, 12f, 8.8f)
                moveTo(3.5f, 12f); lineTo(20.5f, 12f)
                moveTo(12f, 3.2f)
                arcTo(4.2f, 8.8f, 0f, false, true, 12f, 20.8f)
                arcTo(4.2f, 8.8f, 0f, false, true, 12f, 3.2f)
            }
        }
    }

    val Lightbulb: ImageVector by lazy {
        lineIcon("Lightbulb") {
            stroke {
                moveTo(9f, 15.2f)
                arcTo(5.2f, 5.2f, 0f, true, true, 15f, 15.2f)
                lineTo(14.5f, 17.5f); lineTo(9.5f, 17.5f); close()
                moveTo(10f, 20.2f); lineTo(14f, 20.2f)
            }
        }
    }

    val LinearScale: ImageVector by lazy {
        lineIcon("LinearScale") {
            stroke {
                moveTo(4f, 12f); lineTo(20f, 12f)
                circlePath(6f, 12f, 1.8f)
                circlePath(12f, 12f, 1.8f)
                circlePath(18f, 12f, 1.8f)
            }
        }
    }

    val Link: ImageVector by lazy {
        lineIcon("Link") {
            stroke {
                moveTo(10f, 13.5f)
                arcTo(3.5f, 3.5f, 0f, false, true, 10f, 8.5f)
                lineTo(12.2f, 6.3f)
                arcTo(3.5f, 3.5f, 0f, true, true, 17.2f, 11.3f)
                lineTo(15.8f, 12.7f)
                moveTo(14f, 10.5f)
                arcTo(3.5f, 3.5f, 0f, false, true, 14f, 15.5f)
                lineTo(11.8f, 17.7f)
                arcTo(3.5f, 3.5f, 0f, true, true, 6.8f, 12.7f)
                lineTo(8.2f, 11.3f)
            }
        }
    }

    val Lock: ImageVector by lazy {
        lineIcon("Lock") {
            stroke {
                roundedRectPath(5f, 10.5f, 19f, 20f, 2.2f)
                moveTo(8f, 10.5f); lineTo(8f, 8f)
                arcTo(4f, 4f, 0f, false, true, 16f, 8f)
                lineTo(16f, 10.5f)
                dot(12f, 15.2f)
            }
        }
    }

    val Memory: ImageVector by lazy {
        lineIcon("Memory") {
            stroke {
                roundedRectPath(6.2f, 6.2f, 17.8f, 17.8f, 2f)
                roundedRectPath(9.6f, 9.6f, 14.4f, 14.4f, 0.8f)
                moveTo(9.5f, 3.5f); lineTo(9.5f, 6.2f)
                moveTo(14.5f, 3.5f); lineTo(14.5f, 6.2f)
                moveTo(9.5f, 17.8f); lineTo(9.5f, 20.5f)
                moveTo(14.5f, 17.8f); lineTo(14.5f, 20.5f)
                moveTo(3.5f, 9.5f); lineTo(6.2f, 9.5f)
                moveTo(3.5f, 14.5f); lineTo(6.2f, 14.5f)
                moveTo(17.8f, 9.5f); lineTo(20.5f, 9.5f)
                moveTo(17.8f, 14.5f); lineTo(20.5f, 14.5f)
            }
        }
    }

    val MenuBook: ImageVector by lazy {
        lineIcon("MenuBook", autoMirror = true) {
            stroke {
                moveTo(3.8f, 5.5f); lineTo(9.5f, 5.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 12f, 8f)
                lineTo(12f, 19f)
                arcTo(2.5f, 2.5f, 0f, false, false, 9.5f, 17f)
                lineTo(3.8f, 17f); close()
                moveTo(20.2f, 5.5f); lineTo(14.5f, 5.5f)
                arcTo(2.5f, 2.5f, 0f, false, false, 12f, 8f)
                lineTo(12f, 19f)
                arcTo(2.5f, 2.5f, 0f, false, true, 14.5f, 17f)
                lineTo(20.2f, 17f); close()
            }
        }
    }

    val Mic: ImageVector by lazy {
        lineIcon("Mic") {
            stroke {
                roundedRectPath(9f, 3.5f, 15f, 13.5f, 3f)
                moveTo(5.8f, 11.2f)
                arcTo(6.2f, 6.2f, 0f, false, false, 18.2f, 11.2f)
                moveTo(12f, 17.4f); lineTo(12f, 20.5f)
                moveTo(9f, 20.5f); lineTo(15f, 20.5f)
            }
        }
    }

    val MicOff: ImageVector by lazy {
        lineIcon("MicOff") {
            stroke {
                roundedRectPath(9f, 3.5f, 15f, 13.5f, 3f)
                moveTo(5.8f, 11.2f)
                arcTo(6.2f, 6.2f, 0f, false, false, 16.8f, 15.2f)
                moveTo(12f, 17.4f); lineTo(12f, 20.5f)
                moveTo(9f, 20.5f); lineTo(15f, 20.5f)
                moveTo(4f, 4f); lineTo(20f, 20f)
            }
        }
    }

    val MoreVert: ImageVector by lazy {
        lineIcon("MoreVert") {
            stroke(width = 2.6f) {
                dot(12f, 6f)
                dot(12f, 12f)
                dot(12f, 18f)
            }
        }
    }

    val OpenExternal: ImageVector by lazy {
        lineIcon("OpenExternal", autoMirror = true) {
            stroke {
                moveTo(14.5f, 4.5f); lineTo(19.5f, 4.5f); lineTo(19.5f, 9.5f)
                moveTo(19.5f, 4.5f); lineTo(11f, 13f)
                moveTo(11f, 6f); lineTo(6.2f, 6f)
                arcTo(2f, 2f, 0f, false, false, 4.2f, 8f)
                lineTo(4.2f, 17.8f)
                arcTo(2f, 2f, 0f, false, false, 6.2f, 19.8f)
                lineTo(16f, 19.8f)
                arcTo(2f, 2f, 0f, false, false, 18f, 17.8f)
                lineTo(18f, 13f)
            }
        }
    }

    val Palette: ImageVector by lazy {
        lineIcon("Palette") {
            stroke {
                moveTo(12f, 3.5f)
                arcTo(8.5f, 8.5f, 0f, true, false, 19.8f, 15.5f)
                arcTo(2.4f, 2.4f, 0f, false, true, 16.8f, 14f)
                arcTo(2.4f, 2.4f, 0f, false, true, 18.8f, 11.2f)
                arcTo(8.5f, 8.5f, 0f, false, false, 12f, 3.5f)
                dot(8.5f, 10f)
                dot(12f, 7.5f)
                dot(15.5f, 10f)
                dot(8.5f, 14f)
            }
        }
    }

    val Pause: ImageVector by lazy {
        lineIcon("Pause") {
            stroke(width = 2.2f) {
                moveTo(8.8f, 6.2f); lineTo(8.8f, 17.8f)
                moveTo(15.2f, 6.2f); lineTo(15.2f, 17.8f)
            }
        }
    }

    val Person: ImageVector by lazy {
        lineIcon("Person") {
            stroke {
                circlePath(12f, 7.8f, 3.3f)
                moveTo(5.5f, 19.5f)
                arcTo(6.5f, 5.5f, 0f, false, true, 18.5f, 19.5f)
            }
        }
    }

    val PhotoLibrary: ImageVector by lazy {
        lineIcon("PhotoLibrary") {
            stroke {
                roundedRectPath(6f, 4f, 20f, 17.5f, 2.2f)
                circlePath(10.2f, 8.4f, 1.3f)
                moveTo(6.2f, 15f); lineTo(10.5f, 11.5f); lineTo(14f, 14.5f); lineTo(16.5f, 12.2f); lineTo(19.8f, 15.2f)
                moveTo(3.8f, 8.5f); lineTo(3.8f, 18f)
                arcTo(2f, 2f, 0f, false, false, 5.8f, 20f)
                lineTo(15.5f, 20f)
            }
        }
    }

    val Pin: ImageVector by lazy {
        lineIcon("Pin") {
            stroke {
                moveTo(14f, 4.5f); lineTo(19.5f, 10f)
                moveTo(15.2f, 5.7f); lineTo(11.5f, 9.5f)
                moveTo(18.3f, 8.8f); lineTo(14.5f, 12.5f)
                moveTo(9f, 9.2f); lineTo(14.8f, 15f)
                moveTo(11.8f, 12.2f); lineTo(5.2f, 18.8f)
            }
        }
    }

    val Play: ImageVector by lazy {
        lineIcon("Play") {
            stroke {
                moveTo(7.2f, 5.5f); lineTo(18.2f, 12f); lineTo(7.2f, 18.5f); close()
            }
        }
    }

    val PlayCircle: ImageVector by lazy {
        lineIcon("PlayCircle") {
            stroke {
                circlePath(12f, 12f, 8.8f)
                moveTo(10f, 8.5f); lineTo(15.8f, 12f); lineTo(10f, 15.5f); close()
            }
        }
    }

    val Psychology: ImageVector by lazy {
        lineIcon("Psychology") {
            stroke {
                moveTo(12f, 5f); lineTo(12f, 19.5f)
                // Left hemisphere
                moveTo(12f, 5.2f)
                curveTo(10.8f, 3.6f, 8.2f, 3.8f, 7.6f, 5.8f)
                curveTo(5.2f, 6.2f, 4.2f, 8.6f, 5.2f, 10.8f)
                curveTo(3.8f, 12.2f, 4.4f, 15.2f, 6.4f, 16f)
                curveTo(6.6f, 18.6f, 9.8f, 20.2f, 12f, 19.2f)
                moveTo(8.5f, 9.2f)
                curveTo(7.4f, 10.6f, 7.8f, 12.6f, 9.4f, 13.2f)
                // Right hemisphere
                moveTo(12f, 5.2f)
                curveTo(13.2f, 3.6f, 15.8f, 3.8f, 16.4f, 5.8f)
                curveTo(18.8f, 6.2f, 19.8f, 8.6f, 18.8f, 10.8f)
                curveTo(20.2f, 12.2f, 19.6f, 15.2f, 17.6f, 16f)
                curveTo(17.4f, 18.6f, 14.2f, 20.2f, 12f, 19.2f)
                moveTo(15.5f, 9.2f)
                curveTo(16.6f, 10.6f, 16.2f, 12.6f, 14.6f, 13.2f)
            }
        }
    }

    val Refresh: ImageVector by lazy {
        lineIcon("Refresh") {
            stroke {
                moveTo(19.2f, 9.2f)
                arcTo(7.5f, 7.5f, 0f, true, false, 18.2f, 16.5f)
                moveTo(19.5f, 4.8f); lineTo(19.5f, 9.4f); lineTo(14.8f, 9.4f)
            }
        }
    }

    val RocketLaunch: ImageVector by lazy {
        lineIcon("RocketLaunch") {
            stroke {
                moveTo(12.2f, 3.8f)
                curveTo(16.2f, 4.2f, 19.6f, 7.6f, 20f, 11.8f)
                lineTo(13.5f, 18.2f)
                lineTo(5.8f, 10.5f)
                close()
                circlePath(14.2f, 9.8f, 1.4f)
                moveTo(8f, 14f); lineTo(4.8f, 17.2f); lineTo(6.8f, 19.2f); lineTo(10f, 16f)
            }
        }
    }

    val SaveConfig: ImageVector by lazy {
        lineIcon("SaveConfig") {
            stroke {
                moveTo(5.5f, 4f); lineTo(16f, 4f); lineTo(19.8f, 7.8f); lineTo(19.8f, 18.2f)
                arcTo(1.8f, 1.8f, 0f, false, true, 18f, 20f)
                lineTo(6f, 20f)
                arcTo(1.8f, 1.8f, 0f, false, true, 4.2f, 18.2f)
                lineTo(4.2f, 5.8f)
                arcTo(1.8f, 1.8f, 0f, false, true, 5.5f, 4f)
                moveTo(8.5f, 4f); lineTo(8.5f, 8.8f); lineTo(15f, 8.8f); lineTo(15f, 4f)
                roundedRectPath(7.5f, 13.5f, 16.5f, 20f, 0.8f)
            }
        }
    }

    val SaveMedia: ImageVector
        get() = Download

    val Send: ImageVector by lazy {
        lineIcon("Send") {
            stroke {
                moveTo(20.5f, 3.5f)
                lineTo(13.8f, 20.5f)
                lineTo(10.6f, 13.4f)
                lineTo(3.5f, 10.2f)
                close()
                moveTo(20.5f, 3.5f)
                lineTo(10.6f, 13.4f)
            }
        }
    }

    val Schedule: ImageVector by lazy {
        lineIcon("Schedule") {
            stroke {
                circlePath(12f, 12f, 8.8f)
                moveTo(12f, 7.5f); lineTo(12f, 12.2f); lineTo(15.5f, 14f)
            }
        }
    }

    val Search: ImageVector by lazy {
        lineIcon("Search") {
            stroke {
                circlePath(10.5f, 10.5f, 6.5f)
                moveTo(15.3f, 15.3f); lineTo(19.8f, 19.8f)
            }
        }
    }

    val SearchOff: ImageVector by lazy {
        lineIcon("SearchOff") {
            stroke {
                circlePath(10.5f, 10.5f, 6.5f)
                moveTo(15.3f, 15.3f); lineTo(19.8f, 19.8f)
                moveTo(4f, 4f); lineTo(20f, 20f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        lineIcon("Settings") {
            stroke {
                circlePath(12f, 12f, 3f)
                circlePath(12f, 12f, 6.6f)
                moveTo(12f, 3.2f); lineTo(12f, 5.4f)
                moveTo(12f, 18.6f); lineTo(12f, 20.8f)
                moveTo(3.2f, 12f); lineTo(5.4f, 12f)
                moveTo(18.6f, 12f); lineTo(20.8f, 12f)
                moveTo(5.8f, 5.8f); lineTo(7.4f, 7.4f)
                moveTo(16.6f, 16.6f); lineTo(18.2f, 18.2f)
                moveTo(18.2f, 5.8f); lineTo(16.6f, 7.4f)
                moveTo(7.4f, 16.6f); lineTo(5.8f, 18.2f)
            }
        }
    }

    val SettingsSuggest: ImageVector
        get() = Settings

    val Share: ImageVector by lazy {
        lineIcon("Share") {
            stroke {
                circlePath(17.5f, 5.8f, 2.3f)
                circlePath(6.5f, 12f, 2.3f)
                circlePath(17.5f, 18.2f, 2.3f)
                moveTo(8.5f, 10.8f); lineTo(15.4f, 7f)
                moveTo(8.5f, 13.2f); lineTo(15.4f, 17f)
            }
        }
    }

    val Shield: ImageVector by lazy {
        lineIcon("Shield") {
            stroke {
                moveTo(12f, 3.5f); lineTo(19f, 6.3f); lineTo(19f, 11.8f)
                curveTo(19f, 16.2f, 16f, 19.2f, 12f, 20.5f)
                curveTo(8f, 19.2f, 5f, 16.2f, 5f, 11.8f)
                lineTo(5f, 6.3f); close()
            }
        }
    }

    val SmartToy: ImageVector by lazy {
        lineIcon("SmartToy") {
            stroke {
                roundedRectPath(4.5f, 7.2f, 19.5f, 18.8f, 2.8f)
                moveTo(12f, 4.2f); lineTo(12f, 7.2f)
                dot(12f, 3.8f)
                dot(9.2f, 12.2f)
                dot(14.8f, 12.2f)
                moveTo(9.5f, 15.6f); lineTo(14.5f, 15.6f)
            }
        }
    }

    val Speak: ImageVector by lazy {
        lineIcon("Speak", autoMirror = true) {
            stroke {
                moveTo(4.2f, 9.5f); lineTo(8.2f, 9.5f); lineTo(13f, 5.2f); lineTo(13f, 18.8f)
                lineTo(8.2f, 14.5f); lineTo(4.2f, 14.5f); close()
                moveTo(16.2f, 9.2f)
                arcTo(4f, 4f, 0f, false, true, 16.2f, 14.8f)
                moveTo(18.8f, 6.8f)
                arcTo(7.2f, 7.2f, 0f, false, true, 18.8f, 17.2f)
            }
        }
    }

    val Speed: ImageVector by lazy {
        lineIcon("Speed") {
            stroke {
                moveTo(4.5f, 16.5f)
                arcTo(8.5f, 8.5f, 0f, true, true, 19.5f, 16.5f)
                moveTo(12f, 14.5f); lineTo(16.2f, 9.5f)
                circlePath(12f, 14.8f, 1.2f)
            }
        }
    }

    val Stop: ImageVector by lazy {
        lineIcon("Stop") {
            stroke {
                roundedRectPath(6f, 6f, 18f, 18f, 2.2f)
            }
        }
    }

    val Storage: ImageVector by lazy {
        lineIcon("Storage") {
            stroke {
                roundedRectPath(4f, 4.5f, 20f, 10f, 2f)
                roundedRectPath(4f, 14f, 20f, 19.5f, 2f)
                dot(7.5f, 7.2f)
                dot(7.5f, 16.8f)
            }
        }
    }

    val Thermostat: ImageVector by lazy {
        lineIcon("Thermostat") {
            stroke {
                moveTo(10f, 13.8f); lineTo(10f, 5.5f)
                arcTo(2f, 2f, 0f, false, true, 14f, 5.5f)
                lineTo(14f, 13.8f)
                arcTo(3.5f, 3.5f, 0f, true, true, 10f, 13.8f)
                moveTo(12f, 9.5f); lineTo(12f, 16.2f)
            }
        }
    }

    val Timer: ImageVector
        get() = Schedule

    val Tune: ImageVector by lazy {
        lineIcon("Tune") {
            stroke {
                moveTo(4f, 8f); lineTo(7.2f, 8f)
                moveTo(11.8f, 8f); lineTo(20f, 8f)
                circlePath(9.5f, 8f, 2.1f)
                moveTo(4f, 16f); lineTo(12.2f, 16f)
                moveTo(16.8f, 16f); lineTo(20f, 16f)
                circlePath(14.5f, 16f, 2.1f)
            }
        }
    }

    val Upload: ImageVector by lazy {
        lineIcon("Upload") {
            stroke {
                moveTo(12f, 15f); lineTo(12f, 4f)
                moveTo(7.8f, 8.2f); lineTo(12f, 4f); lineTo(16.2f, 8.2f)
                moveTo(4.5f, 15.8f); lineTo(4.5f, 18f)
                arcTo(2f, 2f, 0f, false, false, 6.5f, 20f)
                lineTo(17.5f, 20f)
                arcTo(2f, 2f, 0f, false, false, 19.5f, 18f)
                lineTo(19.5f, 15.8f)
            }
        }
    }

    val Visibility: ImageVector by lazy {
        lineIcon("Visibility") {
            stroke {
                moveTo(3.2f, 12f)
                curveTo(5.5f, 7.6f, 8.6f, 5.8f, 12f, 5.8f)
                curveTo(15.4f, 5.8f, 18.5f, 7.6f, 20.8f, 12f)
                curveTo(18.5f, 16.4f, 15.4f, 18.2f, 12f, 18.2f)
                curveTo(8.6f, 18.2f, 5.5f, 16.4f, 3.2f, 12f)
                circlePath(12f, 12f, 2.8f)
            }
        }
    }

    val VisibilityOff: ImageVector by lazy {
        lineIcon("VisibilityOff") {
            stroke {
                moveTo(3.2f, 12f)
                curveTo(5.5f, 7.6f, 8.6f, 5.8f, 12f, 5.8f)
                curveTo(15.4f, 5.8f, 18.5f, 7.6f, 20.8f, 12f)
                curveTo(18.5f, 16.4f, 15.4f, 18.2f, 12f, 18.2f)
                curveTo(8.6f, 18.2f, 5.5f, 16.4f, 3.2f, 12f)
                moveTo(4.2f, 4.2f); lineTo(19.8f, 19.8f)
            }
        }
    }

    val VoiceWave: ImageVector by lazy {
        lineIcon("VoiceWave") {
            stroke(width = 2.0f) {
                moveTo(5f, 10f); lineTo(5f, 14f)
                moveTo(9.5f, 6.2f); lineTo(9.5f, 17.8f)
                moveTo(14.5f, 4.2f); lineTo(14.5f, 19.8f)
                moveTo(19f, 8.5f); lineTo(19f, 15.5f)
            }
        }
    }

    val VpnKey: ImageVector by lazy {
        lineIcon("VpnKey") {
            stroke {
                circlePath(8f, 12f, 3.5f)
                moveTo(11.5f, 12f); lineTo(20f, 12f)
                moveTo(17f, 12f); lineTo(17f, 15.5f)
                moveTo(20f, 12f); lineTo(20f, 14.5f)
            }
        }
    }

    val Warning: ImageVector by lazy {
        lineIcon("Warning") {
            stroke {
                moveTo(12f, 4f); lineTo(20.5f, 19f); lineTo(3.5f, 19f); close()
                moveTo(12f, 9.8f); lineTo(12f, 13.8f)
                dot(12f, 16.4f)
            }
        }
    }

    val WifiOff: ImageVector by lazy {
        lineIcon("WifiOff") {
            stroke {
                moveTo(4.5f, 9.2f); arcTo(11f, 11f, 0f, false, true, 19.5f, 9.2f)
                moveTo(7.5f, 12.6f); arcTo(6.8f, 6.8f, 0f, false, true, 16.5f, 12.6f)
                dot(12f, 17f)
                moveTo(4f, 4f); lineTo(20f, 20f)
            }
        }
    }

    val NewChatVector: ImageVector by lazy {
        lineIcon("NewChat") {
            stroke {
                moveTo(13.5f, 4.5f); lineTo(7f, 4.5f)
                arcTo(2.5f, 2.5f, 0f, false, false, 4.5f, 7f)
                lineTo(4.5f, 17f)
                arcTo(2.5f, 2.5f, 0f, false, false, 7f, 19.5f)
                lineTo(17f, 19.5f)
                arcTo(2.5f, 2.5f, 0f, false, false, 19.5f, 17f)
                lineTo(19.5f, 10.5f)
                moveTo(20f, 4f); lineTo(11.2f, 12.8f)
            }
        }
    }

    val CompactChatVector: ImageVector by lazy {
        lineIcon("CompactChat") {
            stroke {
                moveTo(4.5f, 12f); lineTo(19.5f, 12f)
                moveTo(12f, 3.5f); lineTo(12f, 9f)
                moveTo(8f, 6f); lineTo(12f, 9.2f); lineTo(16f, 6f)
                moveTo(12f, 20.5f); lineTo(12f, 15f)
                moveTo(8f, 18f); lineTo(12f, 14.8f); lineTo(16f, 18f)
            }
        }
    }

    val Description: ImageVector
        get() = File

    val FolderOpen: ImageVector
        get() = Folder

    val QuestionAnswer: ImageVector
        get() = Chat

    val Save: ImageVector
        get() = SaveConfig

    @Composable
    fun NewChat(
        tint: Color,
        modifier: Modifier = Modifier
    ) {
        Icon(
            imageVector = NewChatVector,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(20.dp)
        )
    }

    @Composable
    fun CompactChat(
        tint: Color,
        modifier: Modifier = Modifier
    ) {
        Icon(
            imageVector = CompactChatVector,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(20.dp)
        )
    }
}
