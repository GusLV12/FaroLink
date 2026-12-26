#include <jni.h>
#include <map>
#include <memory>
#include <mutex>
#include <stdexcept>
#include "webcam_capture.hpp"

static std::mutex guard;
static std::map<jlong, std::unique_ptr<farolink::WebcamCapture>> captures;
static jlong nextCapture = 1;
static void fail(JNIEnv* env, const std::exception& e) { env->ThrowNew(env->FindClass("java/io/IOException"), e.what()); }
extern "C" {
JNIEXPORT jlong JNICALL Java_com_farolink_desktop_usb_NativeWebcam_open(JNIEnv* env, jobject, jstring link) {
    try {
        const jsize length = env->GetStringLength(link);
        if (length < 1 || length > 1024) throw std::runtime_error("Webcam inválida");
        std::wstring name(static_cast<size_t>(length), L'\0');
        env->GetStringRegion(link, 0, length, reinterpret_cast<jchar*>(name.data()));
        auto capture = std::make_unique<farolink::WebcamCapture>(name);
        std::lock_guard lock(guard);
        const jlong id = nextCapture++; captures.emplace(id, std::move(capture)); return id;
    } catch (const std::exception& e) { fail(env, e); return 0; }
}
// The same thread opens, reads and closes, so the capture cannot disappear during a read.
JNIEXPORT jbyteArray JNICALL Java_com_farolink_desktop_usb_NativeWebcam_read(JNIEnv* env, jobject, jlong id) {
    try {
        farolink::WebcamCapture* capture;
        { std::lock_guard lock(guard); const auto it = captures.find(id); if (it == captures.end()) throw std::runtime_error("Webcam cerrada"); capture = it->second.get(); }
        const auto image = capture->read();
        if (image.empty()) return nullptr;
        const auto result = env->NewByteArray(static_cast<jsize>(image.size()));
        if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(image.size()), reinterpret_cast<const jbyte*>(image.data()));
        return result;
    } catch (const std::exception& e) { fail(env, e); return nullptr; }
}
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeWebcam_cancel(JNIEnv*, jobject, jlong id) {
    std::lock_guard lock(guard);
    const auto it = captures.find(id);
    if (it != captures.end()) it->second->cancel();
}
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeWebcam_close(JNIEnv*, jobject, jlong id) {
    std::unique_ptr<farolink::WebcamCapture> old;
    { std::lock_guard lock(guard); const auto it = captures.find(id); if (it != captures.end()) { old = std::move(it->second); captures.erase(it); } }
}
}
