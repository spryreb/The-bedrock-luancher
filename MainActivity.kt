package com.example.bedrocklauncher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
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
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var homeView: View
    private lateinit var aboutView: View
    private lateinit var filesView: View
    private lateinit var loading: View
    private lateinit var input: EditText
    private lateinit var accountBtn: View
    private lateinit var worldsList: LinearLayout
    private lateinit var replaysList: LinearLayout
    private var pendingExport: World? = null
    private var pendingReplay: Replay? = null

    private val REQ_TREE = 10
    private val REQ_IMPORT_WORLD = 11
    private val REQ_IMPORT_ADDON = 12
    private val REQ_EXPORT = 13
    private val REQ_EXPORT_REPLAY = 14
    private val REQ_EXPORT_BLENDER = 15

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
        side.addView(tab("Files") { show(filesView); refreshWorlds(); refreshReplays() })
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
            bounceOnPress()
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
        root.bounceText()

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::filesView.isInitialized && filesView.visibility == View.VISIBLE) refreshReplays()
    }

    // ---------- UI helpers ----------
    private fun tab(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 18f; setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(12), dp(8), dp(12))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) }
        background = roundBg(0xFF2A2E35.toInt(), dp(10).toFloat())
        bounceOnPress()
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
        bounceOnPress()
        setOnClickListener { onClick() }
    }

    private fun show(v: View) {
        listOf(filesView, homeView, aboutView).forEach {
            it.visibility = if (it === v) View.VISIBLE else View.GONE
        }
        accountBtn.visibility = if (v === homeView) View.VISIBLE else View.GONE
        v.slideFadeIn()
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

        col.addView(label("Replays", 20f),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })
        replaysList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(replaysList)

        return ScrollView(this).apply { addView(col); visibility = View.GONE }
    }

    private fun refreshReplays() {
        replaysList.removeAllViews()
        val replays = ReplayStore.list(this)
        if (replays.isEmpty()) {
            replaysList.addView(TextView(this).apply {
                text = "No replays yet. Turn on Replay mod in the bubble menu while you play."
                setTextColor(Color.GRAY); setPadding(0, dp(12), 0, dp(12))
            })
            replaysList.bounceText()
            return
        }
        replays.forEach { r ->
            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            rowView.addView(label(r.name + "  \u2022  " + fmtTime(r.durationMs), 16f),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            rowView.addView(smallBtn("Edit") {
                startActivity(Intent(this, ReplayEditorActivity::class.java).putExtra("id", r.id))
            })
            rowView.addView(smallBtn("Download") {
                pendingReplay = r
                startActivityForResult(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, r.name.replace(" ", "_").replace(":", "-") + ".json"),
                    REQ_EXPORT_REPLAY
                )
            })
            rowView.addView(smallBtn("Blender") {
                pendingReplay = r
                startActivityForResult(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/x-python")
                        .putExtra(Intent.EXTRA_TITLE, r.name.replace(" ", "_").replace(":", "-") + "_blender.py"),
                    REQ_EXPORT_BLENDER
                )
            })
            rowView.addView(smallBtn("Delete") {
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Delete replay?")
                    .setMessage(r.name)
                    .setPositiveButton("Delete") { _, _ ->
                        ReplayStore.delete(this, r.id)
                        refreshReplays()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
            replaysList.addView(rowView)
            rowView.bounceText()
        }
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
                        r.bounceText()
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
            REQ_EXPORT_REPLAY -> {
                val r = pendingReplay ?: return
                try {
                    ReplayStore.exportTo(this, r, uri)
                    toast("Replay downloaded")
                } catch (e: Exception) {
                    toast("Download failed: ${e.message}")
                }
            }
            REQ_EXPORT_BLENDER -> {
                val r = pendingReplay ?: return
                try {
                    BlenderExport.exportTo(this, r, uri)
                    toast("Saved. In Blender: Scripting > Open > Run Script")
                } catch (e: Exception) {
                    toast("Blender export failed: ${e.message}")
                }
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

    // ---------- Minecraft account (XUID lookup) ----------
    private fun showAccountDialog() {
        val acc = getSharedPreferences("account", MODE_PRIVATE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        val email = EditText(this).apply {
            hint = "Gmail linked to your Xbox account"
            setText(acc.getString("email", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            isSingleLine = true
        }
        val xuid = EditText(this).apply {
            hint = "XUID"
            setText(acc.getString("xuid", ""))
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
        }
        val result = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val enter = Button(this).apply {
            text = "Enter"; isAllCaps = false
            setOnClickListener { lookupXuid(xuid.text.toString().trim(), result) }
        }
        col.addView(email)
        col.addView(xuid)
        col.addView(enter)
        col.addView(result)
        col.addView(TextView(this).apply {
            text = "Never type your password here. It is not needed."
            textSize = 12f
            setPadding(0, dp(10), 0, 0)
        })

        val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Add Minecraft account")
            .setView(ScrollView(this).apply { addView(col) })
            .setPositiveButton("Save") { _, _ ->
                val e = email.text.toString().trim()
                val x = xuid.text.toString().trim()
                if (!Patterns.EMAIL_ADDRESS.matcher(e).matches()) {
                    toast("That email doesn't look right")
                } else if (x.isEmpty()) {
                    toast("Enter your XUID")
                } else {
                    acc.edit().putString("email", e).putString("xuid", x).apply()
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

    private fun lookupXuid(xuid: String, container: LinearLayout) {
        container.removeAllViews()
        if (xuid.isEmpty() || !xuid.all { it.isDigit() }) {
            container.addView(TextView(this).apply { text = "No user/players found :("; setTextColor(Color.RED) })
            return
        }
        container.addView(ProgressBar(this))
        Thread {
            val name = try {
                JSONObject(httpBytes("https://api.geysermc.org/v2/xbox/gamertag/$xuid").toString(Charsets.UTF_8))
                    .optString("gamertag", "")
            } catch (e: Exception) { "" }

            var face: Bitmap? = null
            try {
                val sk = JSONObject(httpBytes("https://api.geysermc.org/v2/skin/$xuid").toString(Charsets.UTF_8))
                val tid = sk.optString("texture_id", "")
                if (tid.isNotEmpty()) {
                    face = faceFromSkin(httpBytes("https://textures.minecraft.net/texture/$tid"))
                }
            } catch (e: Exception) {}

            if (name.isNotEmpty()) {
                getSharedPreferences("account", MODE_PRIVATE).edit().putString("gamertag", name).apply()
            }

            runOnUiThread {
                container.removeAllViews()
                if (name.isEmpty() && face == null) {
                    container.addView(TextView(this).apply {
                        text = "No user/players found :("; setTextColor(Color.RED)
                    })
                } else {
                    face?.let {
                        container.addView(ImageView(this).apply { setImageBitmap(it) },
                            LinearLayout.LayoutParams(dp(64), dp(64)))
                    }
                    container.addView(TextView(this).apply {
                        text = if (name.isEmpty()) "Unknown player" else name
                        textSize = 18f; setPadding(dp(12), 0, 0, 0)
                    })
                }
            }
        }.start()
    }

    private fun httpBytes(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        try {
            if (c.responseCode != 200) throw Exception("HTTP " + c.responseCode)
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    /** Crops the face (and hat layer) out of a skin texture and scales it up without smoothing. */
    private fun faceFromSkin(bytes: ByteArray): Bitmap? {
        val skin = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val s = skin.width / 64
        if (s < 1 || skin.height < 16 * s) return null
        val out = Bitmap.createBitmap(8 * s, 8 * s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(Bitmap.createBitmap(skin, 8 * s, 8 * s, 8 * s, 8 * s), 0f, 0f, null)
        c.drawBitmap(Bitmap.createBitmap(skin, 40 * s, 8 * s, 8 * s, 8 * s), 0f, 0f, null)
        return Bitmap.createScaledBitmap(out, dp(64), dp(64), false)
    }

    /** Builds the client resource pack and hands it to Minecraft, which imports it into its own folder. */
    private fun installClientPack(pkg: String): Boolean {
        return try {
            val file = ClientPack.build(this)
            val shareUri = Uri.parse("content://com.example.bedrocklauncher.share/" + Uri.encode(file.name))
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(shareUri, "*/*")
                setPackage(pkg)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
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
                    if (prefs.getInt("pack_version", 0) != ClientPack.VERSION && installClientPack(pkg)) {
                        // Minecraft opens and imports the client pack itself
                        prefs.edit().putInt("pack_version", ClientPack.VERSION).apply()
                        toast("Importing the Spry CLIENT BE pack. Turn it on in Settings > Global Resources.")
                    } else {
                        startActivity(launchIntent)
                    }
                }
            }
        }.start()
    }
}
