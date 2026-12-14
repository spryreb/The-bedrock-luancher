package com.example.bedrocklauncher

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class World(val name: String, val docId: String)
data class Child(val id: String, val name: String, val isDir: Boolean)

object Files {
    fun children(ctx: Context, tree: Uri, parentId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val out = mutableListOf<Child>()
        ctx.contentResolver.query(
            uri,
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                out.add(Child(c.getString(0), c.getString(1), c.getString(2) == Document.MIME_TYPE_DIR))
            }
        }
        return out
    }

    fun listWorlds(ctx: Context, tree: Uri): List<World> {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        return children(ctx, tree, rootId).filter { it.isDir }.map { dir ->
            val nameFile = children(ctx, tree, dir.id).firstOrNull { it.name == "levelname.txt" }
            val label = try {
                nameFile?.let {
                    val u = DocumentsContract.buildDocumentUriUsingTree(tree, it.id)
                    ctx.contentResolver.openInputStream(u)?.bufferedReader()?.use { r -> r.readText().trim() }
                }
            } catch (e: Exception) { null }
            World(if (label.isNullOrEmpty()) dir.name else label, dir.id)
        }
    }

    fun exportWorld(ctx: Context, tree: Uri, world: World, out: Uri) {
        ctx.contentResolver.openOutputStream(out)!!.use { os ->
            ZipOutputStream(os).use { zos -> zipDir(ctx, tree, world.docId, "", zos) }
        }
    }

    private fun zipDir(ctx: Context, tree: Uri, dirId: String, prefix: String, zos: ZipOutputStream) {
        for (ch in children(ctx, tree, dirId)) {
            if (ch.isDir) {
                zipDir(ctx, tree, ch.id, prefix + ch.name + "/", zos)
            } else {
                zos.putNextEntry(ZipEntry(prefix + ch.name))
                val u = DocumentsContract.buildDocumentUriUsingTree(tree, ch.id)
                ctx.contentResolver.openInputStream(u)?.use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    /** True if the addon (or any pack zipped inside it) contains entity definitions. */
    fun hasEntity(input: InputStream, depth: Int = 0): Boolean {
        val zin = ZipInputStream(input)
        var e = zin.nextEntry
        while (e != null) {
            val n = e.name.lowercase()
            if (!e.isDirectory) {
                val folders = n.split("/").dropLast(1)
                if (folders.any { it == "entities" || it == "entity" }) return true
                if (depth < 2 && (n.endsWith(".mcpack") || n.endsWith(".zip"))) {
                    if (hasEntity(zin, depth + 1)) return true
                }
            }
            e = zin.nextEntry
        }
        return false
    }
}
