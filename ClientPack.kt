package com.example.bedrocklauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the "Spry CLIENT BE" resource pack (.mcpack).
 * Minecraft imports it into its own resource_packs folder when the launcher
 * hands it over. The pack carries the client's assets and feature list;
 * the logic for zoom, free look and so on has to come from the client side.
 */
object ClientPack {
    const val VERSION = 2
    const val FILE_NAME = "SpryClientBE.mcpack"
    private const val PACK_UUID = "b7f1c3a2-5d4e-4c8a-9f21-6a3d0e8b1c77"
    private const val MODULE_UUID = "2e9d4a6b-8c13-47f5-b0a2-d1c5e7f93a48"

    fun build(ctx: Context): File {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val out = File(dir, FILE_NAME)
        ZipOutputStream(out.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            put("manifest.json", manifest().toByteArray(Charsets.UTF_8))
            put("client_features.json", features().toByteArray(Charsets.UTF_8))
            put("pack_icon.png", icon(ctx))
            put("textures/ui/spry_speaker.png", speakerPng())
        }
        return out
    }

    private fun manifest(): String = """
{
  "format_version": 2,
  "header": {
    "name": "Spry CLIENT BE",
    "description": "Assets and feature list for the Spry CLIENT BE launcher",
    "uuid": "$PACK_UUID",
    "version": [1, 0, $VERSION],
    "min_engine_version": [1, 26, 71]
  },
  "modules": [
    {
      "type": "resources",
      "uuid": "$MODULE_UUID",
      "description": "Spry CLIENT BE assets",
      "version": [1, 0, $VERSION]
    }
  ]
}
"""

    private fun features(): String = """
{
  "client": "Spry CLIENT BE",
  "version": $VERSION,
  "features": ["zoom", "free_look", "own_name_tag", "item_physics", "replay", "proximity_voice", "mods"],
  "speaker_icon": "textures/ui/spry_speaker"
}
"""

    private fun icon(ctx: Context): ByteArray {
        val src = BitmapFactory.decodeResource(ctx.resources, R.drawable.ic_logo)
        val bmp = if (src != null) Bitmap.createScaledBitmap(src, 256, 256, true)
        else Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        return png(bmp)
    }

    private fun speakerPng(): ByteArray {
        val px = 8f
        val bmp = Bitmap.createBitmap(
            (PixelIcons.SPEAKER_W * px).toInt(), (PixelIcons.SPEAKER_H * px).toInt(), Bitmap.Config.ARGB_8888
        )
        PixelIcons.drawSpeaker(Canvas(bmp), 0f, 0f, px, 0xFFFFFFFF.toInt())
        return png(bmp)
    }

    private fun png(b: Bitmap): ByteArray {
        val o = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, o)
        return o.toByteArray()
    }
}
