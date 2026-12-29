/** 文件名：AiSendConfirmation.java；模块：Android / AI；职责：在创建请求前逐次核对接收服务和实际正文。 */
package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;

/** 各入口共用的发送门禁。只有按下确认且配置未变时，才允许调用方分配请求并入队。 */
final class AiSendConfirmation {
    private AiSendConfirmation() { }

    static void show(Activity owner, AiClient.Settings settings, String operation, String text, Runnable send) {
        if (owner.isFinishing() || owner.isDestroyed()) return;
        if (!settings.ready() || text.isEmpty()) {
            Toast.makeText(owner, "请检查服务配置和待发内容", Toast.LENGTH_SHORT).show();
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(owner)
                .setTitle("确认发送 · " + operation)
                .setMessage(settings.destination() + "\n将发送以下 " + text.codePointCount(0, text.length())
                        + " 个字符：\n\n" + text)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认发送", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            if (!dialog.isShowing() || owner.isFinishing() || owner.isDestroyed()) return;
            dialog.dismiss();
            if (!settings.current()) {
                Toast.makeText(owner, "服务配置已变更，请重新确认", Toast.LENGTH_SHORT).show();
                return;
            }
            send.run();
        });
    }
}
