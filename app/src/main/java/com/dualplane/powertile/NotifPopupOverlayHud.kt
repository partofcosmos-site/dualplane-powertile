package com.dualplane.powertile

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

object NotifPopupOverlayHud {
    private val main = Handler(Looper.getMainLooper())
    private var currentView: View? = null
    private var currentWm: WindowManager? = null
    private var dismissRunnable: Runnable? = null

    private const val COLOR_BG = 0xF010141C.toInt()
    private const val COLOR_BORDER = 0xFF283244.toInt()
    private const val COLOR_GREEN = 0xFF22C55E.toInt()
    private const val COLOR_GREEN_BG = 0x2622C55E
    private const val COLOR_AMBER = 0xFFF59E0B.toInt()
    private const val COLOR_SURFACE = 0xFF1A2230.toInt()
    private const val COLOR_TEXT_PRIMARY = 0xFFF1F5F9.toInt()
    private const val COLOR_TEXT_SUB = 0xFF94A3B8.toInt()

    fun dismiss() {
        main.post { removeCurrentImmediate() }
    }

    private fun removeCurrentImmediate() {
        dismissRunnable?.let { main.removeCallbacks(it) }
        dismissRunnable = null
        val v = currentView
        val wm = currentWm
        currentView = null
        currentWm = null
        if (v != null && wm != null) {
            runCatching { wm.removeViewImmediate(v) }
        }
    }

    fun showIncomingBanner(context: Context, item: CachedNotif) {
        if (!Settings.canDrawOverlays(context)) return
        val appCtx = context.applicationContext
        main.post {
            removeCurrentImmediate()
            val dp = appCtx.resources.displayMetrics.density
            fun d(v: Int) = (v * dp).toInt()

            val root = LinearLayout(appCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(14), d(10), d(10), d(10))
                background = roundedBox(COLOR_BG, COLOR_BORDER, d(14), d(1))
                elevation = 10f * dp
            }

            val body = LinearLayout(appCtx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = d(10)
                }
                setOnClickListener {
                    removeCurrentImmediate()
                    NotifPopupEngine.launchNotificationInPopup(appCtx, item, fromBanner = true)
                }
            }

