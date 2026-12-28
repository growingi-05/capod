package eu.darken.capod.main.ui.settings.support

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.capod.R
import eu.darken.capod.common.debug.logging.log
import eu.darken.capod.common.debug.logging.logTag
import java.io.File
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject

/**
 * Temporary. Copies the part of this phone's quick settings app that shows a tile's detail view to the downloads, to
 * find out how an open one can be updated. Program code only, no settings or other data.
 */
class ShadeCodeExport @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private class Code(val apk: File, val name: String, val size: Long, val found: List<String>)

    @RequiresApi(Build.VERSION_CODES.Q)
    fun export(): Intent {
        val all = findApks().flatMap { it.findCode() }
        val report = buildString {
            appendLine("${Build.MODEL} ${Build.DISPLAY} SDK ${Build.VERSION.SDK_INT}")
            all.forEach { appendLine("${it.apk.path} ${it.name} ${it.size} ${it.found}") }
        }
        log(TAG) { report }

        val parts = mutableListOf<MutableList<Code>>()
        var partSize = 0L
        all.filter { it.found.isNotEmpty() }
            .sortedByDescending { it.found.size + if (MARKERS.first() in it.found) MARKERS.size else 0 }
            .forEach {
                // Compresses to about half
                if (parts.isEmpty() || partSize + it.size / 2 > PART_SIZE) {
                    parts += mutableListOf<Code>()
                    partSize = 0
                }
                parts.last() += it
                partSize += it.size / 2
            }
        if (parts.isEmpty()) parts += mutableListOf<Code>()

        val uris = parts.mapIndexed { i, codes -> save("capod-quick-settings-${i + 1}.zip", codes, report) }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/zip"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, context.getString(R.string.support_shade_export_label))
    }

    private fun findApks(): Set<File> {
        val installed = try {
            context.packageManager.getApplicationInfo("com.android.systemui", 0).let {
                listOf(it.sourceDir) + it.splitSourceDirs.orEmpty()
            }
        } catch (e: PackageManager.NameNotFoundException) {
            log(TAG) { "Not visible: $e" }
            emptyList()
        }
        val preinstalled = SYSTEM_DIRS.flatMap { File(it).listFiles().orEmpty().toList() }
            .filter { dir -> NAMES.any { dir.name.contains(it, ignoreCase = true) } }
            .flatMap { it.listFiles().orEmpty().toList() }
        return (installed.map { File(it) } + preinstalled).filter { it.extension == "apk" && it.canRead() }.toSet()
    }

    private fun File.findCode(): List<Code> = try {
        ZipFile(this).use { zip ->
            zip.entries().asSequence().filter { it.name.endsWith(".dex") }.map { entry ->
                val text = String(zip.getInputStream(entry).use { it.readBytes() }, Charsets.ISO_8859_1)
                Code(this, entry.name, entry.size, MARKERS.filter { it in text })
            }.toList()
        }
    } catch (e: IOException) {
        log(TAG) { "Can't read $this: $e" }
        emptyList()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun save(name: String, codes: List<Code>, report: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Can't create $name")
        val output = resolver.openOutputStream(uri) ?: throw IOException("Can't write $name")
        ZipOutputStream(output.buffered()).use { out ->
            out.setLevel(Deflater.BEST_COMPRESSION)
            out.putNextEntry(ZipEntry("report.txt"))
            out.write(report.toByteArray())
            codes.forEach { code ->
                out.putNextEntry(ZipEntry("${code.apk.nameWithoutExtension}/${code.name}"))
                ZipFile(code.apk).use { zip -> zip.getInputStream(zip.getEntry(code.name)).use { it.copyTo(out) } }
            }
        }
        return uri
    }

    companion object {
        private val TAG = logTag("Settings", "Support", "ShadeCodeExport")
        private const val PART_SIZE = 25_000_000L
        private val SYSTEM_DIRS = listOf("/system_ext/priv-app", "/system/priv-app", "/product/priv-app", "/system/app", "/system_ext/app")
        private val NAMES = listOf("SystemUI", "QuickPanel", "QuickSetting")
        private val MARKERS = listOf(
            "semGetDetailView", "createDetailView", "getDetailView", "DetailAdapter", "QSDetail", "TileDetail", "CustomTile",
        )
    }
}
