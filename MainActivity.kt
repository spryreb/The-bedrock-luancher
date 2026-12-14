package com.example.bedrocklauncher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputType
import android.util.Patterns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    private lateinit var homeView: View
    private lateinit var aboutView: View
    private lateinit var filesView: View
    private lateinit var loading: View
    private lateinit var input: EditText
    private lateinit var accountBtn: View
    private lateinit var worldsList: LinearLayout
    private var pendingExport: World? = null

    private val REQ_TREE = 10
    private val REQ_IMPORT_WORLD = 11
    private val REQ_IMPORT_ADDON = 12
    private val REQ_EXPORT = 13

    private val prefs by lazy { getSharedPreferences("files", MODE_PRIVATE) }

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
        side.addView(tab("Files") { show(filesView); refreshWorlds() })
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

        // ---- Files tab ----
        filesView = buildFilesView()

        // ---- About tab ----
        aboutView = TextView(this).apply {
            text = "Enter the package ID of the game installed on this device and press Launch.\n" +
                    "Only apps installed on your phone are checked, never the Play Store."
            setTextColor(Color.LTGRAY); textSize = 16f; gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32)); visibility = View.GONE
        }

        val content = FrameLayout(this)
        content.addView(homeView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(filesView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(aboutView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Add Minecraft account button (top right, Home tab only)
        accountBtn = smallBtn("Add Minecraft account") { showAccountDialog() }.apply {
            layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, dp(40), Gravity.TOP or Gravity.END)
                .apply { setMargins(0, dp(12), dp(16), 0) }
        }
        content.addView(accountBtn)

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

    // ---------- UI helpers ----------
    private fun tab(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 18f; setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(12), dp(8), dp(12))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) }
        background = roundBg(0xFF2A2E35.toInt(), dp(10).toFloat())
        setOnClickListener { onClick() }
    }

    private fun label(t: String, size: Float) = TextView(this).apply {
        text = t; textSize = size; setTextColor(Color.WHITE)
    }

    private fun smallBtn(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(Color.WHITE); textSize = 13f
        background = roundBg(0xFFCC1F1F.toInt(), dp(8).toFloat())
        setPadding(dp(12), 0, dp(12), 0)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, dp(38)).apply { leftMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun show(v: View) {
        listOf(filesView, homeView, aboutView).forEach {
            it.visibility = if (it === v) View.VISIBLE else View.GONE
        }
        accountBtn.visibility = if (v === homeView) View.VISIBLE else View.GONE
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    private fun toastUi(msg: String) = runOnUiThread { toast(msg) }

    // ---------- Files tab ----------
    private fun buildFilesView(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label("My Worlds", 20f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(smallBtn("Folder") { pickTree() })
        header.addView(smallBtn("Import") { pickFile(REQ_IMPORT_WORLD) })
        col.addView(header)

        worldsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(worldsList)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(8), dp(4))
            background = roundBg(0xFF2A2E35.toInt(), dp(10).toFloat())
        }
        bar.addView(label("Mods", 18f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bar.addView(TextView(this).apply {
            text = "\u22EE"; textSize = 26f; setTextColor(Color.WHITE)
            setPadding(dp(14), dp(4), dp(14), dp(4))
            setOnClickListener { v ->
                PopupMenu(this@MainActivity, v).apply {
                    menu.add("Import addon")
                    setOnMenuItemClickListener { pickFile(REQ_IMPORT_ADDON); true }
                    show()
                }
            }
        })
        col.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })

        col.addView(TextView(this).apply {
            text = "Addons that add entities are blocked. Everything else is sent to the game to import."
            setTextColor(Color.GRAY); textSize = 13f
            setPadding(0, dp(8), 0, 0)
        })

        return ScrollView(this).apply { addView(col); visibility = View.GONE }
    }

    private fun refreshWorlds() {
        worldsList.removeAllViews()
        val tree = prefs.getString("tree", null)
        if (tree == null) {
            worldsList.addView(TextView(this).apply {
                text = "No worlds folder chosen yet. Tap Folder and pick the folder that holds your world folders."
                setTextColor(Color.GRAY); setPadding(0, dp(12), 0, dp(12))
            })
            return
        }
        Thread {
            try {
                val worlds = Files.listWorlds(this, Uri.parse(tree))
                runOnUiThread {
                    if (worlds.isEmpty()) {
                        worldsList.addView(TextView(this).apply {
                            text = "No worlds found in that folder."
                            setTextColor(Color.GRAY); setPadding(0, dp(12), 0, dp(12))
                        })
                    }
                    worlds.forEach { w ->
                        val r = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(6), 0, dp(6))
                        }
                        r.addView(label(w.name, 16f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        r.addView(smallBtn("Export") {
                            pendingExport = w
                            startActivityForResult(
                                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("application/octet-stream")
                                    .putExtra(Intent.EXTRA_TITLE, w.name + ".mcworld"),
                                REQ_EXPORT
                            )
                        })
                        worldsList.addView(r)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    worldsList.addView(TextView(this).apply {
                        text = "Can't read that folder. Android may be blocking it."
                        setTextColor(Color.GRAY); setPadding(0, dp(12), 0, dp(12))
                    })
                }
            }
        }.start()
    }

    private fun pickTree() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            ), REQ_TREE
        )
    }

    private fun pickFile(req: Int) {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), req
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_TREE -> {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                prefs.edit().putString("tree", uri.toString()).apply()
                refreshWorlds()
            }
            REQ_EXPORT -> {
                val w = pendingExport ?: return
                val tree = prefs.getString("tree", null) ?: return
                Thread {
                    try {
                        Files.exportWorld(this, Uri.parse(tree), w, uri)
                        toastUi("Exported \"${w.name}\"")
                    } catch (e: Exception) {
                        toastUi("Export failed: ${e.message}")
                    }
                }.start()
            }
            REQ_IMPORT_WORLD -> sendToMinecraft(uri)
            REQ_IMPORT_ADDON -> {
                Thread {
                    val blocked = try {
                        contentResolver.openInputStream(uri)?.use { Files.hasEntity(it) } ?: false
                    } catch (e: Exception) { false }
                    if (blocked) toastUi("Blocked: this addon adds entities.")
                    else sendToMinecraft(uri)
                }.start()
            }
        }
    }

    private fun displayName(uri: Uri): String {
        var name = "import.mcpack"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        return File(name).name
    }

    /** Copies the file and hands it to Minecraft, which does the actual import. */
    private fun sendToMinecraft(uri: Uri) {
        val pkg = input.text.toString().trim().ifEmpty { "com.mojang.minecraftpe" }
        Thread {
            try {
                val name = displayName(uri)
                val dir = File(cacheDir, "share").apply { mkdirs() }
                val out = File(dir, name)
                contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                val shareUri = Uri.parse("content://com.example.bedrocklauncher.share/" + Uri.encode(name))
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(shareUri, "*/*")
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread {
                    try { startActivity(intent) }
                    catch (e: ActivityNotFoundException) { toast("The game didn't accept this file.") }
                }
            } catch (e: Exception) {
                toastUi("Import failed: ${e.message}")
            }
        }.start()
    }

    // ---------- Minecraft account ----------
    private fun showAccountDialog() {
        val acc = getSharedPreferences("account", MODE_PRIVATE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        val email = EditText(this).apply {
            this.hint = "Gmail linked to your Xbox account"
            setText(acc.getString("email", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            isSingleLine = true
        }
        val uuid = EditText(this).apply {
            this.hint = "UUID"
            setText(acc.getString("uuid", ""))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
        }
        col.addView(email)
        col.addView(uuid)
        col.addView(TextView(this).apply {
            text = "Never type your password here. It is not needed."
            textSize = 12f
            setPadding(0, dp(10), 0, 0)
        })

        val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Add Minecraft account")
            .setView(col)
            .setPositiveButton("Save") { _, _ ->
                val e = email.text.toString().trim()
                val u = uuid.text.toString().trim()
                if (!Patterns.EMAIL_ADDRESS.matcher(e).matches()) {
                    toast("That email doesn't look right")
                } else if (u.isEmpty()) {
                    toast("Enter your UUID")
                } else {
                    acc.edit().putString("email", e).putString("uuid", u).apply()
                    GameHooks.fire("account_saved")
                    toast("Account saved")
                }
            }
            .setNegativeButton("Cancel", null)

        if (acc.contains("email")) {
            builder.setNeutralButton("Remove") { _, _ ->
                acc.edit().clear().apply()
                toast("Account removed")
            }
        }
        builder.show()
    }

    // ---------- Launch ----------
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
            Thread.sleep(1500)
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
                    GameHooks.fire("force_vibrant_visuals_optimized")
                    startService(Intent(this, BubbleService::class.java))
                    startActivity(launchIntent)
                }
            }
        }.start()
    }
}
