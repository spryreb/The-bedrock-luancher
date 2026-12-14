package com.example.bedrocklauncher
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*

class MainActivity : Activity() {
    private lateinit var homeView: View
    private lateinit var aboutView: View
    private lateinit var loading: View
    private lateinit var input: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF14161A.toInt()) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        // ---- Sidebar with tabs ----
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(0xFF1C1F24.toInt())
            setPadding(dp(12), dp(20), dp(12), dp(12))
        }
        side.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) },
            LinearLayout.LayoutParams(dp(64), dp(64)))
        side.addView(tab("Home") { show(homeView) })
        side.addView(tab("About") { show(aboutView) })

        // ---- Home tab ----
        input = EditText(this).apply {
            setText("com.mojang.minecraftpe")
            hint = "Game package ID"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            isSingleLine = true
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = roundBg(0xFF2A2E35.toInt(), dp(10).toFloat())
        }
        val launchBtn = Button(this).apply {
            text = "Launch"
            setTextColor(Color.WHITE)
            isAllCaps = false
            textSize = 18f
            background = roundBg(0xFFCC1F1F.toInt(), dp(10).toFloat())
            setOnClickListener { launch() }
        }
        homeView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(TextView(context).apply {
                text = "Spry CLIENT BE"; textSize = 26f; setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(360), WRAP_CONTENT).apply { bottomMargin = dp(20) })
            addView(input, LinearLayout.LayoutParams(dp(360), WRAP_CONTENT).apply { bottomMargin = dp(14) })
            addView(launchBtn, LinearLayout.LayoutParams(dp(360), dp(52)))
        }

        // ---- About tab ----
        aboutView = TextView(this).apply {
            text = "Enter the package ID of the game installed on this device and press Launch.\n" +
                    "Only apps installed on your phone are checked, never the Play Store."
            setTextColor(Color.LTGRAY); textSize = 16f; gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32)); visibility = View.GONE
        }

        val content = FrameLayout(this)
        content.addView(homeView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(aboutView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        row.addView(side, LinearLayout.LayoutParams(dp(170), MATCH_PARENT))
        row.addView(content, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        root.addView(row, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // ---- Loading screen ----
        loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xEE000000.toInt())
            isClickable = true
            visibility = View.GONE
            addView(ProgressBar(context))
            addView(TextView(context).apply {
                text = "Wait...\nScanning your device for the package ID"
                setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, 0)
            })
        }
        root.addView(loading, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(root)
    

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
}

    private fun tab(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 18f; setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(14), dp(8), dp(14))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) }
        background = roundBg(0xFF2A2E35.toInt(), dp(10).toFloat())
        setOnClickListener { onClick() }
    }

    private fun show(v: View) {
        homeView.visibility = if (v === homeView) View.VISIBLE else View.GONE
        aboutView.visibility = if (v === aboutView) View.VISIBLE else View.GONE
    }

    private fun launch() {
        val pkg = input.text.toString().trim()
        if (pkg.isEmpty()) { toast("Enter a package ID first"); return }

        if (!Settings.canDrawOverlays(this)) {
            toast("Allow \"Display over other apps\", then press Launch again")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }

        loading.visibility = View.VISIBLE
        Thread {
            Thread.sleep(1500) // short pause so the loading screen is visible
            // Checks ONLY the apps installed on this device
            val launchIntent = try {
                packageManager.getPackageInfo(pkg, 0)
                packageManager.getLaunchIntentForPackage(pkg)
            } catch (e: PackageManager.NameNotFoundException) {
                null
            }
            runOnUiThread {
                loading.visibility = View.GONE
                if (launchIntent == null) {
                    toast("\"$pkg\" is not installed on this device")
                } else {
                    startService(Intent(this, BubbleService::class.java))
                    startActivity(launchIntent)
                }
            }
        }.start()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
