package org.openleaf.reader;

import com.facebook.react.bridge.Promise;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** Runs bridge work without leaving Promise failures hidden in an unobserved Future. */
final class NativeTaskRunner {
    private NativeTaskRunner() {}

    static <T> void execute(String moduleName, Promise promise, Executor executor, Callable<T> task) {
        try {
            executor.execute(() -> {
                final T result;
                try {
                    result = task.call();
                } catch (Throwable error) {
                    // 致命错误仍要向上抛，但必须先 reject：否则 Promise 永远 pending，
                    // JS 侧只剩一个转不停的「正在读取书库」且没有任何错误可显示。
                    if (error instanceof VirtualMachineError || error instanceof ThreadDeath) {
                        promise.reject("OPERATION_FAILED", "后台操作异常终止", error);
                        throw (Error) error;
                    }
                    android.util.Log.e(moduleName, "Background operation failed", error);
                    promise.reject("OPERATION_FAILED", error.getMessage() == null ? "操作失败" : error.getMessage(), error);
                    return;
                }
                promise.resolve(result);
            });
        } catch (RejectedExecutionException error) {
            promise.reject("OPERATION_BUSY", "后台读取繁忙，请稍后重试", error);
        }
    }
}
