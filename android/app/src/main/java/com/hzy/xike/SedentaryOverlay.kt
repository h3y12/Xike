package com.hzy.xike

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hzy.xike.core.SedentaryReminder

/**
 * 久坐提醒的**独立悬浮卡**：平时完全不存在，到点才 addView，站满（或跳过）就 removeView。
 *
 * 与常驻的健康分悬浮窗 ([OverlayService] 里的 binding) 刻意分开：
 * · 健康分白天自动隐藏、也可能被用户关掉或开了点击穿透；
 * · 到点提醒必须顶到屏幕中间、能点、不受那两个开关影响。
 *
 * 没有「显示在其他应用上层」权限时退化为**通知栏提醒**（带「开始站立」「跳过本次」按钮），
 * 与项目里闹钟响铃的兜底思路一致；两条路都只是发命令给服务，业务判断仍在状态机里。
 */
internal class SedentaryOverlay(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private var view: View? = null
    private var title: TextView? = null
    private var clock: TextView? = null
    private var note: TextView? = null
    private var skip: Button? = null
    private var start: Button? = null

    /** 通知正文去重：每秒刷一次会闪，数字变了才重建。 */
    private var lastNotifText: String? = null

    private val canDraw: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    /** 到点：提示态，等人手动点「开始站立」。 */
    fun showPrompt(interval: Int, stand: Int) {
        ensureView()
        title?.text = context.getString(R.string.sedentary_title)
        clock?.visibility = View.GONE
        note?.text = context.getString(R.string.sedentary_prompt, interval, stand)
        start?.visibility = View.VISIBLE
        skip?.text = context.getString(R.string.btn_sedentary_skip)
        postNotification(context.getString(R.string.sedentary_notif_prompt), prompt = true)
    }

    /** 用户点了「开始站立」：同一张卡切成倒计时，不重新 addView，免得闪一下。 */
    fun showStanding(stand: Int, leftMs: Long) {
        ensureView()
        title?.text = context.getString(R.string.sedentary_standing_title)
        clock?.visibility = View.VISIBLE
        note?.text = context.getString(R.string.sedentary_standing_note, stand)
        start?.visibility = View.GONE
        skip?.text = context.getString(R.string.btn_sedentary_finish)
        updateCountdown(leftMs)
    }

    /** 站立期间每帧只刷这个数字（以及兜底通知的正文）。 */
    fun updateCountdown(leftMs: Long) {
        val text = SedentaryReminder.formatClock(leftMs)
        clock?.text = text
        postNotification(context.getString(R.string.sedentary_notif_standing, text), prompt = false)
    }

    /** 收起悬浮卡并撤掉通知。站立完成、跳过、关闭开关、服务销毁都走这里。 */
    fun dismiss() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        title = null
        clock = null
        note = null
        skip = null
        start = null
        runCatching { nm.cancel(NOTIFICATION_ID) }
        lastNotifText = null
    }

    private fun ensureView() {
        if (view != null || !canDraw) return

        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val layout = LinearLayout(context).apply {
            tag = "sedentary-overlay"
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(context, R.color.overlay_card))
                cornerRadius = (pad * 0.8f)
                setStroke(2, ContextCompat.getColor(context, R.color.accent))
            }
            elevation = pad.toFloat()
        }

        title = TextView(context).apply {
            textSize = 21f
            setTextColor(ContextCompat.getColor(context, R.color.overlay_text))
            gravity = Gravity.CENTER
        }.also { layout.addView(it) }

        clock = TextView(context).apply {
            textSize = 42f
            setTextColor(ContextCompat.getColor(context, R.color.overlay_text))
            gravity = Gravity.CENTER
            visibility = View.GONE
        }.also { layout.addView(it) }

        note = TextView(context).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.overlay_text_dim))
            gravity = Gravity.CENTER
            setPadding(0, pad / 2, 0, pad / 2)
        }.also { layout.addView(it) }

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        skip = Button(context).apply {
            setText(R.string.btn_sedentary_skip)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { command(OverlayService.ACTION_SEDENTARY_SKIP) }
        }.also { row.addView(it) }
        start = Button(context).apply {
            setText(R.string.btn_sedentary_start)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { command(OverlayService.ACTION_SEDENTARY_START) }
        }.also { row.addView(it) }
        layout.addView(row)

        val width = minOf(
            (340 * context.resources.displayMetrics.density).toInt(),
            context.resources.displayMetrics.widthPixels - 2 * pad,
        ).coerceAtLeast(pad)
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }

        try {
            wm.addView(layout, params)
            view = layout
        } catch (_: Throwable) {
            // 权限给了但系统仍拒绝（部分厂商后台弹窗限制）：清掉引用，走通知那条路
            title = null; clock = null; note = null; skip = null; start = null
        }
    }

    private fun command(action: String) {
        val i = Intent(context, OverlayService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
        else context.startService(i)
    }

    /**
     * 只在没有悬浮窗权限（或 addView 失败）时才发通知；有卡片时通知栏保持干净。
     * 两条命令都是发给服务的 PendingIntent，不在这里改状态。
     */
    private fun postNotification(text: String, prompt: Boolean) {
        if (canDraw && view != null) return
        if (text == lastNotifText) return

        val open = PendingIntent.getActivity(
            context, 20,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, OverlayService.SEDENTARY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_xike)
            .setContentTitle(context.getString(R.string.card_sedentary))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(false)

        if (prompt) {
            val startPi = PendingIntent.getService(context, 21,
                Intent(context, OverlayService::class.java)
                    .setAction(OverlayService.ACTION_SEDENTARY_START),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(0, context.getString(R.string.btn_sedentary_start), startPi)
            val skipPi = PendingIntent.getService(context, 22,
                Intent(context, OverlayService::class.java)
                    .setAction(OverlayService.ACTION_SEDENTARY_SKIP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(0, context.getString(R.string.btn_sedentary_skip), skipPi)
        }

        try {
            nm.notify(NOTIFICATION_ID, builder.build())
            lastNotifText = text
        } catch (_: Throwable) {
            // 通知被系统挡掉也不能让服务崩
        }
    }

    companion object {
        /** 与常驻前台通知（1001）分开，收起时只 cancel 这一条。 */
        const val NOTIFICATION_ID = 1002
    }
}
