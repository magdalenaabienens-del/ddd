package com.hakimi.pet

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

class PetOverlayService : Service(), SensorEventListener {

    companion object {
        @Volatile
        var isRunning: Boolean = false
        const val ACTION_UPDATE_CONFIG = "com.hakimi.pet.UPDATE_CONFIG"
        const val ACTION_STOP = "com.hakimi.pet.STOP"
        private const val CHANNEL_ID = "hakimi_pet_channel"
        private const val NOTIF_ID = 101
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var ivPet: ImageView
    private lateinit var tvBubble: TextView
    private lateinit var menuBar: LinearLayout
    private lateinit var btnLock: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null

    private var isLocked = false
    private var isMenuVisible = false
    private var breathExpand = true

    // Physics state (Da Fei Yu style throw + bounce + gravity)
    private var vx = 0f
    private var vy = 0f
    private var gx = 0f
    private var gy = 0f
    private var isDragging = false

    private var screenW = 1080
    private var screenH = 2400

    private val headLines = listOf(
        "呼噜噜……就准你摸这一次猫耳哦。",
        "手法还行嘛，四芒星发卡别给我蹭歪了~",
        "嗯……再多挠两下下巴，今晚就乖乖听你话。"
    )
    private val bodyLines = listOf(
        "呀！别乱戳奇怪的地方啦！",
        "都说了人家是星辰 AI 不是随便让你捏的哈基米！",
        "呜……再戳我就用尾巴把你屏幕全挡住！"
    )
    private val legLines = listOf(
        "喂喂！手指往白丝上蹭什么呢，大色猫！",
        "蕾丝边都被你戳皱了啦，真拿你没办法……",
        "看够了没？再盯下去要收你冰镇蜂蜜水当门票咯~"
    )
    private val feedLines = listOf(
        "咕嘟咕嘟——冰镇蜂蜜水最高！好感度 +999！",
        "算你懂事！喝完这杯就继续贴着你陪你玩~"
    )
    private val throwLines = listOf(
        "哇呀呀——别把我甩飞啦，会撞到屏幕边缘的！",
        "慢点甩！尾巴上的星芒链子都要晃掉啦~"
    )

    private var hideBubbleRunnable: Runnable? = null
    private var resetPoseRunnable: Runnable? = null
    private var longPressRunnable: Runnable? = null

    private val breathRunnable = object : Runnable {
        override fun run() {
            if (!isDragging) {
                val targetScaleY = if (breathExpand) 1.025f else 1.0f
                val targetTransY = if (breathExpand) -dp2px(3).toFloat() else 0f
                breathExpand = !breathExpand
                ivPet.animate()
                    .scaleY(targetScaleY)
                    .translationY(targetTransY)
                    .setDuration(1500)
                    .start()
            }
            handler.postDelayed(this, 1550)
        }
    }

    private val physicsRunnable = object : Runnable {
        override fun run() {
            if (!isDragging && !isLocked) {
                val gravityOn = PetPrefs.isGravityEnabled(this@PetOverlayService)
                val bounceOn = PetPrefs.isBounceEnabled(this@PetOverlayService)

                if (gravityOn) {
                    vx += gx * 0.45f
                    vy += gy * 0.45f
                }

                if (abs(vx) > 0.6f || abs(vy) > 0.6f) {
                    val viewW = overlayView.width.coerceAtLeast(dp2px(120))
                    val viewH = overlayView.height.coerceAtLeast(dp2px(160))
                    val maxX = (screenW - viewW).coerceAtLeast(0)
                    val maxY = (screenH - viewH).coerceAtLeast(0)

                    var nx = layoutParams.x + vx.roundToInt()
                    var ny = layoutParams.y + vy.roundToInt()

                    val restitution = if (bounceOn) 0.72f else 0f
                    var bounced = false

                    if (nx < 0) {
                        nx = 0
                        vx = -vx * restitution
                        bounced = true
                    } else if (nx > maxX) {
                        nx = maxX
                        vx = -vx * restitution
                        bounced = true
                    }

                    if (ny < 0) {
                        ny = 0
                        vy = -vy * restitution
                        bounced = true
                    } else if (ny > maxY) {
                        ny = maxY
                        vy = -vy * restitution
                        bounced = true
                    }

                    if (bounced && bounceOn && (abs(vx) > 8f || abs(vy) > 8f)) {
                        playBounceAnim()
                    }

                    layoutParams.x = nx
                    layoutParams.y = ny
                    try {
                        windowManager.updateViewLayout(overlayView, layoutParams)
                    } catch (_: Exception) {
                    }

                    val friction = if (gravityOn) 0.94f else 0.92f
                    vx *= friction
                    vy *= friction
                } else {
                    vx = 0f
                    vy = 0f
                }
            }
            handler.postDelayed(this, 16) // ~60fps physics loop
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        startForeground(NOTIF_ID, buildNotification())

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = resources.displayMetrics
        screenW = dm.widthPixels
        screenH = dm.heightPixels

        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_pet, null)
        ivPet = overlayView.findViewById(R.id.ivPet)
        tvBubble = overlayView.findViewById(R.id.tvBubble)
        menuBar = overlayView.findViewById(R.id.menuBar)
        btnLock = overlayView.findViewById(R.id.btnLock)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW * 0.52f).roundToInt()
            y = (screenH * 0.55f).roundToInt()
        }

