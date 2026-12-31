package com.family.monitor

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.family.monitor.config.PrefsManager
import com.family.monitor.data.MonitorDatabase
import com.family.monitor.services.BrowserAccessibilityService
import com.family.monitor.services.WhatsAppNotificationService
import com.family.monitor.sync.SyncScheduler
import com.family.monitor.util.EventFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var prefs: PrefsManager

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = PrefsManager(this)

        val baseUrl = findViewById<EditText>(R.id.baseUrl)
        val deviceId = findViewById<EditText>(R.id.deviceId)
        val deviceToken = findViewById<EditText>(R.id.deviceToken)
        baseUrl.setText(prefs.baseUrl)
        deviceId.setText(prefs.deviceId)
        deviceToken.setText(prefs.deviceToken)

        findViewById<Button>(R.id.saveButton).setOnClickListener {
            val url = baseUrl.text.toString().trim()
            if (!url.startsWith("https://")) {
                Toast.makeText(this, "Base URL must start with https://", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (deviceId.text.isBlank() || deviceToken.text.isBlank()) {
                Toast.makeText(this, "Device ID and token are required", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            prefs.baseUrl = url
            prefs.deviceId = deviceId.text.toString()
            prefs.deviceToken = deviceToken.text.toString()
            Toast.makeText(this, "Configuration saved", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.notificationSettingsButton).setOnClickListener {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }
        findViewById<Button>(R.id.accessibilitySettingsButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.batterySettingsButton).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                },
            )
        }
        findViewById<Button>(R.id.testEventButton).setOnClickListener {
            if (!prefs.isConfigured()) {
                Toast.makeText(this, "Save configuration first", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            CoroutineScope(Dispatchers.IO).launch {
                val event = EventFactory.create(
                    source = "heartbeat",
                    packageName = packageName,
                    title = "Test event",
                    content = "Android agent test",
                )
                MonitorDatabase.get(applicationContext).eventDao().insert(event)
                SyncScheduler.requestImmediate(applicationContext)
            }
            Toast.makeText(this, "Test event queued", Toast.LENGTH_SHORT).show()
        }

        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val notificationGranted = NotificationManagerCompat
            .getEnabledListenerPackages(this)
            .contains(packageName)
        findViewById<TextView>(R.id.notificationStatus).text =
            "Notification Access: " + if (notificationGranted) "Granted" else "Missing"

        val accessibilityEnabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )?.split(':')?.contains(
            ComponentName(this, BrowserAccessibilityService::class.java).flattenToString(),
        ) == true
        findViewById<TextView>(R.id.accessibilityStatus).text =
            "Accessibility Service: " + if (accessibilityEnabled) "Enabled" else "Disabled"

        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val unrestricted = powerManager.isIgnoringBatteryOptimizations(packageName)
        findViewById<TextView>(R.id.batteryStatus).text =
            "Battery Optimization: " + if (unrestricted) "Unrestricted" else "Restricted"

        val lastSync = prefs.lastSuccessfulSync
        val lastSyncText = if (lastSync == 0L) {
            "Never"
        } else {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(lastSync))
        }
        findViewById<TextView>(R.id.lastSyncStatus).text =
            "Last Successful Sync: $lastSyncText"
    }
}
