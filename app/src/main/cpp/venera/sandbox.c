#include <jni.h>
#include <stdint.h>
#include <string.h>
#include <time.h>
#include "quickjs/quickjs.h"

#define MAX_JSON (4 * 1024 * 1024)
#define MAX_SOURCE (768 * 1024)
#define MAX_HOST_CALLS 8000
#define MAX_JOBS 10000
#define TIMEOUT_MS 18000

typedef struct {
    JNIEnv *env;
    jobject bridge;
    jmethodID dispatch, cancelled;
    int64_t deadline;
    unsigned calls;
    int stopped;
} Sandbox;

static int64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t) ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static int interrupt(JSRuntime *rt, void *opaque) {
    (void) rt;
    Sandbox *s = opaque;
    if (s->stopped) return 1;
    if (now_ms() >= s->deadline) s->stopped = 1;
    else if ((*s->env)->CallBooleanMethod(s->env, s->bridge, s->cancelled)
            || (*s->env)->ExceptionCheck(s->env)) s->stopped = 2;
    return s->stopped != 0;
}

static JSValue host_call(JSContext *ctx, JSValueConst self, int argc, JSValueConst *argv) {
    (void) self;
    Sandbox *s = JS_GetContextOpaque(ctx);
    JNIEnv *env = s->env;
    if (interrupt(NULL, s)) return JS_ThrowInternalError(ctx, "Script interrupted");
    if (++s->calls > MAX_HOST_CALLS) {
        s->stopped = 3;
        return JS_ThrowInternalError(ctx, "Too many host messages");
    }
    if (argc != 1 || !JS_IsString(argv[0])) return JS_ThrowTypeError(ctx, "Expected host JSON");
    size_t len;
    const char *json = JS_ToCStringLen(ctx, &len, argv[0]);
    if (!json) return JS_EXCEPTION;
    jbyteArray request = NULL, reply = NULL;
    JSValue result = JS_EXCEPTION;
    if (len > MAX_JSON) {
        result = JS_ThrowRangeError(ctx, "Host request too large");
        goto done;
    }
    request = (*env)->NewByteArray(env, (jsize) len);
    if (!request) goto done;
    (*env)->SetByteArrayRegion(env, request, 0, (jsize) len, (const jbyte *) json);
    if ((*env)->ExceptionCheck(env)) goto done;
    reply = (*env)->CallObjectMethod(env, s->bridge, s->dispatch, request);
    if ((*env)->ExceptionCheck(env) || interrupt(NULL, s)) goto done;
    if (!reply) {
        result = JS_ThrowInternalError(ctx, "Host returned no reply");
        goto done;
    }
    jsize size = (*env)->GetArrayLength(env, reply);
    if (size > MAX_JSON) {
        result = JS_ThrowRangeError(ctx, "Host reply too large");
        goto done;
    }
    jbyte *bytes = (*env)->GetByteArrayElements(env, reply, NULL);
    if (!bytes) goto done;
    result = JS_NewStringLen(ctx, (const char *) bytes, (size_t) size);
    (*env)->ReleaseByteArrayElements(env, reply, bytes, JNI_ABORT);
done:
    if (reply) (*env)->DeleteLocalRef(env, reply);
    if (request) (*env)->DeleteLocalRef(env, request);
    JS_FreeCString(ctx, json);
    if (JS_IsException(result)) {
        return JS_ThrowInternalError(ctx, "Host call interrupted or failed");
    }
    return result;
}

static void fail(JNIEnv *env, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass cls = (*env)->FindClass(env, "java/io/IOException");
    if (cls) {
        (*env)->ThrowNew(env, cls, message);
        (*env)->DeleteLocalRef(env, cls);
    }
}

