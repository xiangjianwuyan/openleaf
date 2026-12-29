"""Regression checks for Android/RN picker ownership; runtime smoke remains required."""
import pathlib, unittest
ROOT = pathlib.Path(__file__).resolve().parents[1]
def source(name):
    return (ROOT/name).read_text(encoding='utf-8')
class RnPickerContract(unittest.TestCase):
    def test_launcher_owns_folder_result(self):
        module=source('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt')
        shell=source('app/src/main/java/org/openleaf/reader/RnShellActivity.kt')
        self.assertIn('activity.openFolderImport(intent)', module)
        self.assertIn('startActivityForResult(intent, REQUEST_FOLDER_IMPORT)', shell)
        self.assertIn('requestCode != REQUEST_FOLDER_IMPORT', shell)
        self.assertIn('takePersistableUriPermission', shell)
        self.assertIn('PickerImport(applicationContext, uris)', shell)
        self.assertIn('if (uris.isEmpty()) return', shell)
    def test_completion_refresh_and_lifecycle(self):
        shell=source('app/src/main/java/org/openleaf/reader/RnShellActivity.kt')
        library=source('rn-shell/src/library.ts')
        self.assertIn('OpenLeafLibraryChanged',shell)
        self.assertIn("DeviceEventEmitter.addListener('OpenLeafLibraryChanged', reload)",library)
        self.assertIn('changes.remove()', library)
        self.assertIn('override fun onResume()',shell)
        self.assertIn('pickerImport?.listener = null',shell)
        self.assertIn('task.errors',shell)
        self.assertIn('task.stop()',shell)
    def test_completed_result_survives_activity_recreation_until_acknowledged(self):
        shell=source('app/src/main/java/org/openleaf/reader/RnShellActivity.kt')
        completed=shell.split('if (task.done) {',1)[1].split('if (progressDialog == null)',1)[0]
        before_ack, acknowledgement=completed.split('.setPositiveButton("知道了")',1)
        self.assertNotIn('pickerImport = null',before_ack)
        self.assertIn('pickerImport = null',acknowledgement)
        self.assertIn('if (resultDialog?.isShowing == true) return',before_ack)
        self.assertIn('if (notifiedImport !== task)',before_ack)
        self.assertIn('.setCancelable(false)',before_ack)
        destruction=shell.split('override fun onDestroy()',1)[1].split('private fun attachPickerImport()',1)[0]
        self.assertNotIn('pickerImport = null',destruction)
        self.assertNotIn('setOnDismissListener',shell)
if __name__=='__main__':unittest.main(verbosity=2)