            val topRow = LinearLayout(appCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val appTxt = TextView(appCtx).apply {
                text = item.appLabel
                setTextColor(COLOR_GREEN)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val badge = TextView(appCtx).apply {
                text = "POP-UP"
                setTextColor(COLOR_GREEN)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                typeface = Typeface.MONOSPACE
                setPadding(d(6), d(1), d(6), d(1))
                background = roundedBox(COLOR_GREEN_BG, COLOR_GREEN, d(6), d(1))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = d(8) }
            }
            topRow.addView(appTxt)
            topRow.addView(badge)

            val titleTxt = TextView(appCtx).apply {
                text = item.title
                setTextColor(COLOR_TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            body.addView(topRow)
            body.addView(titleTxt)
            if (item.text.isNotBlank()) {
                val subTxt = TextView(appCtx).apply {
                    text = item.text
                    setTextColor(COLOR_TEXT_SUB)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                body.addView(subTxt)
            }

            val fullBtn = TextView(appCtx).apply {
                text = "Full"
                setTextColor(COLOR_TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(d(12), d(8), d(12), d(8))
                background = roundedBox(COLOR_SURFACE, COLOR_BORDER, d(10), d(1))
                setOnClickListener {
                    removeCurrentImmediate()
                    NotifPopupEngine.launchNotificationInFullscreen(appCtx, item, fromBanner = true)
                }
            }

            val closeBtn = TextView(appCtx).apply {
                text = "\u00D7"
                setTextColor(COLOR_TEXT_SUB)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                gravity = Gravity.CENTER
                setPadding(d(10), d(6), d(8), d(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = d(4) }
                setOnClickListener { removeCurrentImmediate() }
            }

            root.addView(body)
            root.addView(fullBtn)
            root.addView(closeBtn)

            attachOverlay(appCtx, root, Gravity.TOP or Gravity.CENTER_HORIZONTAL, d(14), d(440), 5500L)
        }
    }

    fun showChooserHud(context: Context, item: CachedNotif) {
        if (!Settings.canDrawOverlays(context)) return
        val appCtx = context.applicationContext
        main.post {
            removeCurrentImmediate()
            val dp = appCtx.resources.displayMetrics.density
            fun d(v: Int) = (v * dp).toInt()

            val root = LinearLayout(appCtx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(d(14), d(12), d(14), d(12))
                background = roundedBox(COLOR_BG, COLOR_BORDER, d(16), d(1))
                elevation = 12f * dp
            }

            val header = TextView(appCtx).apply {
                text = "${item.appLabel}  \u00B7  ${item.title}"
                setTextColor(COLOR_TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            root.addView(header)

            val btnRow = LinearLayout(appCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = d(10) }
            }

            val popBtn = TextView(appCtx).apply {
                text = "Pop-Up (Default)"
                setTextColor(COLOR_GREEN)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(d(12), d(9), d(12), d(9))
                background = roundedBox(COLOR_GREEN_BG, COLOR_GREEN, d(10), d(1))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply {
                    marginEnd = d(8)
                }
                setOnClickListener {
                    removeCurrentImmediate()
                    NotifPopupEngine.launchNotificationInPopup(appCtx, item, fromBanner = true)
                }
            }

            val fullBtn = TextView(appCtx).apply {
                text = "Full Screen"
                setTextColor(COLOR_TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(d(12), d(9), d(12), d(9))
                background = roundedBox(COLOR_SURFACE, COLOR_BORDER, d(10), d(1))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = d(6)
                }
                setOnClickListener {
                    removeCurrentImmediate()
                    NotifPopupEngine.launchNotificationInFullscreen(appCtx, item, fromBanner = true)
                }
            }

            val closeBtn = TextView(appCtx).apply {
                text = "\u00D7"
                setTextColor(COLOR_TEXT_SUB)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                gravity = Gravity.CENTER
                setPadding(d(10), d(6), d(10), d(6))
                setOnClickListener { removeCurrentImmediate() }
            }

            btnRow.addView(popBtn)
            btnRow.addView(fullBtn)
            btnRow.addView(closeBtn)
            root.addView(btnRow)

            attachOverlay(appCtx, root, Gravity.TOP or Gravity.CENTER_HORIZONTAL, d(16), d(420), 7000L)
        }
    }

    fun showOpenedInPopupPill(context: Context, item: CachedNotif) {
        if (!Settings.canDrawOverlays(context)) return
        val appCtx = context.applicationContext
        main.post {
            removeCurrentImmediate()
            val dp = appCtx.resources.displayMetrics.density
            fun d(v: Int) = (v * dp).toInt()

            val root = LinearLayout(appCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(14), d(8), d(10), d(8))
                background = roundedBox(COLOR_BG, COLOR_BORDER, d(20), d(1))
                elevation = 10f * dp
            }

            val label = TextView(appCtx).apply {
                text = "Pop-Up: ${item.appLabel}"
                setTextColor(COLOR_TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val expandBtn = TextView(appCtx).apply {
                text = "Full Screen"
                setTextColor(COLOR_AMBER)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(d(10), d(5), d(10), d(5))
                background = roundedBox(COLOR_SURFACE, COLOR_AMBER, d(10), d(1))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = d(12) }
                setOnClickListener {
                    removeCurrentImmediate()
                    NotifPopupEngine.launchNotificationInFullscreen(appCtx, item, fromBanner = false)
                }
            }

            root.addView(label)
            root.addView(expandBtn)

            attachOverlay(appCtx, root, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, d(36), WindowManager.LayoutParams.WRAP_CONTENT, 3800L)
        }
    }

    private fun attachOverlay(
        context: Context,
        view: View,
        gravity: Int,
        yOffset: Int,
        widthPx: Int,
        autoDismissMs: Long
    ) {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val screenW = context.resources.displayMetrics.widthPixels
        val finalW = if (widthPx > 0) widthPx.coerceAtMost(screenW - 48) else widthPx
        val lp = WindowManager.LayoutParams(
            finalW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            this.y = yOffset
        }
        runCatching {
            wm.addView(view, lp)
            currentView = view
            currentWm = wm
            val r = Runnable { removeCurrentImmediate() }
            dismissRunnable = r
            main.postDelayed(r, autoDismissMs)
        }
    }

    private fun roundedBox(fill: Int, stroke: Int, radiusPx: Int, strokePx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = radiusPx.toFloat()
            setStroke(strokePx, stroke)
        }
    }
}
