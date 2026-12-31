package com.hakimi.pet

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var btnTogglePet: Button
    private lateinit var switchBounce: Switch
    private lateinit var switchGravity: Switch
    private lateinit var seekSize: SeekBar
    private lateinit var tvSizeLabel: TextView
    private lateinit var seekAlpha: SeekBar
    private lateinit var tvAlphaLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnTogglePet = findViewById(R.id.btnTogglePet)
        switchBounce = findViewById(R.id.switchBounce)
        switchGravity = findViewById(R.id.switchGravity)
        seekSize = findViewById(R.id.seekSize)
        tvSizeLabel = findViewById(R.id.tvSizeLabel)
        seekAlpha = findViewById(R.id.seekAlpha)
        tvAlphaLabel = findViewById(R.id.tvAlphaLabel)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }

        // Load saved preferences
        switchBounce.isChecked = PetPrefs.isBounceEnabled(this)
        switchGravity.isChecked = PetPrefs.isGravityEnabled(this)

        val savedSize = PetPrefs.getSizeDp(this)
        seekSize.progress = (savedSize - 90).coerceIn(0, 180)
        tvSizeLabel.text = "桌宠大小：${savedSize}dp"

        val savedAlpha = PetPrefs.getAlphaPercent(this)
        seekAlpha.progress = (savedAlpha - 40).coerceIn(0, 60)
        tvAlphaLabel.text = "不透明度：${savedAlpha}%"

        switchBounce.setOnCheckedChangeListener { _, isChecked ->
            PetPrefs.setBounceEnabled(this, isChecked)
            notifyServiceConfigChanged()
        }

        switchGravity.setOnCheckedChangeListener { _, isChecked ->
            PetPrefs.setGravityEnabled(this, isChecked)
            notifyServiceConfigChanged()
        }

        seekSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val dp = 90 + progress
                tvSizeLabel.text = "桌宠大小：${dp}dp"
                PetPrefs.setSizeDp(this@MainActivity, dp)
                notifyServiceConfigChanged()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekAlpha.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 40 + progress
                tvAlphaLabel.text = "不透明度：${pct}%"
                PetPrefs.setAlphaPercent(this@MainActivity, pct)
                notifyServiceConfigChanged()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        btnTogglePet.setOnClickListener {
            if (PetOverlayService.isRunning) {
                stopService(Intent(this, PetOverlayService::class.java))
                updateToggleButton(false)
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "请先授予「显示在其他应用上层」悬浮窗权限", Toast.LENGTH_LONG).show()
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    val intent = Intent(this, PetOverlayService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(intent)
                    } else {
                        startService(intent)
                    }
                    updateToggleButton(true)
                    Toast.makeText(this, "哈基米已上线！退回桌面即可互动~", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateToggleButton(PetOverlayService.isRunning)
    }

    private fun updateToggleButton(running: Boolean) {
        btnTogglePet.text = if (running) "关闭哈基米桌宠" else "开启哈基米桌宠"
    }

    private fun notifyServiceConfigChanged() {
        if (PetOverlayService.isRunning) {
            val intent = Intent(this, PetOverlayService::class.java).apply {
                action = PetOverlayService.ACTION_UPDATE_CONFIG
            }
            startService(intent)
        }
    }
}
