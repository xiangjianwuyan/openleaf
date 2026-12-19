package org.openleaf.reader

import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.facebook.react.ReactActivity
import com.facebook.react.defaults.DefaultReactActivityDelegate
import com.facebook.react.modules.core.DeviceEventManagerModule

/** Launcher shell: RN peripheral UI; full-screen reading stays in native Activities. */
class RnShellActivity : ReactActivity() {
    companion object {
        private const val REQUEST_FOLDER_IMPORT = 4201
        // PickerImport keeps only application context; retain progress across Activity recreation.
        private var pickerImport: PickerImport? = null
        private var notifiedImport: PickerImport? = null
    }

    private var resumed = false
    private var progressDialog: AlertDialog? = null
    private var resultDialog: AlertDialog? = null
    private val importListener = Runnable { renderPickerImport() }

    override fun getMainComponentName(): String = "OpenLeaf"

    override fun createReactActivityDelegate(): DefaultReactActivityDelegate =
        DefaultReactActivityDelegate(this, mainComponentName)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // React recreates this tree from app data. Saving its native views can exceed Binder's limit.
        val content = findViewById<ViewGroup>(android.R.id.content)
        content?.getChildAt(0)?.isSaveFromParentEnabled = false
        if (content != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            applicationInfo.targetSdkVersion >= 35
        ) {
            applySystemBarInsets(content)
        }
    }

    /**
     * Android 16 起强制 edge-to-edge；将实时系统栏和刘海安全区留在 RN 内容之外，
     * 让顶部滚动页头与底部标签始终完整可见，同时保留原始窗口 Insets 供键盘处理。
     */
    private fun applySystemBarInsets(content: ViewGroup) {
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val safeInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(safeInsets.left, safeInsets.top, safeInsets.right, safeInsets.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(content)
    }

    /** 通知 RN 刷新书库；调用方必须在主线程。 */
    private fun emitLibraryChanged(): Boolean {
        if (isFinishing || isDestroyed) return false
        val context = (application as OpenLeafApplication).reactHost.currentReactContext
        if (context?.hasActiveReactInstance() != true) return false
        context.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit("OpenLeafLibraryChanged", null)
        return true
    }

    fun openFolderImport(intent: Intent) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (pickerImport != null) {
                Toast.makeText(this, "请先完成当前文件导入", Toast.LENGTH_SHORT).show()
                renderPickerImport()
                return@runOnUiThread
            }
            try {
                startActivityForResult(intent, REQUEST_FOLDER_IMPORT)
            } catch (error: Exception) {
                Log.e("OpenLeafImport", "Cannot open local import", error)
                AlertDialog.Builder(this).setTitle("无法打开导入页")
                    .setMessage(error.message ?: error.javaClass.simpleName)
                    .setPositiveButton("知道了", null).show()
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_FOLDER_IMPORT) return
        if (resultCode == FolderImportActivity.RESULT_OTHER_SOURCES) {
            AlertDialog.Builder(this).setTitle("导入来源")
                .setMessage(PickerImport.extensionBoundaryText(this))
                .setPositiveButton("知道了", null).show()
            return
        }
        if (resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<android.net.Uri>()
        val clips = data.clipData
        if (clips != null) {
            for (i in 0 until minOf(20, clips.itemCount)) uris.add(clips.getItemAt(i).uri)
        } else data.data?.let { uris.add(it) }
        // Folder scans already import their own selection and return no document URIs.
        if (uris.isEmpty()) return
        if (pickerImport != null) {
            Toast.makeText(this, "文件导入正在进行，请完成后重试", Toast.LENGTH_LONG).show()
            return
        }
        for (uri in uris) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (unavailable: SecurityException) {
                Log.w("OpenLeafImport", "Provider did not grant persistent read; importer will report the file", unavailable)
            } catch (unavailable: IllegalArgumentException) {
                Log.w("OpenLeafImport", "Provider cannot persist this URI; importer will report the file", unavailable)
            }
        }
        // The existing importer does all hashing, validation and database IO on its worker.
        pickerImport = PickerImport(applicationContext, uris)
        attachPickerImport()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        attachPickerImport()
        // 也覆盖 FolderImportActivity 与其他原生导入页返回后的新入库内容。
        CoverBackfill.start(applicationContext) { runOnUiThread { emitLibraryChanged() } }
        // 回前台增量扫描：若用户在文件夹导入中勾选了「自动导入此文件夹中的新书」，自动登记新书并刷新书架。
        AutoImportRunner.maybeStart(applicationContext) {
            runOnUiThread {
                emitLibraryChanged()
                CoverBackfill.start(applicationContext) { runOnUiThread { emitLibraryChanged() } }
            }
        }
    }

    override fun onPause() {
        resumed = false
        pickerImport?.listener = null
        super.onPause()
    }

    override fun onDestroy() {
        pickerImport?.listener = null
        progressDialog?.dismiss()
        resultDialog?.dismiss()
        super.onDestroy()
    }

    private fun attachPickerImport() {
        if (!resumed) return
        pickerImport?.listener = importListener
        renderPickerImport()
    }

    private fun renderPickerImport() {
        if (!resumed || isFinishing || isDestroyed) return
        val task = pickerImport ?: return
        if (task.done) {
            task.listener = null
            progressDialog?.dismiss()
            progressDialog = null
            // AppState active preceded this background import; explicitly refresh after commit.
            if (notifiedImport !== task) {
                if (emitLibraryChanged()) {
                    notifiedImport = task
                    // 新导入的书同样要补封面。
                    CoverBackfill.start(applicationContext) { runOnUiThread { emitLibraryChanged() } }
                }
            }
            if (resultDialog?.isShowing == true) return
            val summary = (if (task.stopping) "已停止 · " else "") +
                "已添加 ${task.added} 本，跳过重复 ${task.duplicates} 本，失败 ${task.failed} 本"
            resultDialog = AlertDialog.Builder(this).setTitle("导入结果")
                .setMessage(summary + if (task.errors.isEmpty()) "" else "\n\n${task.errors}")
                .setCancelable(false)
                // Dismissal during destruction is not acknowledgement; retain errors until confirmed.
                .setPositiveButton("知道了") { _, _ ->
                    if (pickerImport === task) {
                        pickerImport = null
                        notifiedImport = null
                    }
                    resultDialog = null
                }.create()
            resultDialog?.show()
            return
        }
        if (progressDialog == null) {
            progressDialog = AlertDialog.Builder(this).setTitle("导入到书架")
                .setMessage("准备书库…")
                .setView(ProgressBar(this))
                .setCancelable(false).setNegativeButton("停止导入", null).create()
            progressDialog?.show()
            progressDialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener { task.stop() }
        }
        val status = if (task.stopping) "正在停止…已经导入的书籍会保留。"
            else "第 ${task.item} / ${task.total} 个文件\n${task.name}"
        progressDialog?.setMessage(status)
        progressDialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.isEnabled = !task.stopping
    }
}
