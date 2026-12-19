package com.example.bedrocklauncher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast

/** Invisible screen the bubble uses to open Android's file picker and import a shader pack. */
class ShaderImportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 31
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) {
            finish()
            return
        }
        var name = "shader.mcpack"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        val app = applicationContext
        Toast.makeText(app, "Importing $name ...", Toast.LENGTH_SHORT).show()
        Thread {
            val res = ShaderStore.importPack(app, uri, name)
            runOnUiThread {
                val added = res.pack
                val msg = if (added != null) "Imported \"" + added.name + "\"" else (res.error ?: "Import failed")
                Toast.makeText(app, msg, Toast.LENGTH_LONG).show()
                finish()
            }
        }.start()
    }
}
