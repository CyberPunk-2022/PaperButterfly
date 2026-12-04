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

extern "C" JNIEXPORT jstring JNICALL
Java_com_xhyyxl_openui_probe_Probe_evaluate(JNIEnv* env, jclass, jstring bundle, jstring input) {
    auto context = JSGlobalContextCreate(nullptr);
    JSValueRef exception = nullptr;
    auto source = jsString(env, bundle);
    auto program = source ? jsString(env, input) : nullptr;
    jstring result = nullptr;
    if (source && program) {
        JSEvaluateScript(context, source, nullptr, nullptr, 1, &exception);
        JSStringRef call = JSStringCreateWithUTF8CString("(function(input) { return OpenUIProbe.run(input); })");
        JSValueRef function = exception ? nullptr : JSEvaluateScript(context, call, nullptr, nullptr, 1, &exception);
        JSStringRelease(call);
        JSValueRef argument = JSValueMakeString(context, program);
        JSValueRef value = nullptr;
        if (function && !exception) {
            auto callable = JSValueToObject(context, function, &exception);
            if (!exception) value = JSObjectCallAsFunction(context, callable, nullptr, 1, &argument, &exception);
        }
        if (exception || value) {
            auto output = JSValueToStringCopy(context, exception ? exception : value, nullptr);
            if (output) {
                result = env->NewString(JSStringGetCharactersPtr(output), JSStringGetLength(output));
                JSStringRelease(output);
            }
        }
        if (exception && result) {
            auto type = env->FindClass("java/lang/IllegalStateException");
            auto init = env->GetMethodID(type, "<init>", "(Ljava/lang/String;)V");
            env->Throw(static_cast<jthrowable>(env->NewObject(type, init, result)));
            result = nullptr;
        }
    }
    if (program) JSStringRelease(program);
    if (source) JSStringRelease(source);
    JSGlobalContextRelease(context);
    return result;
}
