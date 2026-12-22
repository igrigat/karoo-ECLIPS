package io.github.igrigat.karooeclips

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Einstellungen: BLE-Berechtigungen erteilen, Akkukapazität und Kopplungscode festlegen.
 * Das Koppeln der Lampe läuft über Karoo → Sensoren → Hinzufügen.
 */
class MainActivity : Activity() {
    private lateinit var settings: Settings
    private lateinit var permissionText: TextView

    private val requiredPermissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val capacityInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(settings.capacityAh.toString())
        }
        val pairingInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(settings.pairingCode)
            hint = getString(R.string.pairing_code_hint)
        }
        val webhookInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(settings.webhookUrl)
            hint = "https://…"
        }
        // Webhook ist optional und standardmäßig aus: Erklärung und URL-Feld erst nach dem Einschalten zeigen,
        // damit die Einstellungen für die meisten Nutzer einfach bleiben.
        val webhookDetails = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.webhook_hint)
                setPadding(0, pad / 2, 0, pad / 2)
            })
            addView(TextView(this@MainActivity).apply { text = getString(R.string.webhook_label) })
            addView(webhookInput)
        }
        val webhookSwitch = Switch(this).apply {
            text = getString(R.string.webhook_enable)
            isChecked = settings.webhookEnabled
            setPadding(0, pad, 0, 0)
            setOnCheckedChangeListener { _, checked ->
                webhookDetails.visibility = if (checked) View.VISIBLE else View.GONE
            }
        }
        // Lange URL am Karoo zu tippen ist mühsam: per adb vorbelegen
        // (am start -n …/.MainActivity --es webhook_url <URL>), dann „Speichern“.
        intent?.getStringExtra(EXTRA_WEBHOOK_URL)?.let {
            webhookInput.setText(it)
            webhookSwitch.isChecked = true
        }
        webhookDetails.visibility = if (webhookSwitch.isChecked) View.VISIBLE else View.GONE
        permissionText = TextView(this)

        // ScrollView: Auf dem Karoo-Display passen nicht alle Felder auf eine Seite.
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                addView(TextView(this@MainActivity).apply {
                    text = getString(R.string.app_name)
                    textSize = 22f
                })
                addView(TextView(this@MainActivity).apply {
                    text = getString(R.string.pairing_hint)
                    setPadding(0, pad / 2, 0, pad)
                })
                addView(permissionText)
                addView(Button(this@MainActivity).apply {
                    text = getString(R.string.grant_permissions)
                    setOnClickListener { requestPermissions() }
                })
                addView(TextView(this@MainActivity).apply {
                    text = getString(R.string.capacity_label)
                    setPadding(0, pad, 0, 0)
                })
                addView(capacityInput)
                addView(TextView(this@MainActivity).apply {
                    text = getString(R.string.pairing_code_label)
                    setPadding(0, pad, 0, 0)
                })
                addView(pairingInput)
                addView(webhookSwitch)
                addView(webhookDetails)
                addView(Button(this@MainActivity).apply {
                    text = getString(R.string.save)
                    gravity = Gravity.CENTER
                    setOnClickListener {
                        val value = capacityInput.text.toString().replace(',', '.').toDoubleOrNull()
                        val url = webhookInput.text.toString().trim()
                        val urlOk = url.startsWith("https://") || url.startsWith("http://")
                        if (value == null || value <= 0.0 || value > 50.0) {
                            Toast.makeText(this@MainActivity, R.string.capacity_invalid, Toast.LENGTH_SHORT).show()
                        } else if (webhookSwitch.isChecked && !urlOk) {
                            Toast.makeText(this@MainActivity, R.string.webhook_invalid, Toast.LENGTH_SHORT).show()
                        } else {
                            settings.capacityAh = value
                            settings.pairingCode = pairingInput.text.toString()
                            settings.webhookEnabled = webhookSwitch.isChecked
                            settings.webhookUrl = url
                            Toast.makeText(this@MainActivity, R.string.saved, Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            })
        })
        requestPermissions()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionText()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePermissionText()
    }

    private fun missingPermissions() =
        requiredPermissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun requestPermissions() {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    private fun updatePermissionText() {
        permissionText.setText(
            if (missingPermissions().isEmpty()) R.string.permissions_ok else R.string.permissions_missing,
        )
    }

    companion object {
        const val EXTRA_WEBHOOK_URL = "webhook_url"
    }
}
