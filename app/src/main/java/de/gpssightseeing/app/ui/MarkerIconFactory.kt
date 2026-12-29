package de.gpssightseeing.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import de.gpssightseeing.app.data.PoiCategory

object MarkerIconFactory {

    private val categoryCache = mutableMapOf<PoiCategory, Drawable>()
    private var userMarkerCache: Drawable? = null

    fun createCategoryMarker(context: Context, category: PoiCategory): Drawable {
        categoryCache[category]?.let { return it }

        val density = context.resources.displayMetrics.density
        val widthPx = (34f * density).toInt()
        val heightPx = (42f * density).toInt()
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val cx = widthPx / 2f
        val cy = 15.5f * density
        val radius = 13f * density

        // Soft drop shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 0, 0, 0)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy + 2f * density, radius * 0.96f, shadowPaint)

        // Pin tail triangle
        val tailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val outerTail = Path().apply {
            moveTo(cx - 6.5f * density, cy + radius * 0.55f)
            lineTo(cx + 6.5f * density, cy + radius * 0.55f)
            lineTo(cx, heightPx - 2f * density)
            close()
        }
        canvas.drawPath(outerTail, tailPaint)

        // White border circle
        canvas.drawCircle(cx, cy, radius, tailPaint)

        // Inner colored fill circle
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = category.colorInt
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius - 2.2f * density, fillPaint)

        val innerTail = Path().apply {
            moveTo(cx - 4.2f * density, cy + radius * 0.55f)
            lineTo(cx + 4.2f * density, cy + radius * 0.55f)
            lineTo(cx, heightPx - 5f * density)
            close()
        }
        canvas.drawPath(innerTail, fillPaint)

        // Bold white glyph
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12.5f * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(category.glyph, cx, textY, textPaint)

        return BitmapDrawable(context.resources, bitmap).also {
            categoryCache[category] = it
        }
    }

    fun createUserLocationMarker(context: Context): Drawable {
        userMarkerCache?.let { return it }

        val density = context.resources.displayMetrics.density
        val sizePx = (32f * density).toInt()
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = sizePx / 2f
        val cy = sizePx / 2f

        // Halo ring
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 25, 118, 210)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, 14f * density, haloPaint)

        // White border
        val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, 8.5f * density, whitePaint)

        // Vivid GPS blue core
        val bluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1976D2")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, 6.2f * density, bluePaint)

        return BitmapDrawable(context.resources, bitmap).also {
            userMarkerCache = it
        }
    }

    fun clearCache() {
        categoryCache.clear()
        userMarkerCache = null
    }
}
