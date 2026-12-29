package org.openleaf.reader

import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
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
    }

    private var receipt: Intent? = null
    private var resultDialog: AlertDialog? = null

    override fun getMainComponentName(): String = "OpenLeaf"

    override fun createReactActivityDelegate(): DefaultReactActivityDelegate =
        DefaultReactActivityDelegate(this, mainComponentName)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 旋转或系统重建时，尚未确认的回执仍需展示，但不能重新启动导入。
        receipt = savedInstanceState?.getBundle("importReceipt")?.let { Intent().putExtras(it) }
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
            if (PickerImport.active != null || receipt != null) {
                Toast.makeText(this, "请先完成当前文件导入", Toast.LENGTH_SHORT).show()
                showReceipt()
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
        // 字节读取、校验和写库都已在接收临时授权的导入页完成。
        receipt = data
    }

    override fun onResume() {
        super.onResume()
        if (receipt != null) {
            emitLibraryChanged()
            showReceipt()
        }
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

    override fun onSaveInstanceState(outState: Bundle) {
        receipt?.extras?.let { outState.putBundle("importReceipt", it) }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        resultDialog?.dismiss()
        super.onDestroy()
    }

    private fun showReceipt() {
        val result = receipt ?: return
        if (isFinishing || isDestroyed || resultDialog?.isShowing == true) return
        val errors = result.getStringExtra("errors").orEmpty()
        resultDialog = AlertDialog.Builder(this).setTitle("导入结果")
            .setMessage(PickerImport.summary(result) + if (errors.isEmpty()) "" else "\n\n$errors")
            .setCancelable(false)
            .setPositiveButton("知道了") { _, _ ->
                receipt = null
                resultDialog = null
            }.show()
    }
}
