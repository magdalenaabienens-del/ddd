package com.hakimi.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimationDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Environment
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class LocalPack(
    val id: String,
    val title: String,
    val folder: File?,
    val isBuiltin: Boolean,
    val headLines: List<String>,
    val bodyLines: List<String>,
    val feetLines: List<String>,
    val rubLines: List<String>,
    val burstLines: List<String>,
    val dragLines: List<String>,
    val danceLines: List<String>,
    val sleepLines: List<String>,
    val dressLine: String
)

class LocalPackManager(private val context: Context) {

    private val prefs = context.getSharedPreferences("hakimi_local_v4", Context.MODE_PRIVATE)
    private var mediaPlayer: MediaPlayer? = null
    private val drawableCache = mutableMapOf<String, Drawable>()
    private var lastVoiceTime: Long = 0L

    val packs = mutableListOf<LocalPack>()
    var currentIndex: Int = 0
        private set

    var isMuted: Boolean = false
        set(value) {
            field = value
            prefs.edit().putBoolean("muted", value).apply()
            if (value) stopVoice()
        }

    private val builtinIdleId: Int
    private val builtinHappyId: Int
    private val builtinShyId: Int

    private val allPoses = listOf(
        "idle", "walk", "sleep", "peek", "happy",
        "tease", "shy", "rub", "burst", "drag", "dance"
    )

    init {
        isMuted = prefs.getBoolean("muted", false)
        builtinIdleId = findDrawable("hakimi_idle", "pet_idle", "ic_launcher_foreground")
            .takeIf { it != 0 } ?: android.R.drawable.sym_def_app_icon
        builtinHappyId = findDrawable("hakimi_happy", "pet_happy").takeIf { it != 0 } ?: builtinIdleId
        builtinShyId = findDrawable("hakimi_shy", "pet_shy").takeIf { it != 0 } ?: builtinIdleId

        scanPacks()
        val savedId = prefs.getString("current_pack_id", null)
        currentIndex = packs.indexOfFirst { it.id == savedId }.takeIf { it >= 0 } ?: 0
        loadCurrentPackDrawables()
    }

    private fun findDrawable(vararg names: String): Int {
        for (name in names) {
            val id = context.resources.getIdentifier(name, "drawable", context.packageName)
            if (id != 0) return id
        }
        return 0
    }

    fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    @Suppress("DEPRECATION")
    fun getPacksRootDir(): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloads, "HakimiPacks")
    }

    fun scanPacks(): Int {
        val currentId = packs.getOrNull(currentIndex)?.id
        packs.clear()

        packs.add(
            LocalPack(
                id = "builtin_star",
                title = "星空黑纱猫娘（内置默认）",
                folder = null,
                isBuiltin = true,
                headLines = listOf("呼噜呼噜…摸猫耳的手法好舒服呀~", "嗯唔…耳朵很敏感，再多揉两下嘛~"),
                bodyLines = listOf("呀！别老戳我呀，好痒的！", "哼，想逗本哈基米开心就直说嘛~"),
                feetLines = listOf("呜哇！别拉人家裙角和袜子啦！", "再戳下去本猫就要炸毛了哦！"),
                rubLines = listOf("呼噜噜…这样来回顺毛好舒服呀~", "别停嘛，再多揉几下~"),
                burstLines = listOf("呀啊——连点太快啦，人家头晕眼花要破防了！", "停停停！本哈基米投降啦，饶了我吧~"),
                dragLines = listOf("咿呀！别拎着我到处晃呀！", "快放我下来啦，晕车了！"),
                danceLines = listOf("专属小舞蹈开始啦，眼睛不许移开哦~", "摇得好看吗？记得给我鼓掌呀~"),
                sleepLines = listOf("Zzz…好久不理我，先打个盹啦…", "呼噜…Zzz…"),
                dressLine = "换回星空黑纱啦，今天也要多陪我玩哦~"
            )
        )

        if (hasStoragePermission()) {
            val root = getPacksRootDir()
            if (!root.exists()) root.mkdirs()

            val subDirs = root.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase() }
                ?: emptyList()

            for (dir in subDirs) {
                if (hasAnyVisualAsset(dir)) {
                    packs.add(parsePackFolder(dir))
                }
            }
        }

        currentIndex = packs.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: 0
        loadCurrentPackDrawables()
        return packs.size
    }

    private fun hasAnyVisualAsset(dir: File): Boolean {
        val exts = setOf("webp", "gif", "png", "jpg", "jpeg")
        return dir.listFiles()?.any { it.isFile && it.extension.lowercase() in exts } == true
    }

    private fun parsePackFolder(dir: File): LocalPack {
        val defaultHead = listOf("呼噜…摸摸头好舒服呀~", "嗯唔…再多揉揉猫耳嘛~")
        val defaultBody = listOf("呀！手指怎么又往这边戳呀~", "好痒呀，别一直逗人家嘛！")
        val defaultFeet = listOf("讨厌…别老扯人家袜子和裙摆啦~", "再戳就要踩你一脚了哦！")
        val defaultRub = listOf("嗯唔…这样来回顺毛好舒服呀~", "呼噜呼噜…别停，继续揉嘛~")
        val defaultBurst = listOf("呀啊——连点太快啦，人家彻底投降啦！", "晕乎乎的啦，慢一点嘛！")
        val defaultDrag = listOf("咿呀！别拎着人家晃呀~", "快放人家下来啦！")
        val defaultDance = listOf("专场热舞开始啦，看仔细哦~", "换上新造型跳舞是不是更精神呀~")
        val defaultSleep = listOf("Zzz…快来叫醒人家嘛…", "呼噜噜…Zzz…")

        var title = dir.name
        var headLines = defaultHead
        var bodyLines = defaultBody
        var feetLines = defaultFeet
        var rubLines = defaultRub
        var burstLines = defaultBurst
        var dragLines = defaultDrag
        var danceLines = defaultDance
        var sleepLines = defaultSleep
        var dressLine = "已换上【${dir.name}】，这套好看吗~"

        val metaFile = File(dir, "meta.json")
        if (metaFile.exists()) {
            try {
                val json = JSONObject(metaFile.readText(Charsets.UTF_8))
                title = json.optString("title", title).ifBlank { title }
                headLines = json.optStringList("headLines", defaultHead)
                bodyLines = json.optStringList("bodyLines", json.optStringList("chestLines", defaultBody))
                feetLines = json.optStringList("feetLines", json.optStringList("legsLines", defaultFeet))
                rubLines = json.optStringList("rubLines", defaultRub)
                burstLines = json.optStringList("burstLines", json.optStringList("climaxLines", defaultBurst))
                dragLines = json.optStringList("dragLines", defaultDrag)
                danceLines = json.optStringList("danceLines", defaultDance)
                sleepLines = json.optStringList("sleepLines", defaultSleep)
                dressLine = json.optString("dressLine", dressLine).ifBlank { dressLine }
            } catch (_: Exception) {
            }
        }

        return LocalPack(
            id = dir.name,
            title = title,
            folder = dir,
            isBuiltin = false,
            headLines = headLines,
            bodyLines = bodyLines,
            feetLines = feetLines,
            rubLines = rubLines,
            burstLines = burstLines,
            dragLines = dragLines,
            danceLines = danceLines,
            sleepLines = sleepLines,
            dressLine = dressLine
        )
    }

    private fun JSONObject.optStringList(key: String, fallback: List<String>): List<String> {
        val arr: JSONArray = optJSONArray(key) ?: return fallback
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val item = arr.optString(i).trim()
            if (item.isNotEmpty()) list.add(item)
        }
        return if (list.isEmpty()) fallback else list
    }

    fun currentPack(): LocalPack = packs[currentIndex]

    fun selectPack(index: Int): LocalPack {
        if (index in packs.indices) {
            currentIndex = index
            prefs.edit().putString("current_pack_id", currentPack().id).apply()
            loadCurrentPackDrawables()
            playEventVoice("dress")
        }
        return currentPack()
    }

    fun randomPack(): LocalPack {
        if (packs.size <= 1) return currentPack()
        val others = packs.indices.filter { it != currentIndex }
        return selectPack(others.random())
    }

    private fun loadCurrentPackDrawables() {
        drawableCache.values.forEach { (it as? Animatable)?.stop() }
        drawableCache.clear()

        val pack = currentPack()
        val dir = pack.folder
        if (!pack.isBuiltin && dir != null && dir.exists()) {
            for (pose in allPoses) {
                loadPoseDrawable(dir, pose)?.let { drawableCache[pose] = it }
            }
            if (!drawableCache.containsKey("idle")) {
                findAnyVisualFile(dir)?.let { f ->
                    decodeFileDrawable(f, 760)?.let { drawableCache["idle"] = it }
                }
            }
        }
    }

    private fun loadPoseDrawable(dir: File, pose: String): Drawable? {
        for (ext in listOf("webp", "gif")) {
            val f = File(dir, "$pose.$ext")
            if (f.exists()) {
                decodeFileDrawable(f, 720)?.let { return it }
            }
        }

        val regex = Regex("^${Regex.escape(pose)}_(\\d+)\\.(png|webp|jpg|jpeg)$", RegexOption.IGNORE_CASE)
        val frameFiles = dir.listFiles()
            ?.filter { it.isFile && regex.matches(it.name) }
            ?.sortedBy { regex.find(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            .orEmpty()

        if (frameFiles.size >= 2) {
            val anim = AnimationDrawable().apply { isOneShot = false }
            for (frame in frameFiles) {
                decodeSampledBitmap(frame, 680)?.let { bmp ->
                    anim.addFrame(BitmapDrawable(context.resources, bmp), 100)
                }
            }
            if (anim.numberOfFrames > 0) return anim
        } else if (frameFiles.size == 1) {
            decodeFileDrawable(frameFiles.first(), 760)?.let { return it }
        }

        for (ext in listOf("png", "jpg", "jpeg")) {
            val f = File(dir, "$pose.$ext")
            if (f.exists()) {
                decodeFileDrawable(f, 760)?.let { return it }
            }
        }
        return null
    }

    private fun decodeFileDrawable(file: File, maxDim: Int): Drawable? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    val maxSide = maxOf(w, h)
                    if (maxSide > maxDim) {
                        val scale = maxDim.toFloat() / maxSide
                        decoder.setTargetSize(
                            (w * scale).toInt().coerceAtLeast(1),
                            (h * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                decodeSampledBitmap(file, maxDim)?.let { BitmapDrawable(context.resources, it) }
            }
        } catch (_: Exception) {
            decodeSampledBitmap(file, maxDim)?.let { BitmapDrawable(context.resources, it) }
        }
    }

    private fun decodeSampledBitmap(file: File, maxDim: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            var sampleSize = 1
            while (opts.outWidth / sampleSize > maxDim || opts.outHeight / sampleSize > maxDim) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } catch (_: Exception) {
            null
        }
    }

    private fun findAnyVisualFile(dir: File): File? {
        val exts = setOf("webp", "gif", "png", "jpg", "jpeg")
        return dir.listFiles()?.firstOrNull { it.isFile && it.extension.lowercase() in exts }
    }

    fun getPoseDrawable(pose: String): Drawable? {
        return drawableCache[pose]
            ?: when (pose) {
                "rub", "tease", "burst", "drag" -> drawableCache["shy"]
                "dance" -> drawableCache["tease"] ?: drawableCache["happy"]
                "walk", "sleep", "peek" -> drawableCache["idle"]
                else -> null
            }
            ?: drawableCache["idle"]
    }

    fun getBuiltinDrawable(pose: String): Int {
        return when (pose) {
            "happy", "dance" -> builtinHappyId
            "tease", "shy", "rub", "burst", "drag" -> builtinShyId
            else -> builtinIdleId
        }
    }

    fun playEventVoice(event: String, minIntervalMs: Long = 0L) {
        if (isMuted) return
        val now = System.currentTimeMillis()
        if (minIntervalMs > 0L && now - lastVoiceTime < minIntervalMs) return

        val dir = currentPack().folder ?: return
        if (!dir.exists()) return

        val audioExts = setOf("mp3", "wav", "ogg", "m4a", "aac")
        val candidates = dir.listFiles()?.filter { f ->
            if (!f.isFile || f.extension.lowercase() !in audioExts) return@filter false
            val base = f.nameWithoutExtension.lowercase()
            base == event || base.startsWith("${event}_")
        }.orEmpty()

        if (candidates.isEmpty()) return
        lastVoiceTime = now
        val chosen = candidates.random()

        stopVoice()
        try {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(chosen.absolutePath)
                setOnCompletionListener { mp ->
                    mp.release()
                    if (mediaPlayer === mp) mediaPlayer = null
                }
                prepare()
                start()
            }
        } catch (_: Exception) {
            stopVoice()
        }
    }

    fun stopVoice() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }

    fun vibrate(mode: String) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (!vibrator.hasVibrator() || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val effect = when (mode) {
            "light" -> VibrationEffect.createOneShot(22, 75)
            "rub" -> VibrationEffect.createOneShot(28, 120)
            "bouncy" -> VibrationEffect.createWaveform(longArrayOf(0, 35, 45, 50), intArrayOf(0, 140, 0, 180), -1)
            "burst" -> VibrationEffect.createWaveform(
                longArrayOf(0, 60, 40, 80, 40, 120, 50, 160),
                intArrayOf(0, 160, 0, 210, 0, 255, 0, 255),
                -1
            )
            else -> VibrationEffect.createOneShot(30, 100)
        }
        vibrator.vibrate(effect)
    }

    fun release() {
        stopVoice()
        drawableCache.values.forEach { (it as? Animatable)?.stop() }
        drawableCache.clear()
    }
}