JNIEXPORT jbyteArray JNICALL
Java_org_openleaf_reader_VeneraSandbox_execute(JNIEnv *env, jclass clazz,
        jbyteArray code, jobject bridge) {
    (void) clazz;
    jsize size = (*env)->GetArrayLength(env, code);
    if (size <= 0 || size > MAX_SOURCE) {
        fail(env, "Venera script is empty or too large");
        return NULL;
    }
    Sandbox s = { .env = env, .bridge = bridge, .deadline = now_ms() + TIMEOUT_MS };
    jclass cls = (*env)->GetObjectClass(env, bridge);
    if (!cls) return NULL;
    s.dispatch = (*env)->GetMethodID(env, cls, "dispatch", "([B)[B");
    if (s.dispatch) s.cancelled = (*env)->GetMethodID(env, cls, "cancelled", "()Z");
    (*env)->DeleteLocalRef(env, cls);
    if (!s.dispatch || !s.cancelled) return NULL;

    JSRuntime *rt = JS_NewRuntime();
    if (!rt) { fail(env, "Cannot allocate Venera runtime"); return NULL; }
    JS_SetMemoryLimit(rt, 48 * 1024 * 1024);
    JS_SetMaxStackSize(rt, 512 * 1024);
    JS_SetCanBlock(rt, 0);
    JS_SetInterruptHandler(rt, interrupt, &s);
    JSContext *ctx = JS_NewContext(rt);
    jbyteArray out = NULL;
    const char *error = NULL;
    if (!ctx) { error = "Cannot allocate Venera context"; goto finish; }
    JS_SetContextOpaque(ctx, &s);
    JSValue global = JS_GetGlobalObject(ctx);
    int installed = JS_SetPropertyStr(ctx, global, "__olHost", JS_NewCFunction(ctx, host_call, "host", 1));
    JS_FreeValue(ctx, global);
    if (installed < 0) { error = "Cannot register Venera host"; goto finish; }
    char *src = js_malloc(ctx, (size_t) size + 1);
    if (!src) { error = "Cannot allocate Venera script"; goto finish; }
    (*env)->GetByteArrayRegion(env, code, 0, size, (jbyte *) src);
    src[size] = 0;
    if ((*env)->ExceptionCheck(env)) { js_free(ctx, src); goto finish; }
    JSValue initial = JS_Eval(ctx, src, (size_t) size, "venera-source.js", JS_EVAL_TYPE_GLOBAL);
    js_free(ctx, src);
    if (JS_IsException(initial)) { error = "Venera script could not be evaluated"; goto finish; }
    JS_FreeValue(ctx, initial);
    unsigned jobs = 0;
    for (;;) {
        if (interrupt(rt, &s)) goto finish;
        JSContext *job_ctx = NULL;
        int status = JS_ExecutePendingJob(rt, &job_ctx);
        if (status < 0) { error = "Venera asynchronous operation failed"; goto finish; }
        if (status == 0) break;
        if (++jobs >= MAX_JOBS) { s.stopped = 3; goto finish; }
    }
    global = JS_GetGlobalObject(ctx);
    JSValue output = JS_GetPropertyStr(ctx, global, "__olResult");
    JS_FreeValue(ctx, global);
    if (JS_IsString(output)) {
        size_t len;
        const char *text = JS_ToCStringLen(ctx, &len, output);
        if (text && len <= MAX_JSON && !interrupt(rt, &s)) {
            out = (*env)->NewByteArray(env, (jsize) len);
            if (out) (*env)->SetByteArrayRegion(env, out, 0, (jsize) len, (const jbyte *) text);
        } else error = "Venera result exceeds the output limit";
        if (text) JS_FreeCString(ctx, text);
    } else error = "Venera operation did not produce a result";
    JS_FreeValue(ctx, output);
finish:
    if (ctx) JS_FreeContext(ctx);
    JS_FreeRuntime(rt);
    if (s.stopped == 1) fail(env, "Venera script deadline exceeded");
    else if (s.stopped == 2) fail(env, "Venera request cancelled");
    else if (s.stopped == 3) fail(env, "Venera execution budget exceeded");
    else if (error) fail(env, error);
    return out;
}
