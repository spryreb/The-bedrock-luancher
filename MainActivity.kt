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
import android.os.Build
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
    private lateinit var shadersView: View
    private lateinit var shadersList: LinearLayout
    private lateinit var tiersInfo: TextView
    private lateinit var versionNote: TextView
    private lateinit var blurInfo: TextView
    private lateinit var blurToggle: PillToggle
    private lateinit var blurStrengthBtn: Button
    private var detectedGpu: String? = null
    private lateinit var loading: View
    private lateinit var input: EditText
    private lateinit var accountBtn: View
    private lateinit var worldsList: LinearLayout
    private lateinit var replaysList: LinearLayout
    private lateinit var replaySearch: EditText
    private lateinit var sortBtn: Button
    private var replayNewestFirst = true
    private var pendingExport: World? = null
    private var pendingReplay: Replay? = null

    private val REQ_TREE = 10
    private val REQ_IMPORT_WORLD = 11
    private val REQ_IMPORT_ADDON = 12
    private val REQ_EXPORT = 13
    private val REQ_EXPORT_REPLAY = 14
    private val REQ_EXPORT_BLENDER = 15
    private val REQ_IMPORT_PLAYBACK = 16
    private val REQ_IMPORT_CAMPATH = 17
    private val REQ_IMPORT_SHADER = 18
    private val REQ_BT_FOLDER = 20
    private val SUPPORTED_MC = "1.26.71.1"
    private val REQ_TIERS_FOLDER = 19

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
        side.addView(tab("Shaders") { show(shadersView); refreshShaders() })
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
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { updateVersionNote() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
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
            addView(TextView(context).apply {
                textSize = 13f; gravity = Gravity.CENTER
            }.also { versionNote = it }, LinearLayout.LayoutParams(dp(360), WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        // ---- Files tab ----
        filesView = buildFilesView()
        shadersView = buildShadersView()

        // ---- About tab ----
        aboutView = TextView(this).apply {
            text = "Spry CLIENT BE " + appVersion() + "\nBuilt for Minecraft Bedrock " + SUPPORTED_MC + "\n\n" +
                    "Enter the package ID of the game installed on this device and press Launch.\n" +
                    "Only apps installed on your phone are checked, never the Play Store."
            setTextColor(Color.LTGRAY); textSize = 16f; gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32)); visibility = View.GONE
        }

        val content = FrameLayout(this)
        content.addView(homeView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(filesView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(shadersView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(aboutView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Add Minecraft account button (top right, Home tab only)
        accountBtn = smallBtn("Add Minecraft account") { showAccountDialog() }.apply {
            layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, dp(40), Gravity.TOP or Gravity.END)
                .apply { setMargins(0, dp(12), dp(16), 0) }
        }
        content.addView(accountBtn)

        val sideScroll = ScrollView(this).apply {
            setBackgroundColor(0xFF1C1F24.toInt())
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            scrollBarSize = dp(4)
            if (Build.VERSION.SDK_INT >= 29) {
                verticalScrollbarThumbDrawable = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFFCC1F1F.toInt())
                    cornerRadius = dp(2).toFloat()
                    setSize(dp(4), dp(40))
                }
            }
            addView(side)
        }
        row.addView(sideScroll, LinearLayout.LayoutParams(dp(170), MATCH_PARENT))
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

        askAudioPermission()
    }

    override fun onResume() {
        super.onResume()
        if (::filesView.isInitialized && filesView.visibility == View.VISIBLE) refreshReplays()
        updateVersionNote()
    }

    // ---------- permissions ----------
    private fun micGranted() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Asks for the microphone (and notifications on Android 13+) if they have not been allowed yet. */
    private fun askAudioPermission() {
        val missing = mutableListOf<String>()
        if (!micGranted()) missing.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    private fun startBubble() {
        val i = Intent(this, BubbleService::class.java)
        if (micGranted() && Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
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
        listOf(filesView, shadersView, homeView, aboutView).forEach {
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

        val replayHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        replayHeader.addView(label("Replays", 20f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        replayHeader.addView(smallBtn("Import replay") { pickFile(REQ_IMPORT_PLAYBACK) })
        col.addView(replayHeader, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })
        replaySearch = EditText(this).apply {
            hint = "Search replays"
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            isSingleLine = true
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundBg(0xFF2A2E35.toInt(), dp(10).toFloat())
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { refreshReplays() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        sortBtn = smallBtn("Newest") {
            replayNewestFirst = !replayNewestFirst
            sortBtn.text = if (replayNewestFirst) "Newest" else "Oldest"
            refreshReplays()
        }
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tools.addView(replaySearch, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        tools.addView(sortBtn)
        tools.addView(smallBtn("Refresh") { refreshReplays() })
        col.addView(tools, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        replaysList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(replaysList)

        return ScrollView(this).apply { addView(col); visibility = View.GONE }
    }

    private fun refreshReplays() {
        replaysList.removeAllViews()
        val q = replaySearch.text.toString().trim()
        var replays = ReplayStore.list(this)
        if (q.isNotEmpty()) {
            replays = replays.filter { r ->
                r.name.contains(q, ignoreCase = true) || r.tracks.any { it.player.contains(q, ignoreCase = true) }
            }
        }
        replays = if (replayNewestFirst) replays.sortedByDescending { it.createdAt } else replays.sortedBy { it.createdAt }

        if (replays.isEmpty()) {
            replaysList.addView(TextView(this).apply {
                text = if (q.isEmpty()) "No replays yet. Record with the Replay Recorder module in BedrockTools, then tap Import replay."
                else "No replays match \"$q\"."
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
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(label(r.name, 16f))
            names.addView(TextView(this).apply {
                text = if (r.source == "playback")
                    "Playback  \u2022  " + fmtTime(r.durationMs) + "  \u2022  " + r.worldName + "  \u2022  " + r.gameVersion
                else
                    fmtTime(r.durationMs) + "  \u2022  " + r.tracks.count { !it.player.startsWith("mob_") } + " players  \u2022  " +
                            java.text.DateFormat.getDateInstance().format(java.util.Date(r.createdAt))
                setTextColor(Color.GRAY); textSize = 12f
            })
            if (r.thumbnail) {
                val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
                val bmp = android.graphics.BitmapFactory.decodeFile(ReplayStore.thumbFile(this, r.id).path, opts)
                if (bmp != null) {
                    rowView.addView(
                        ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP },
                        LinearLayout.LayoutParams(dp(64), dp(40)).apply { rightMargin = dp(10) }
                    )
                }
            }
            rowView.addView(names, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            rowView.addView(smallBtn("Edit") {
                startActivity(Intent(this, ReplayEditorActivity::class.java).putExtra("id", r.id))
            })
            rowView.addView(smallBtn("\u22EE") { }.also { btn ->
                btn.setOnClickListener { v ->
                    PopupMenu(this, v).apply {
                        menu.add(0, 1, 0, "Info & rename")
                        menu.add(0, 2, 1, "Download")
                        menu.add(0, 3, 2, "Export to Blender")
                        menu.add(0, 4, 3, "Delete")
                        menu.add(0, 5, 4, "Import camera path (.json)")
                        setOnMenuItemClickListener { item ->
                            when (item.itemId) {
                                1 -> showReplayInfo(r)
                                2 -> downloadReplay(r)
                                3 -> exportBlender(r)
                                4 -> confirmDeleteReplay(r)
                                5 -> { pendingReplay = r; pickFile(REQ_IMPORT_CAMPATH) }
                            }
                            true
                        }
                        show()
                    }
                }
            })
            replaysList.addView(rowView)
            rowView.bounceText()
        }
    }

    private fun safeFileName(r: Replay) = r.name.replace(" ", "_").replace(":", "-")

    private fun downloadReplay(r: Replay) {
        pendingReplay = r
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (r.source == "playback") "application/octet-stream" else "application/json")
                .putExtra(Intent.EXTRA_TITLE, safeFileName(r) + (if (r.source == "playback") ".playback" else ".json")),
            REQ_EXPORT_REPLAY
        )
    }

    private fun exportBlender(r: Replay) {
        pendingReplay = r
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/x-python")
                .putExtra(Intent.EXTRA_TITLE, safeFileName(r) + "_blender.py"),
            REQ_EXPORT_BLENDER
        )
    }

    private fun confirmDeleteReplay(r: Replay) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Delete replay?")
            .setMessage(r.name)
            .setPositiveButton("Delete") { _, _ ->
                ReplayStore.delete(this, r.id)
                refreshReplays()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Replay settings like the docs describe: metadata plus rename. */
    private fun showReplayInfo(r: Replay) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        val name = EditText(this).apply { setText(r.name); isSingleLine = true }
        val size = ReplayStore.sizeOf(this, r.id)
        val info = TextView(this).apply {
            text = "Recorded: " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(r.createdAt)) + "\n" +
                    "Length: " + fmtTime(r.durationMs) + "\n" +
                    "File: " + r.id + ".json (" + String.format("%.1f KB", size / 1024.0) + ")\n" +
                    "Players: " + r.tracks.count { !it.player.startsWith("mob_") } + "   Mobs: " + r.tracks.count { it.player.startsWith("mob_") } + "   Blocks: " + r.blocks.size + "\n" +
                    "Resource pack changes: " + r.packEvents.size + "   Voice events: " + r.voiceEvents.size +
                    (if (r.source == "playback")
                        "\n\nPlayback replay made on a PC\nWorld: " + r.worldName +
                                "\nGame version: " + r.gameVersion +
                                "\nOriginal file: " + r.archiveName +
                                "\nArchive size: " + String.format("%.1f MB", r.archiveBytes / 1048576.0) +
                                "\nRecorded data files: " + r.chunkFiles +
                                "\nResource packs inside: " + (if (r.packFolders.isEmpty()) "none" else r.packFolders.joinToString(", ")) +
                                "\nCamera keyframes: " + r.keyframes.size
                    else "")
            setPadding(0, dp(10), 0, 0)
        }
        col.addView(name)
        col.addView(info)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Replay settings")
            .setView(col)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString()
                val bad = Regex("[<>:\"/\\\\|?*]")
                if (n.isBlank() || bad.containsMatchIn(n) || n.endsWith(" ") || n.endsWith(".")) {
                    toast("Names can't be empty, contain < > : \" / \\ | ? * or end with a space or period")
                } else {
                    r.name = n
                    ReplayStore.save(this, r)
                    refreshReplays()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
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
            REQ_BT_FOLDER -> {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: Exception) {}
                BedrockToolsConfig.setFolder(this, uri)
                toast("BedrockTools folder saved")
                refreshMotionBlur()
            }
            REQ_IMPORT_SHADER -> {
                val shown = displayName(uri)
                toast("Importing $shown ...")
                Thread {
                    val res = ShaderStore.importPack(this, uri, shown)
                    runOnUiThread {
                        val added = res.pack
                        if (added != null) toast("Imported \"" + added.name + "\"") else toast(res.error ?: "Import failed")
                        refreshShaders()
                    }
                }.start()
            }
            REQ_TIERS_FOLDER -> {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: Exception) {}
                getSharedPreferences("shaders", MODE_PRIVATE).edit().putString("tiers_folder", uri.toString()).apply()
                Thread {
                    val err = TiersFile.installTo(this, uri)
                    runOnUiThread {
                        toast(err ?: "tiers.bin written to that folder")
                        updateTiersInfo()
                    }
                }.start()
            }
            REQ_IMPORT_PLAYBACK -> {
                val shown = displayName(uri)
                toast("Importing $shown ...")
                Thread {
                    val res = if (shown.endsWith(".json", ignoreCase = true))
                        PlaybackImport.importRecordingJson(this, uri, shown)
                    else
                        PlaybackImport.importArchive(this, uri, shown)
                    runOnUiThread {
                        val imported = res.replay
                        if (imported != null) {
                            toast("Imported \"" + imported.name + "\"")
                            refreshReplays()
                        } else {
                            toast(res.error ?: "Import failed")
                        }
                    }
                }.start()
            }
            REQ_IMPORT_CAMPATH -> {
                val r = pendingReplay ?: return
                try {
                    val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                    val keys = PlaybackImport.readCameraPath(text)
                    if (keys.isEmpty()) {
                        toast("No camera keyframes found in that project file")
                    } else {
                        r.keyframes.clear()
                        r.keyframes.addAll(keys)
                        r.hasCamera = true
                        ReplayStore.save(this, r)
                        refreshReplays()
                        toast("Imported " + keys.size + " camera keyframes")
                    }
                } catch (e: Exception) {
                    toast("Could not read the project file: " + e.message)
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
        val vcfg = getSharedPreferences("voice", MODE_PRIVATE)
        val server = EditText(this).apply {
            hint = "Voice server (host:port)"
            setText(vcfg.getString("server", ""))
            isSingleLine = true
        }
        val group = EditText(this).apply {
            hint = "Voice group (default: main)"
            setText(vcfg.getString("group", "main"))
            isSingleLine = true
        }
        col.addView(email)
        col.addView(xuid)
        col.addView(enter)
        col.addView(result)
        col.addView(server)
        col.addView(group)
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
                    vcfg.edit()
                        .putString("server", server.text.toString().trim())
                        .putString("group", group.text.toString().trim().ifEmpty { "main" })
                        .apply()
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

    // ---------- Shaders tab ----------
    private fun buildShadersView(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label("Shaders", 20f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(smallBtn("Import shader") { pickFile(REQ_IMPORT_SHADER) })
        col.addView(header)

        shadersList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(shadersList)

        col.addView(label("Arke (shader mod)", 18f),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })
        col.addView(TextView(this).apply {
            text = "Arke runs Java Edition shader packs (Iris / OptiFine) on Bedrock. It is a LeviLamina mod, so it loads " +
                    "through LeviLauncher and can't be built into this launcher. Its Android build supports Minecraft " +
                    "1.26.50 to 1.26.79, which includes 1.26.71.1."
            setTextColor(Color.LTGRAY); textSize = 13f
            setPadding(0, dp(6), 0, dp(8))
        })
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(smallBtn("Get Arke") { openArke() })
        })

        col.addView(label("Motion blur (BedrockTools)", 18f),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })
        blurInfo = TextView(this).apply {
            setTextColor(Color.LTGRAY); textSize = 13f
            setPadding(0, dp(6), 0, dp(8))
        }
        col.addView(blurInfo)
        val blurRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundBg(0xFF1E2127.toInt(), dp(12).toFloat())
        }
        blurToggle = PillToggle(this)
        blurToggle.onChange = { on ->
            GameHooks.set("motion_blur", on)
            Thread {
                val err = BedrockToolsConfig.setMotionBlur(this, on, null)
                runOnUiThread {
                    if (err != null) {
                        toast(err)
                        blurToggle.toggleTo(!on, true)
                    } else {
                        toast(if (on) "Motion blur is on. It starts the next time the game opens."
                        else "Motion blur is off. It stops the next time the game opens.")
                    }
                }
            }.start()
        }
        blurRow.addView(label("Turn on motion blur", 16f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        blurRow.addView(blurToggle)
        col.addView(blurRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val blurTools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        blurTools.addView(smallBtn("Pick BedrockTools folder") { pickBedrockToolsFolder() })
        blurStrengthBtn = smallBtn("Strength: Medium") {
            blurLevel = (blurLevel + 1) % blurLevels.size
            blurStrengthBtn.text = "Strength: " + blurLevels[blurLevel].first
            Thread {
                val err = BedrockToolsConfig.setMotionBlur(this, null, blurLevels[blurLevel].second)
                if (err != null) toastUi(err)
            }.start()
        }
        blurTools.addView(blurStrengthBtn)
        col.addView(blurTools, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        col.addView(label("Vibrant Visuals list (tiers.bin)", 18f),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })
        tiersInfo = TextView(this).apply {
            setTextColor(Color.LTGRAY); textSize = 13f
            setPadding(0, dp(6), 0, dp(8))
        }
        col.addView(tiersInfo)
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tools.addView(smallBtn("Detect GPU") { detectGpuNow() })
        tools.addView(smallBtn("Add my GPU") { addMyGpu() })
        tools.addView(smallBtn("Install tiers.bin") { pickTiersFolder() })
        col.addView(tools)
        col.addView(TextView(this).apply {
            text = "Pick the folder your game reads tiers.bin from. The launcher writes the file there now and again on every launch."
            setTextColor(Color.GRAY); textSize = 12f
            setPadding(0, dp(10), 0, 0)
        })
        return ScrollView(this).apply { addView(col); visibility = View.GONE }
    }

    private fun refreshShaders() {
        shadersList.removeAllViews()
        val enabled = ShaderStore.enabledId(this)
        for (p in ShaderStore.list(this)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = roundBg(0xFF1E2127.toInt(), dp(12).toFloat())
            }
            val icon = p.icon
            if (icon != null) {
                row.addView(
                    ImageView(this).apply { setImageBitmap(icon); scaleType = ImageView.ScaleType.CENTER_CROP },
                    LinearLayout.LayoutParams(dp(56), dp(56)).apply { rightMargin = dp(12) }
                )
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(label(p.name + (if (p.builtIn) "  (default)" else ""), 16f))
            texts.addView(TextView(this).apply {
                text = "v" + p.version + "  \u2022  " + String.format("%.0f MB", p.sizeBytes / 1048576.0) +
                        (if (p.pbr) "  \u2022  needs Vibrant Visuals" else "")
                setTextColor(Color.GRAY); textSize = 12f
            })
            if (p.missing) {
                texts.addView(TextView(this).apply {
                    text = "File not in this build yet"
                    setTextColor(0xFFFFB300.toInt()); textSize = 12f
                })
            }
            row.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

            val toggle = PillToggle(this)
            toggle.toggleTo(enabled == p.id, false)
            toggle.onChange = { on -> onShaderToggled(p, on) }
            row.addView(toggle)
            if (!p.builtIn) row.addView(smallBtn("Delete") { confirmDeleteShader(p) })

            shadersList.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            row.bounceText()
        }
        updateTiersInfo()
        refreshMotionBlur()
    }

    private fun onShaderToggled(p: ShaderStore.Pack, on: Boolean) {
        if (!on) {
            ShaderStore.setEnabled(this, null)
            ShaderStore.markInstalled(this, p.id, false)
            toast("Off in the launcher. To stop it in the game, turn it off in Settings > Global Resources.")
            refreshShaders()
            return
        }
        if (p.missing) {
            toast("The default shader file is not in this build yet. Upload the Mirai parts to GitHub.")
            refreshShaders()
            return
        }
        ShaderStore.setEnabled(this, p.id)
        val pkg = input.text.toString().trim().ifEmpty { "com.mojang.minecraftpe" }
        toast("Handing " + p.name + " to Minecraft...")
        Thread {
            val file = ShaderStore.prepareFile(this, p.id)
            runOnUiThread {
                if (file == null) {
                    toast("Could not prepare the shader file")
                } else {
                    try {
                        startActivity(ShaderStore.intentFor(pkg, file))
                        ShaderStore.markInstalled(this, p.id, true)
                        toast("Now turn it on in Minecraft: Settings > Global Resources > Active")
                    } catch (e: Exception) {
                        toast("Minecraft did not accept the pack")
                    }
                }
                refreshShaders()
            }
        }.start()
    }

    private fun confirmDeleteShader(p: ShaderStore.Pack) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Delete shader?")
            .setMessage(p.name)
            .setPositiveButton("Delete") { _, _ ->
                ShaderStore.delete(this, p.id)
                refreshShaders()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateTiersInfo() {
        val total = TiersFile.entries(this).size
        val gpu = detectedGpu
        val status = when {
            gpu == null -> "Your GPU: not checked yet (tap Detect GPU)"
            TiersFile.contains(this, gpu) -> "Your GPU: " + gpu + " is on the list"
            else -> "Your GPU: " + gpu + " is NOT on the list. Tap Add my GPU."
        }
        val folder = getSharedPreferences("shaders", MODE_PRIVATE).getString("tiers_folder", null)
        tiersInfo.text = "tiers.bin lists " + total + " GPUs, all set to the top tier.\n" + status + "\n" +
                (if (folder != null) "Install folder chosen. It updates on every launch." else "No install folder chosen yet.")
    }

    private fun detectGpuNow() {
        Thread {
            val g = TiersFile.detectGpu()
            runOnUiThread {
                detectedGpu = g
                if (g == null) toast("Could not read the GPU name")
                updateTiersInfo()
            }
        }.start()
    }

    private fun addMyGpu() {
        val g = detectedGpu
        if (g == null) {
            toast("Tap Detect GPU first")
            return
        }
        TiersFile.addExtra(this, g)
        updateTiersInfo()
        toast("Added. Tap Install tiers.bin to write the new list.")
    }

    private fun pickTiersFolder() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            ), REQ_TIERS_FOLDER
        )
    }

    // ---------- version ----------
    private fun appVersion(): String = try {
        "v" + packageManager.getPackageInfo(packageName, 0).versionName
    } catch (_: Exception) {
        "v1.1"
    }

    /** Shows which Minecraft version is installed and whether this client is built for it. */
    private fun updateVersionNote() {
        if (!::versionNote.isInitialized) return
        val pkg = input.text.toString().trim()
        val v = try { packageManager.getPackageInfo(pkg, 0).versionName } catch (_: Exception) { null }
        when {
            pkg.isEmpty() -> versionNote.text = ""
            v == null -> {
                versionNote.text = "Minecraft was not found for this package ID"
                versionNote.setTextColor(Color.GRAY)
            }
            v == SUPPORTED_MC -> {
                versionNote.text = "Minecraft $v detected. Supported."
                versionNote.setTextColor(0xFF4CD964.toInt())
            }
            else -> {
                versionNote.text = "Minecraft $v detected. This client is built for $SUPPORTED_MC."
                versionNote.setTextColor(0xFFFFB300.toInt())
            }
        }
    }

    // ---------- Arke + motion blur ----------
    private val blurLevels = listOf("Low" to 0.5, "Medium" to 0.9, "High" to 1.6)
    private var blurLevel = 1

    private fun openArke() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/LiteLDev/Arke/releases")))
        } catch (e: Exception) {
            toast("No browser found to open the Arke page")
        }
    }

    private fun pickBedrockToolsFolder() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            ), REQ_BT_FOLDER
        )
    }

    private fun refreshMotionBlur() {
        if (!::blurToggle.isInitialized) return
        val haveFolder = BedrockToolsConfig.folder(this) != null
        blurInfo.text = if (haveFolder)
            "Uses BedrockTools' Motion Blur. Install BedrockTools through LeviLauncher; the change applies the next time the game starts."
        else
            "Motion blur comes from the BedrockTools mod (installed through LeviLauncher). Pick its folder, games/BedrockTools, so the launcher can switch it."
        Thread {
            val on = BedrockToolsConfig.readMotionBlur(this)
            runOnUiThread { if (on != null) blurToggle.toggleTo(on, false) }
        }.start()
    }

    // ---------- Launch ----------
    private fun launch() {
        val pkg = input.text.toString().trim()
        if (pkg.isEmpty()) { toast("Enter a package ID first"); return }

        // The microphone is needed for voice chat: ask once before launching
        if (!micGranted() && !prefs.getBoolean("mic_asked", false)) {
            prefs.edit().putBoolean("mic_asked", true).apply()
            askAudioPermission()
            toast("Allow the microphone, then press Launch again")
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            toast("Allow \"Display over other apps\", then press Launch again")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }

        loading.visibility = View.VISIBLE
        Thread {
            Thread.sleep(1500)
            try { TiersFile.installSaved(this) } catch (_: Exception) {}
            val shaderFile = try { ShaderStore.pendingFile(this) } catch (_: Exception) { null }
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
                    prefs.edit().putString("last_pkg", pkg).apply()
                    val rep = Injector.prepare(this)
                    if (rep.libraries.isNotEmpty()) toast(rep.message)
                    startBubble()
                    if (prefs.getInt("pack_version", 0) != ClientPack.VERSION && installClientPack(pkg)) {
                        // Minecraft opens and imports the client pack itself
                        prefs.edit().putInt("pack_version", ClientPack.VERSION).apply()
                        toast("Importing the Spry CLIENT BE pack. Turn it on in Settings > Global Resources.")
                    } else if (shaderFile != null) {
                        try {
                            startActivity(ShaderStore.intentFor(pkg, shaderFile))
                            ShaderStore.enabledId(this)?.let { ShaderStore.markInstalled(this, it, true) }
                            toast("Importing your shader. Turn it on in Settings > Global Resources.")
                        } catch (e: Exception) {
                            startActivity(launchIntent)
                        }
                    } else {
                        startActivity(launchIntent)
                    }
                }
            }
        }.start()
    }
}
