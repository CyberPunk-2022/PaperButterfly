#include <JavaScriptCore/JavaScript.h>
#include <jni.h>

// Preserve UTF-16 in both directions, including emoji and embedded NULs.
static JSStringRef jsString(JNIEnv* env, jstring value) {
    const jchar* text = env->GetStringChars(value, nullptr);
    if (!text) return nullptr;
    auto string = JSStringCreateWithCharacters(text, env->GetStringLength(value));
    env->ReleaseStringChars(value, text);
    return string;
}

// OpenUIRuntime serializes access to each context. Only the app bundle is evaluated as JavaScript.
// Model programs and field values always cross the bridge as a string argument.
static jstring run(JNIEnv* env, jstring bundle, jstring input,
                   JSGlobalContextRef& context, JSObjectRef& callable) {
    JSValueRef error = nullptr;
    if (!context) {
        context = JSGlobalContextCreate(nullptr);
        auto source = jsString(env, bundle);
        if (!source) return nullptr;
        JSEvaluateScript(context, source, nullptr, nullptr, 1, &error);
        JSStringRelease(source);
        auto getter = JSStringCreateWithUTF8CString("PaperButterflyOpenUI.run");
        auto function = error ? nullptr : JSEvaluateScript(context, getter, nullptr, nullptr, 1, &error);
        JSStringRelease(getter);
        if (function && !error) {
            callable = JSValueToObject(context, function, &error);
            if (callable) JSValueProtect(context, callable);
        }
    }
    if (!callable || error) return nullptr;
    auto data = jsString(env, input);
    if (!data) return nullptr;
    auto argument = JSValueMakeString(context, data);
    JSStringRelease(data);
    auto value = JSObjectCallAsFunction(context, callable, nullptr, 1, &argument, &error);
    if (!value || error) return nullptr;
    auto output = JSValueToStringCopy(context, value, &error);
    if (!output || error) return nullptr;
    auto result = env->NewString(JSStringGetCharactersPtr(output), JSStringGetLength(output));
    JSStringRelease(output);
    return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_xhyyxl_paperbutterfly_openui_OpenUIRuntime_evaluate(JNIEnv* env, jobject, jstring bundle, jstring input) {
    static JSGlobalContextRef context = nullptr;
    static JSObjectRef callable = nullptr;
    return run(env, bundle, input, context, callable);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_xhyyxl_paperbutterfly_openui_OpenUIRuntime_evaluateSearch(JNIEnv* env, jobject, jstring bundle, jstring input) {
    static JSGlobalContextRef context = nullptr;
    static JSObjectRef callable = nullptr;
    return run(env, bundle, input, context, callable);
}
