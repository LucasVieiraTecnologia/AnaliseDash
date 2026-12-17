package br.com.paliodash.pro.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import kotlin.math.roundToInt

@RequiresApi(Build.VERSION_CODES.O)
internal class RadarOverlayWindow(service: Context) {
    private val context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val display = requireNotNull(service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        service.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else {
        service
    }
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val view = LinearLayout(context)
    private val caption = label(12f)
    private val value = label(22f)
    private val detail = label(13f)
    private val background = GradientDrawable()
    private val window = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        x = dp(12)
        y = dp(12)
        // Keep this non-touchable window below the device's touch-obscuring threshold.
        alpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val input = context.getSystemService(InputManager::class.java)
            minOf(0.78f, input.maximumObscuringOpacityForTouch)
        } else {
            0.78f
        }
    }
    private data class Rendered(
        val accent: Int,
        val minWidth: Int,
        val caption: String,
        val headline: String?,
        val headlineColor: Int,
        val description: String?,
    )
    private var attached = false
    private var previousCorner: RadarCorner? = null
    private var lastRendered: Rendered? = null

    init {
        view.orientation = LinearLayout.VERTICAL
        view.setPadding(dp(12), dp(7), dp(12), dp(8))
        background.setColor(0xFF101519.toInt())
        background.cornerRadius = dp(14).toFloat()
        view.background = background
        for (label in listOf(caption, value, detail)) view.addView(label)
        value.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    // The position choices name the physical left and right sides of the display.
    @SuppressLint("RtlHardcoded")
    fun render(state: RadarUiState) {
        if (state.appVisible) {
            close()
            return
        }
        val approach = state.approach
        val accent = when {
            approach?.overLimit == true -> 0xFFFFA29A.toInt()
            approach != null -> 0xFFFFCF74.toInt()
            else -> 0xFF91E0D4.toInt()
        }
        val minWidth = if (approach == null) dp(96) else dp(160)
        val captionText = if (approach == null) (if (state.galaxyGps) "Radar BH · Galaxy" else "Radar BH") else approach.point.type.label
        val headline = approach?.let { "${it.distanceMeters} m" } ?: state.gpsSpeedKmh?.let { "$it km/h" }
        val headlineColor = if (approach?.overLimit == true) accent else 0xFFF2F6F7.toInt()
        val description = if (approach != null) {
            approach.point.limitKmh?.let { "Limite $it km/h" } ?: approach.point.address
        } else if (state.gpsSpeedKmh == null) {
            when (state.status) {
                RadarStatus.ACTIVE -> "GPS ativo"
                RadarStatus.GPS_OFF -> "GPS desligado"
                RadarStatus.GPS_UNAVAILABLE, RadarStatus.NO_PERMISSION -> "GPS indisponível"
                RadarStatus.CATALOG_ERROR -> "Base indisponível"
                RadarStatus.SEARCHING -> "Buscando GPS"
                RadarStatus.GALAXY_WAIT -> "Galaxy buscando GPS"
                RadarStatus.GALAXY_LINK -> "Sem conexão com Galaxy"
                RadarStatus.GPS_IMPRECISE -> "GPS impreciso"
            }
        } else {
            if (state.status == RadarStatus.CATALOG_ERROR) "Base indisponível" else null
        }

        val rendered = Rendered(accent, minWidth, captionText, headline, headlineColor, description)
        if (rendered != lastRendered) {
            background.setStroke(dp(1), accent)
            view.minimumWidth = minWidth
            caption.setTextColor(accent)
            caption.text = captionText
            value.visibility = if (headline == null) View.GONE else View.VISIBLE
            value.text = headline.orEmpty()
            value.setTextColor(headlineColor)
            detail.visibility = if (description == null) View.GONE else View.VISIBLE
            detail.text = description.orEmpty()
            lastRendered = rendered
        }

        val corner = state.overlayCorner
        window.gravity = when (corner) {
            RadarCorner.TOP_LEFT -> Gravity.TOP or Gravity.LEFT
            RadarCorner.TOP_RIGHT -> Gravity.TOP or Gravity.RIGHT
            RadarCorner.BOTTOM_LEFT -> Gravity.BOTTOM or Gravity.LEFT
            RadarCorner.BOTTOM_RIGHT -> Gravity.BOTTOM or Gravity.RIGHT
        }
        if (!attached) {
            windowManager.addView(view, window)
            attached = true
        } else if (corner != previousCorner) {
            windowManager.updateViewLayout(view, window)
        }
        previousCorner = corner
    }

    fun close() {
        if (!attached) return
        attached = false
        runCatching { windowManager.removeViewImmediate(view) }
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    private fun label(size: Float) = TextView(context).apply {
        textSize = size
        setTextColor(0xFFDAE5E9.toInt())
        maxWidth = dp(200)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }
}
