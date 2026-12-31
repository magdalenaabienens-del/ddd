package com.hakimi.pet

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.view.animation.OvershootInterpolator
import android.widget.*
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class PetOverlayService : Service() {

    companion object {
        @Volatile
        var isRunning: Boolean = false
        const val ACTION_STOP = "com.hakimi.pet.ACTION_STOP"
        const val ACTION_UPDATE_CONFIG = "com.hakimi.pet.ACTION_UPDATE_CONFIG"
    }

    private lateinit var windowManager: WindowManager
    private lateinit var packManager: LocalPackManager
    private lateinit var rootLayout: FrameLayout
    private lateinit var petImage: ImageView
    private lateinit var bubbleText: TextView
    private lateinit var layoutParams: WindowManager.LayoutParams

    private var panelView: View? = null
    private val handler = Handler(Looper.getMainLooper())
    private var breathAnimator: ObjectAnimator? = null
    private var velocityTracker: VelocityTracker? = null

    private var petSizePx: Int = 460
    private var isLocked: Boolean = false
    private var isPatrolEnabled: Boolean = true
    private var isPeeking: Boolean = false
    private var currentPose: String = "idle"
    private var facingSign: Float = 1f

    private var comboCount: Int = 0
    private var lastTapTime: Long = 0L
    private var rubDistanceAccum: Float = 0f
    private var rubLevel: Int = 0
    private var isDragging: Boolean = false
    private var isRubbing: Boolean = false

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var flingVx = 0f
    private var flingVy = 0f
    private var isFlinging = false
    private var isWalking = false
    private var walkTargetX = 0

    private val resetIdleRunnable = Runnable {
        comboCount = 0
        rubLevel = 0
        isPeeking = false
        applyPose("idle")
        petImage.rotation = 0f
        bubbleText.visibility = View.GONE
        scheduleSleep()
    }

    private val sleepRunnable = Runnable {
        if (!isDragging && !isFlinging && !isPeeking && currentPose == "idle") {
            stopWalk()
            applyPose("sleep")
            packManager.playEventVoice("sleep")
            showBubble(packManager.currentPack().sleepLines.random())
        }
    }

    private val longPressRunnable = Runnable {
        if (!isDragging && !isRubbing) {
            packManager.vibrate("light")
            showControlPanel()
        }
    }

    private val patrolScheduler = object : Runnable {
        override fun run() {
            if (isPatrolEnabled && !isLocked && !isDragging && !isFlinging && !isPeeking && currentPose == "idle") {
                startRandomWalk()
            }
            handler.postDelayed(this, Random.nextLong(10000L, 18000L))
        }
    }

    private val walkStepRunnable = object : Runnable {
        override fun run() {
            if (!isWalking || isDragging || isLocked) {
                stopWalk()
                return
            }
            val diff = walkTargetX - layoutParams.x
            if (abs(diff) <= 8) {
                stopWalk()
                applyPose("idle")
                return
            }
            val step = if (diff > 0) 6 else -6
            layoutParams.x += step
            updateOverlaySafely()
            handler.postDelayed(this, 16L)
        }
    }

    private val flingStepRunnable = object : Runnable {
        override fun run() {
            if (!isFlinging) return
            val dm = resources.displayMetrics
            val maxX = (dm.widthPixels - petSizePx).coerceAtLeast(0)
            val maxY = (dm.heightPixels - (petSizePx * 1.45f).toInt()).coerceAtLeast(0)

            layoutParams.x += (flingVx * 0.016f).toInt()
            layoutParams.y += (flingVy * 0.016f).toInt()

            var bounced = false
            if (layoutParams.x < 0) {
                layoutParams.x = 0
                flingVx = abs(flingVx) * 0.72f
                bounced = true
            } else if (layoutParams.x > maxX) {
                layoutParams.x = maxX
                flingVx = -abs(flingVx) * 0.72f
                bounced = true
            }

            if (layoutParams.y < 60) {
                layoutParams.y = 60
                flingVy = abs(flingVy) * 0.72f
                bounced = true
            } else if (layoutParams.y > maxY) {
                layoutParams.y = maxY
                flingVy = -abs(flingVy) * 0.72f
                bounced = true
            }

            if (bounced) {
                packManager.vibrate("light")
                playBounceAnimation(1.12f, 0.88f)
            }

            flingVx *= 0.94f
            flingVy *= 0.94f
            petImage.rotation = (flingVx * 0.008f).coerceIn(-28f, 28f)
            updateOverlaySafely()

            if (hypot(flingVx.toDouble(), flingVy.toDouble()) < 80.0) {
                isFlinging = false
                ObjectAnimator.ofFloat(petImage, "rotation", petImage.rotation, 0f).apply {
                    duration = 280
                    interpolator = OvershootInterpolator(2f)
                    start()
                }
                scheduleResetIdle(1600L)
            } else {
                handler.postDelayed(this, 16L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_UPDATE_CONFIG && ::packManager.isInitialized) {
            packManager.scanPacks()
            applyPose("idle")
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        startKeepAliveForeground()
        packManager = LocalPackManager(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        initOverlayView()
        startBreathingAnimation()
        scheduleSleep()
        handler.postDelayed(patrolScheduler, 9000L)
    }

    private fun startKeepAliveForeground() {
        val channelId = "hakimi_pet_v4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "哈基米桌宠保活", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }.setContentTitle("哈基米动态桌宠运行中")
            .setContentText("长按 0.6 秒打开衣橱/动作点播 · 锁定位置后可来回顺毛揉搓")
            .setSmallIcon(android.R.drawable.star_on)
            .build()
        startForeground(1001, notif)
    }

    private fun getOverlayType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun initOverlayView() {
        rootLayout = FrameLayout(this)

        petImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(petSizePx, (petSizePx * 1.35f).toInt()).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                topMargin = 80
            }
        }
        applyPose("idle")

        val bubbleBg = GradientDrawable().apply {
            setColor(Color.parseColor("#EB241B35"))
            cornerRadius = 36f
            setStroke(2, Color.parseColor("#FF9CD2"))
        }

        bubbleText = TextView(this).apply {
            background = bubbleBg
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(26, 14, 26, 14)
            visibility = View.GONE
            maxWidth = 460
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            }
        }

        rootLayout.addView(petImage)
        rootLayout.addView(bubbleText)

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            getOverlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 220
            y = 700
        }

        setupTouchInteractions()
        windowManager.addView(rootLayout, layoutParams)
    }

    private fun applyPose(pose: String) {
        currentPose = pose
        (petImage.drawable as? Animatable)?.stop()

        val pack = packManager.currentPack()
        if (pack.isBuiltin) {
            petImage.setImageResource(packManager.getBuiltinDrawable(pose))
        } else {
            val drawable = packManager.getPoseDrawable(pose)
            if (drawable != null) {
                petImage.setImageDrawable(drawable)
                (drawable as? Animatable)?.start()
            } else {
                petImage.setImageResource(packManager.getBuiltinDrawable(pose))
            }
        }
    }

    private fun setFacing(faceRight: Boolean) {
        facingSign = if (faceRight) 1f else -1f
        petImage.scaleX = facingSign
    }

    private fun startRandomWalk() {
        val dm = resources.displayMetrics
        val maxX = (dm.widthPixels - petSizePx).coerceAtLeast(100)
        val target = Random.nextInt(30, maxX)
        if (abs(target - layoutParams.x) < 90) return

        walkTargetX = target
        setFacing(target > layoutParams.x)
        isWalking = true
        applyPose("walk")
        handler.post(walkStepRunnable)
    }

    private fun stopWalk() {
        isWalking = false
        handler.removeCallbacks(walkStepRunnable)
    }

    private fun stopFling() {
        isFlinging = false
        handler.removeCallbacks(flingStepRunnable)
    }

    private fun setupTouchInteractions() {
        petImage.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    stopWalk()
                    stopFling()
                    handler.removeCallbacks(sleepRunnable)
                    isDragging = false
                    isRubbing = false
                    rubDistanceAccum = 0f

                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY

                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }

                    handler.postDelayed(longPressRunnable, 600L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    val stepDist = hypot((event.rawX - lastTouchX).toDouble(), (event.rawY - lastTouchY).toDouble()).toFloat()

                    if (isLocked) {
                        if (abs(dx) > 16 || abs(dy) > 16) {
                            if (!isRubbing) {
                                isRubbing = true
                                handler.removeCallbacks(longPressRunnable)
                            }
                            rubDistanceAccum += stepDist
                            if (rubDistanceAccum >= 110f) {
                                rubDistanceAccum = 0f
                                handleRubTick()
                            }
                        }
                    } else if (abs(dx) > 18 || abs(dy) > 18) {
                        if (!isDragging) {
                            isDragging = true
                            isPeeking = false
                            handler.removeCallbacks(longPressRunnable)
                            applyPose("drag")
                            packManager.playEventVoice("drag")
                            showBubble(packManager.currentPack().dragLines.random())
                        }
                        layoutParams.x = initialX + dx.toInt()
                        layoutParams.y = initialY + dy.toInt()
                        updateOverlaySafely()

                        val vx = event.rawX - lastTouchX
                        petImage.rotation = (vx * 0.8f).coerceIn(-25f, 25f)
                    }

                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (isRubbing) {
                        isRubbing = false
                        scheduleResetIdle(2400L)
                    } else if (isDragging) {
                        isDragging = false
                        handleDragRelease()
                    } else {
                        if (isPeeking) {
                            popOutFromEdge()
                        } else {
                            handleZonedTap(event.y / v.height.coerceAtLeast(1))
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

    private fun handleDragRelease() {
        val dm = resources.displayMetrics
        velocityTracker?.computeCurrentVelocity(1000)
        val vx = velocityTracker?.xVelocity ?: 0f
        val vy = velocityTracker?.yVelocity ?: 0f

        if (layoutParams.x < -petSizePx * 0.28f) {
            layoutParams.x = (-petSizePx * 0.45f).toInt()
            petImage.rotation = 0f
            setFacing(true)
            isPeeking = true
            applyPose("peek")
            packManager.playEventVoice("peek")
            showBubble("先躲边上偷看你，点我就蹦出来哦~")
            updateOverlaySafely()
            handler.postDelayed({ bubbleText.visibility = View.GONE }, 2000L)
            return
        } else if (layoutParams.x > dm.widthPixels - petSizePx * 0.72f) {
            layoutParams.x = (dm.widthPixels - petSizePx * 0.55f).toInt()
            petImage.rotation = 0f
            setFacing(false)
            isPeeking = true
            applyPose("peek")
            packManager.playEventVoice("peek")
            showBubble("贴边乖乖看着你啦，随时点我出来~")
            updateOverlaySafely()
            handler.postDelayed({ bubbleText.visibility = View.GONE }, 2000L)
            return
        }

        if (hypot(vx.toDouble(), vy.toDouble()) > 950.0) {
            flingVx = vx.coerceIn(-3600f, 3600f)
            flingVy = vy.coerceIn(-3600f, 3600f)
            isFlinging = true
            handler.post(flingStepRunnable)
            return
        }

        ObjectAnimator.ofFloat(petImage, "rotation", petImage.rotation, 0f).apply {
            duration = 320
            interpolator = OvershootInterpolator(2.5f)
            start()
        }
        scheduleResetIdle(1800L)
    }

    private fun popOutFromEdge() {
        val dm = resources.displayMetrics
        isPeeking = false
        layoutParams.x = if (layoutParams.x < dm.widthPixels / 2) 60 else (dm.widthPixels - petSizePx - 60)
        updateOverlaySafely()
        applyPose("happy")
        playBounceAnimation(1.1f, 0.9f)
        packManager.playEventVoice("head")
        showBubble("我又蹦出来啦~")
        scheduleResetIdle(2000L)
    }

    private fun handleRubTick() {
        rubLevel++
        val pack = packManager.currentPack()
        if (rubLevel >= 8) {
            rubLevel = 0
            applyPose("burst")
            packManager.playEventVoice("burst", 1500L)
            packManager.vibrate("burst")
            playTrembleAnimation()
            showBubble(pack.burstLines.random())
            scheduleResetIdle(3500L)
        } else {
            if (currentPose != "rub") applyPose("rub")
            packManager.playEventVoice("rub", 1800L)
            packManager.vibrate("rub")
            playJiggleAnimation()
            showBubble(pack.rubLines.random())
            scheduleResetIdle(2400L)
        }
    }

    private fun handleZonedTap(ratioY: Float) {
        val now = System.currentTimeMillis()
        comboCount = if (now - lastTapTime < 1500L) comboCount + 1 else 1
        lastTapTime = now
        val pack = packManager.currentPack()

        if (comboCount >= 6) {
            applyPose("burst")
            packManager.playEventVoice("burst")
            packManager.vibrate("burst")
            playTrembleAnimation()
            showBubble(pack.burstLines.random())
            scheduleResetIdle(3600L)
            return
        }

        when {
            ratioY < 0.28f -> {
                applyPose("happy")
                packManager.playEventVoice("head")
                packManager.vibrate("light")
                playBounceAnimation(1.06f, 0.94f)
                showBubble(pack.headLines.random())
            }
            ratioY < 0.58f -> {
                applyPose("tease")
                packManager.playEventVoice("body")
                packManager.vibrate("bouncy")
                playJiggleAnimation()
                showBubble(pack.bodyLines.random())
            }
            else -> {
                applyPose("shy")
                packManager.playEventVoice("feet")
                packManager.vibrate("bouncy")
                playBounceAnimation(0.92f, 1.08f)
                showBubble(pack.feetLines.random())
            }
        }
        scheduleResetIdle(2600L)
    }

    private fun triggerManualAction(pose: String, voiceEvent: String, line: String, keepLoop: Boolean) {
        stopWalk()
        stopFling()
        handler.removeCallbacks(resetIdleRunnable)
        handler.removeCallbacks(sleepRunnable)
        applyPose(pose)
        packManager.playEventVoice(voiceEvent)
        if (pose == "burst") {
            packManager.vibrate("burst")
            playTrembleAnimation()
        } else {
            playJiggleAnimation()
        }
        showBubble(line)
        if (!keepLoop) {
            scheduleResetIdle(3800L)
        } else {
            handler.postDelayed({ bubbleText.visibility = View.GONE }, 2800L)
        }
    }

    private fun startBreathingAnimation() {
        breathAnimator = ObjectAnimator.ofFloat(petImage, "scaleY", 1f, 1.03f, 1f).apply {
            duration = 2400
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
    }

    private fun playBounceAnimation(sx: Float, sy: Float) {
        val animX = ObjectAnimator.ofFloat(petImage, "scaleX", facingSign, facingSign * sx, facingSign)
        val animY = ObjectAnimator.ofFloat(petImage, "scaleY", 1f, sy, 1f)
        AnimatorSet().apply {
            playTogether(animX, animY)
            duration = 280
            interpolator = OvershootInterpolator(2f)
            start()
        }
    }

    private fun playJiggleAnimation() {
        val sx = ObjectAnimator.ofFloat(
            petImage, "scaleX",
            facingSign, facingSign * 1.12f, facingSign * 0.93f, facingSign * 1.05f, facingSign
        )
        val sy = ObjectAnimator.ofFloat(petImage, "scaleY", 1f, 0.90f, 1.08f, 0.96f, 1f)
        val rot = ObjectAnimator.ofFloat(petImage, "rotation", 0f, -5f, 5f, -3f, 0f)
        AnimatorSet().apply {
            playTogether(sx, sy, rot)
            duration = 460
            start()
        }
    }

    private fun playTrembleAnimation() {
        val tx = ObjectAnimator.ofFloat(petImage, "translationX", 0f, -14f, 14f, -10f, 10f, -6f, 6f, 0f)
        val sy = ObjectAnimator.ofFloat(petImage, "scaleY", 1f, 0.92f, 1.05f, 0.94f, 1f)
        AnimatorSet().apply {
            playTogether(tx, sy)
            duration = 550
            start()
        }
    }

    private fun showBubble(text: String) {
        bubbleText.text = text
        bubbleText.visibility = View.VISIBLE
    }

    private fun scheduleResetIdle(delayMs: Long) {
        handler.removeCallbacks(resetIdleRunnable)
        handler.postDelayed(resetIdleRunnable, delayMs)
    }

    private fun scheduleSleep() {
        handler.removeCallbacks(sleepRunnable)
        handler.postDelayed(sleepRunnable, 45000L)
    }

    private fun updateOverlaySafely() {
        try {
            windowManager.updateViewLayout(rootLayout, layoutParams)
        } catch (_: Exception) {
        }
    }

    private fun showControlPanel() {
        dismissControlPanel()

        val dm = resources.displayMetrics
        val backdrop = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            setOnClickListener { dismissControlPanel() }
        }

        val cardBg = GradientDrawable().apply {
            setColor(Color.parseColor("#F51C1629"))
            cornerRadius = 42f
            setStroke(3, Color.parseColor("#FF8EC7"))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(34, 34, 34, 34)
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                (dm.widthPixels * 0.88f).toInt(),
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER }
        }

        val titleView = TextView(this).apply {
            text = "✨ 哈基米动态衣橱 (${packManager.packs.size} 套)"
            setTextColor(Color.parseColor("#FFB6D9"))
            textSize = 16f
            setPadding(0, 0, 0, 14)
        }
        card.addView(titleView)

        if (!packManager.hasStoragePermission()) {
            card.addView(makeButton("🔓 授权读取 Download/HakimiPacks 文件夹", "#D81B60") {
                dismissControlPanel()
                openAllFilesPermissionSettings()
            })
        }

        val actionLabel = TextView(this).apply {
            text = "🎬 动作点播（点一下立刻表演）："
            setTextColor(Color.parseColor("#D1C4E9"))
            textSize = 12f
            setPadding(0, 6, 0, 6)
        }
        card.addView(actionLabel)

        val pack = packManager.currentPack()
        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(makeRowButton("💃 热舞", "#AD1457") {
            dismissControlPanel()
            triggerManualAction("dance", "dance", pack.danceLines.random(), keepLoop = true)
        })
        actionRow.addView(makeRowButton("😘 卖萌", "#8E24AA") {
            dismissControlPanel()
            triggerManualAction("tease", "body", pack.bodyLines.random(), keepLoop = true)
        })
        actionRow.addView(makeRowButton("💥 破防", "#C2185B") {
            dismissControlPanel()
            triggerManualAction("burst", "burst", pack.burstLines.random(), keepLoop = false)
        })
        actionRow.addView(makeRowButton("😴 打盹", "#5E35B1") {
            dismissControlPanel()
            triggerManualAction("sleep", "sleep", pack.sleepLines.random(), keepLoop = true)
        })
        card.addView(actionRow)

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(makeRowButton("🎲 每日盲盒", "#7B1FA2") {
            val picked = packManager.randomPack()
            applyPose("idle")
            playJiggleAnimation()
            showBubble(picked.dressLine)
            scheduleResetIdle(2800L)
            dismissControlPanel()
        })
        row1.addView(makeRowButton("🔄 刷新套装", "#3949AB") {
            val count = packManager.scanPacks()
            applyPose("idle")
            showBubble("刷新完毕！已加载 $count 套造型与语音~")
            scheduleResetIdle(2500L)
            showControlPanel()
        })
        card.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(makeRowButton(if (isPatrolEnabled) "🚶 巡逻开" else "🛑 巡逻关", "#4527A0") {
            isPatrolEnabled = !isPatrolEnabled
            if (!isPatrolEnabled) stopWalk()
            showControlPanel()
        })
        row2.addView(makeRowButton(if (isLocked) "🤲 顺毛中(锁)" else "🔓 可拖动", "#4527A0") {
            isLocked = !isLocked
            if (isLocked) {
                stopWalk()
                showBubble("已锁定！直接用手指在我身上来回顺毛揉搓吧~")
                scheduleResetIdle(2500L)
            }
            showControlPanel()
        })
        row2.addView(makeRowButton(if (packManager.isMuted) "🔇 静音" else "🔊 声音开", "#4527A0") {
            packManager.isMuted = !packManager.isMuted
            showControlPanel()
        })
        card.addView(row2)

        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row3.addView(makeRowButton("➕ 放大", "#37474F") { resizePet(70) })
        row3.addView(makeRowButton("➖ 缩小", "#37474F") { resizePet(-70) })
        row3.addView(makeRowButton("❌ 关闭", "#B71C1C") {
            dismissControlPanel()
            stopSelf()
        })
        card.addView(row3)

        val listLabel = TextView(this).apply {
            text = "👗 套装图鉴（同步切换造型、动图、声线与台词）："
            setTextColor(Color.parseColor("#D1C4E9"))
            textSize = 12f
            setPadding(0, 14, 0, 8)
        }
        card.addView(listLabel)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (dm.heightPixels * 0.32f).toInt()
            )
        }

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        packManager.packs.forEachIndexed { idx, p ->
            val isSelected = idx == packManager.currentIndex
            listContainer.addView(
                makeButton(
                    text = (if (isSelected) "▶ " else "${idx + 1}. ") + p.title,
                    bgHex = if (isSelected) "#AD1457" else "#2D2542"
                ) {
                    val chosen = packManager.selectPack(idx)
                    applyPose("idle")
                    playJiggleAnimation()
                    showBubble(chosen.dressLine)
                    scheduleResetIdle(2800L)
                    dismissControlPanel()
                }
            )
        }
        scrollView.addView(listContainer)
        card.addView(scrollView)

        val closeHint = TextView(this).apply {
            text = "支持透明 .webp/.gif 动图与序列帧 · 点空白处关闭"
            setTextColor(Color.parseColor("#9E9E9E"))
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, 14, 0, 0)
        }
        card.addView(closeHint)

        backdrop.addView(card)

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            getOverlayType(),
            0,
            PixelFormat.TRANSLUCENT
        )
        panelView = backdrop
        windowManager.addView(backdrop, panelParams)
    }

    private fun dismissControlPanel() {
        panelView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        panelView = null
    }

    private fun makeButton(text: String, bgHex: String, onClick: () -> Unit): TextView {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = 20f
        }
        return TextView(this).apply {
            this.text = text
            background = bg
            setTextColor(Color.WHITE)
            textSize = 12.5f
            gravity = Gravity.CENTER
            setPadding(16, 18, 16, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 6, 0, 6) }
            setOnClickListener { onClick() }
        }
    }

    private fun makeRowButton(text: String, bgHex: String, onClick: () -> Unit): TextView {
        return makeButton(text, bgHex, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { setMargins(5, 6, 5, 6) }
        }
    }

    private fun openAllFilesPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        }
    }

    private fun resizePet(deltaPx: Int) {
        petSizePx = (petSizePx + deltaPx).coerceIn(260, 860)
        petImage.layoutParams = (petImage.layoutParams as FrameLayout.LayoutParams).apply {
            width = petSizePx
            height = (petSizePx * 1.35f).toInt()
        }
        petImage.requestLayout()
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        dismissControlPanel()
        stopWalk()
        stopFling()
        breathAnimator?.cancel()
        handler.removeCallbacksAndMessages(null)
        velocityTracker?.recycle()
        packManager.release()
        if (::rootLayout.isInitialized) {
            try {
                windowManager.removeView(rootLayout)
            } catch (_: Exception) {
            }
        }
    }
}
