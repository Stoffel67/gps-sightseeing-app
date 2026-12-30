package de.campingfinder.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import de.campingfinder.app.data.CampingCategory

object MarkerIconFactory {

    private val categoryCache = mutableMapOf<CampingCategory, Drawable>()
    private var gpsMarkerCache: Drawable? = null
    private var manualMarkerCache: Drawable? = null

    fun createCategoryMarker(context: Context, category: CampingCategory): Drawable {
        categoryCache[category]?.let { return it }

        val density = context.resources.displayMetrics.density
        val widthPx = (32f * density).toInt()
        val heightPx = (40f * density).toInt()
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val cx = widthPx / 2f
        val cy = 14.5f * density
        val radius = 12f * density

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 0, 0, 0)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy + 2f * density, radius * 0.95f, shadowPaint)

        val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val outerTail = Path().apply {
            moveTo(cx - 6f * density, cy + radius * 0.55f)
            lineTo(cx + 6f * density, cy + radius * 0.55f)
            lineTo(cx, heightPx - 2f * density)
            close()
        }
        canvas.drawPath(outerTail, whitePaint)
        canvas.drawCircle(cx, cy, radius, whitePaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = category.colorInt
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius - 2f * density, fillPaint)
        val innerTail = Path().apply {
            moveTo(cx - 3.8f * density, cy + radius * 0.55f)
            lineTo(cx + 3.8f * density, cy + radius * 0.55f)
            lineTo(cx, heightPx - 4.8f * density)
            close()
        }
        canvas.drawPath(innerTail, fillPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 11.5f * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(category.glyph, cx, textY, textPaint)

        return BitmapDrawable(context.resources, bitmap).also {
            categoryCache[category] = it
        }
    }

    fun createCenterMarker(context: Context, isManual: Boolean): Drawable {
        val cached = if (isManual) manualMarkerCache else gpsMarkerCache
        if (cached != null) return cached

        val density = context.resources.displayMetrics.density
        val sizePx = (34f * density).toInt()
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = sizePx / 2f
        val cy = sizePx / 2f

        val coreColor = if (isManual) Color.parseColor("#E65100") else Color.parseColor("#1976D2")
        val haloColor = if (isManual) Color.argb(65, 230, 81, 0) else Color.argb(65, 25, 118, 210)

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = haloColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, 15f * density, haloPaint)

        val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, 9f * density, whitePaint)

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = coreColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, 6.5f * density, corePaint)

        return BitmapDrawable(context.resources, bitmap).also {
            if (isManual) manualMarkerCache = it else gpsMarkerCache = it
        }
    }

    fun clearCache() {
        categoryCache.clear()
        gpsMarkerCache = null
        manualMarkerCache = null
    }
}