        applyConfig()
        setupTouchListener()
        setupMenuButtons()

        windowManager.addView(overlayView, layoutParams)
        showBubble("本哈基米上线！戳我、双击喂水、甩飞撞墙都可以哦~", 4200)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        updateSensorRegistration()

        handler.postDelayed(breathRunnable, 1200)
        handler.postDelayed(physicsRunnable, 16)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_CONFIG -> {
                applyConfig()
                updateSensorRegistration()
            }
        }
        return START_STICKY
    }

    private fun applyConfig() {
        val sizeDp = PetPrefs.getSizeDp(this)
        val lp = ivPet.layoutParams
        lp.width = dp2px(sizeDp)
        lp.height = dp2px((sizeDp * 4f / 3f).roundToInt())
        ivPet.layoutParams = lp

        val alphaPct = PetPrefs.getAlphaPercent(this)
        ivPet.alpha = (alphaPct / 100f).coerceIn(0.4f, 1.0f)
    }

    private fun updateSensorRegistration() {
        sensorManager?.unregisterListener(this)
        if (PetPrefs.isGravityEnabled(this) && accelerometer != null) {
            sensorManager?.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
        } else {
            gx = 0f
            gy = 0f
        }
    }

    private fun setupTouchListener() {
        var downRawX = 0f
        var downRawY = 0f
        var startWinX = 0
        var startWinY = 0
        var hasMoved = false
        var lastTapTime = 0L
        var velocityTracker: VelocityTracker? = null

        ivPet.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startWinX = layoutParams.x
                    startWinY = layoutParams.y
                    hasMoved = false
                    isDragging = true
                    vx = 0f
                    vy = 0f

                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain()
                    velocityTracker?.addMovement(event)

                    longPressRunnable?.let { handler.removeCallbacks(it) }
                    longPressRunnable = Runnable {
                        if (!hasMoved) {
                            isMenuVisible = !isMenuVisible
                            menuBar.visibility = if (isMenuVisible) View.VISIBLE else View.GONE
                            vibrateShort()
                        }
                    }
                    handler.postDelayed(longPressRunnable!!, 600)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > 14f || abs(dy) > 14f) {
                        hasMoved = true
                        longPressRunnable?.let { handler.removeCallbacks(it) }
                        if (!isLocked) {
                            layoutParams.x = (startWinX + dx).roundToInt()
                            layoutParams.y = (startWinY + dy).roundToInt()
                            try {
                                windowManager.updateViewLayout(overlayView, layoutParams)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    longPressRunnable?.let { handler.removeCallbacks(it) }

                    if (hasMoved && !isLocked && PetPrefs.isBounceEnabled(this)) {
                        velocityTracker?.computeCurrentVelocity(16, 120f)
                        val velX = velocityTracker?.xVelocity ?: 0f
                        val velY = velocityTracker?.yVelocity ?: 0f
                        if (abs(velX) > 6f || abs(velY) > 6f) {
                            vx = velX * 1.15f
                            vy = velY * 1.15f
                            setPose(R.drawable.hakimi_shy, 2400)
                            showBubble(throwLines.random(), 2400)
                        }
                    } else if (!hasMoved) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 300) {
                            lastTapTime = 0L
                            playBounceAnim()
                            setPose(R.drawable.hakimi_happy, 4200)
                            showBubble(feedLines.random(), 3600)
                        } else {
                            lastTapTime = now
                            val ratioY = event.y / v.height.coerceAtLeast(1)
                            playBounceAnim()
                            when {
                                ratioY < 0.30f -> {
                                    setPose(R.drawable.hakimi_happy, 3500)
                                    showBubble(headLines.random(), 3200)
                                }
                                ratioY < 0.65f -> {
                                    setPose(R.drawable.hakimi_shy, 3500)
                                    showBubble(bodyLines.random(), 3200)
                                }
                                else -> {
                                    setPose(R.drawable.hakimi_shy, 3800)
                                    showBubble(legLines.random(), 3500)
                                }
                            }
                        }
                    }

                    velocityTracker?.recycle()
                    velocityTracker = null
                    true
                }

                else -> false
            }
        }
    }

    private fun setupMenuButtons() {
        overlayView.findViewById<TextView>(R.id.btnSmall).setOnClickListener {
            val next = (PetPrefs.getSizeDp(this) - 20).coerceAtLeast(90)
            PetPrefs.setSizeDp(this, next)
            applyConfig()
        }
        overlayView.findViewById<TextView>(R.id.btnBig).setOnClickListener {
            val next = (PetPrefs.getSizeDp(this) + 20).coerceAtMost(270)
            PetPrefs.setSizeDp(this, next)
            applyConfig()
        }
        btnLock.setOnClickListener {
            isLocked = !isLocked
            btnLock.text = if (isLocked) "解锁" else "锁定"
            showBubble(
                if (isLocked) "已锁定位置，不怕误拖走我啦~" else "解锁啦，可以随便拎我甩飞~",
                2200
            )
        }
        overlayView.findViewById<TextView>(R.id.btnClose).setOnClickListener {
            stopSelf()
        }
    }

    private fun setPose(drawableRes: Int, holdMs: Long) {
        resetPoseRunnable?.let { handler.removeCallbacks(it) }
        ivPet.setImageResource(drawableRes)
        if (drawableRes != R.drawable.hakimi_idle) {
            resetPoseRunnable = Runnable {
                ivPet.setImageResource(R.drawable.hakimi_idle)
            }
            handler.postDelayed(resetPoseRunnable!!, holdMs)
        }
    }

    private fun showBubble(text: String, durationMs: Long) {
        hideBubbleRunnable?.let { handler.removeCallbacks(it) }
        tvBubble.text = text
        tvBubble.visibility = View.VISIBLE
        hideBubbleRunnable = Runnable {
            tvBubble.visibility = View.GONE
        }
        handler.postDelayed(hideBubbleRunnable!!, durationMs)
    }

    private fun playBounceAnim() {
        ivPet.animate().cancel()
        ivPet.animate()
            .scaleX(1.08f).scaleY(0.91f).setDuration(85)
            .withEndAction {
                ivPet.animate()
                    .scaleX(0.96f).scaleY(1.05f).setDuration(100)
                    .withEndAction {
                        ivPet.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                    }.start()
            }.start()
    }

    private fun vibrateShort() {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(25)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_ACCELEROMETER) {
            // Tilt phone -> slide Hakimi
            gx = -event.values[0]
            gy = event.values[1] - 3.5f
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "哈基米桌宠后台运行",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, PetOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("哈基米桌宠运行中")
            .setContentText("点击打开设置，长按桌宠可锁定或关闭")
            .setContentIntent(openAppIntent)
            .addAction(0, "关闭桌宠", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun dp2px(dp: Int): Int =
        (dp * resources.displayMetrics.density).roundToInt()

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        sensorManager?.unregisterListener(this)
        try {
            windowManager.removeView(overlayView)
        } catch (_: Exception) {
        }
    }
}
