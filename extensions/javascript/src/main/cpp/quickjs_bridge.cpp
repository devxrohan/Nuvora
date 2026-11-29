#include <jni.h>
#include <chrono>
#include <cstdint>
#include <string>
#include "quickjs.h"

namespace {
using Clock = std::chrono::steady_clock;

int check_deadline(JSRuntime*, void* opaque) {
    auto deadline = static_cast<Clock::time_point*>(opaque);
    return Clock::now() >= *deadline;
}

jbyteArray buffer(JNIEnv* env, const char* data, size_t length) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(length));
    if (out != nullptr && length > 0) {
        env->SetByteArrayRegion(out, 0, static_cast<jsize>(length),
                                reinterpret_cast<const jbyte*>(data));
    }
    return out;
}

struct Host {
    JNIEnv* env;
    jobject callback;
    jmethodID dispatch;
};

JSValue host_request(JSContext* context, JSValueConst, int argc, JSValueConst* argv) {
    auto host = static_cast<Host*>(JS_GetContextOpaque(context));
    if (host == nullptr || host->callback == nullptr || argc < 2) return JS_NULL;
    const char* channel = JS_ToCString(context, argv[0]);
    if (channel == nullptr) return JS_EXCEPTION;
    size_t length = 0;
    const char* payload = JS_ToCStringLen(context, &length, argv[1]);
    if (payload == nullptr) {
        JS_FreeCString(context, channel);
        return JS_EXCEPTION;
    }
    auto env = host->env;
    jstring name = env->NewStringUTF(channel);
    jbyteArray data = buffer(env, payload, length);
    JS_FreeCString(context, channel);
    JS_FreeCString(context, payload);
    if (name == nullptr || data == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return JS_ThrowOutOfMemory(context);
    }
    auto response = static_cast<jbyteArray>(env->CallObjectMethod(host->callback, host->dispatch, name, data));
    env->DeleteLocalRef(name);
    env->DeleteLocalRef(data);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JS_ThrowInternalError(context, "Extension host request failed");
    }
    if (response == nullptr) return JS_NULL;
    jsize responseLength = env->GetArrayLength(response);
    std::string output(static_cast<size_t>(responseLength), '\0');
    env->GetByteArrayRegion(response, 0, responseLength, reinterpret_cast<jbyte*>(output.data()));
    env->DeleteLocalRef(response);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JS_ThrowInternalError(context, "Extension host response failed");
    }
    return JS_NewStringLen(context, output.data(), output.size());
}

jbyteArray error(JNIEnv* env, JSContext* context) {
    JSValue value = JS_GetException(context);
    size_t size = 0;
    const char* message = JS_ToCStringLen(context, &size, value);
    std::string response(1, '!');
    if (message != nullptr) {
        response.append(message, size);
        JS_FreeCString(context, message);
    } else {
        response.append("JavaScript execution failed");
    }
    JS_FreeValue(context, value);
    return buffer(env, response.data(), response.size());
}

jbyteArray evaluate(JNIEnv* env, const std::string& input, jint timeout, jobject callback) {
    JSRuntime* runtime = JS_NewRuntime();
    if (runtime == nullptr) {
        const std::string response("!Could not allocate the JavaScript runtime");
        return buffer(env, response.data(), response.size());
    }
    JS_SetMemoryLimit(runtime, 48 * 1024 * 1024);
    JS_SetMaxStackSize(runtime, 768 * 1024);
    const auto duration = std::chrono::milliseconds(timeout);
    auto deadline = Clock::now() + duration;
    JS_SetInterruptHandler(runtime, check_deadline, &deadline);
    JSContext* context = JS_NewContext(runtime);
    if (context == nullptr) {
        JS_FreeRuntime(runtime);
        const std::string response("!Could not allocate the JavaScript context");
        return buffer(env, response.data(), response.size());
    }

    Host host{env, callback, nullptr};
    if (callback != nullptr) {
        jclass type = env->GetObjectClass(callback);
        host.dispatch = env->GetMethodID(type, "dispatch", "(Ljava/lang/String;[B)[B");
        env->DeleteLocalRef(type);
        if (host.dispatch == nullptr) {
            JS_FreeContext(context);
            JS_FreeRuntime(runtime);
            return nullptr;
        }
        JS_SetContextOpaque(context, &host);
        JSValue global = JS_GetGlobalObject(context);
        JS_SetPropertyStr(context, global, "__nuvoraHost", JS_NewCFunction(context, host_request, "__nuvoraHost", 2));
        JS_FreeValue(context, global);
    }
    JSValue value = JS_Eval(context, input.data(), input.size(), "extension.js", JS_EVAL_TYPE_GLOBAL);
    if (JS_IsPromise(value)) {
        while (JS_PromiseState(context, value) == JS_PROMISE_PENDING && Clock::now() < deadline) {
            JSContext* jobContext = nullptr;
            int job = JS_ExecutePendingJob(runtime, &jobContext);
            if (job <= 0) break;
        }
        switch (JS_PromiseState(context, value)) {
            case JS_PROMISE_FULFILLED: {
                JSValue settled = JS_PromiseResult(context, value);
                JS_FreeValue(context, value);
                value = settled;
                break;
            }
            case JS_PROMISE_REJECTED: {
                JSValue settled = JS_PromiseResult(context, value);
                JS_FreeValue(context, value);
                value = JS_Throw(context, settled);
                break;
            }
            default:
                JS_FreeValue(context, value);
                value = JS_ThrowInternalError(context, "Extension promise did not settle");
                break;
        }
    }
    jbyteArray result = nullptr;
    if (JS_IsException(value)) {
        result = error(env, context);
    } else {
        JSValue encoded = JS_JSONStringify(context, value, JS_UNDEFINED, JS_UNDEFINED);
        if (JS_IsException(encoded)) {
            result = error(env, context);
        } else if (JS_IsUndefined(encoded)) {
            const std::string response("+null");
            result = buffer(env, response.data(), response.size());
        } else {
            size_t size = 0;
            const char* json = JS_ToCStringLen(context, &size, encoded);
            if (json == nullptr) {
                result = error(env, context);
            } else {
                std::string response(1, '+');
                response.append(json, size);
                JS_FreeCString(context, json);
                result = buffer(env, response.data(), response.size());
            }
        }
        JS_FreeValue(context, encoded);
    }

    JS_FreeValue(context, value);
    JS_FreeContext(context);
    JS_FreeRuntime(runtime);
    return result;
}
} // namespace

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_devxrohan_nuvora_javascript_QuickJsRuntime_nativeEvaluate(
    JNIEnv* env, jobject, jbyteArray program, jint timeout, jobject callback
) {
    const jsize length = env->GetArrayLength(program);
    std::string text(static_cast<size_t>(length), '\0');
    env->GetByteArrayRegion(program, 0, length, reinterpret_cast<jbyte*>(text.data()));
    if (env->ExceptionCheck()) return nullptr;
    return evaluate(env, text, timeout, callback);
}
