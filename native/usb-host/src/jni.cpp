#include "aoa.hpp"
#include "webcams.hpp"
#include <jni.h>
#include <map>
#include <mutex>
#include <vector>

static std::mutex registryMutex;
static std::map<jlong, std::shared_ptr<farolink::Accessory>> registry;
static jlong nextId = 1;
static void fail(JNIEnv* env, const std::exception& e) { env->ThrowNew(env->FindClass("java/io/IOException"), e.what()); }
static std::shared_ptr<farolink::Accessory> get(jlong id) {
    std::lock_guard<std::mutex> guard(registryMutex);
    auto it = registry.find(id);
    if (it == registry.end()) throw farolink::UsbError("Sesión USB cerrada");
    return it->second;
}
extern "C" {
JNIEXPORT jint JNICALL Java_com_farolink_desktop_usb_NativeUsb_negotiate(JNIEnv* env, jobject, jint vendor, jint product, jboolean start) {
    try { return farolink::negotiate(static_cast<uint16_t>(vendor), static_cast<uint16_t>(product), start); }
    catch (const std::exception& e) { fail(env, e); return -1; }
}
JNIEXPORT jstring JNICALL Java_com_farolink_desktop_usb_NativeUsb_list(JNIEnv* env, jobject) {
    try { return env->NewStringUTF(farolink::listUsbDevices().c_str()); }
    catch (const std::exception& e) { fail(env, e); return nullptr; }
}
JNIEXPORT jstring JNICALL Java_com_farolink_desktop_usb_NativeUsb_webcams(JNIEnv* env, jobject) {
    try { return env->NewStringUTF(farolink::listWebcams().c_str()); }
    catch (const std::exception& e) { fail(env, e); return nullptr; }
}
JNIEXPORT jstring JNICALL Java_com_farolink_desktop_usb_NativeUsb_accessoryStatus(JNIEnv* env, jobject) {
    try { return env->NewStringUTF(farolink::accessoryStatus().c_str()); }
    catch (const std::exception& e) { fail(env, e); return nullptr; }
}
JNIEXPORT jlong JNICALL Java_com_farolink_desktop_usb_NativeUsb_open(JNIEnv* env, jobject) {
    try {
        auto device = std::make_shared<farolink::Accessory>();
        std::lock_guard<std::mutex> guard(registryMutex);
        jlong id = nextId++; registry.emplace(id, device); return id;
    } catch (const std::exception& e) { fail(env, e); return 0; }
}
JNIEXPORT jint JNICALL Java_com_farolink_desktop_usb_NativeUsb_read(JNIEnv* env, jobject, jlong id, jbyteArray bytes) {
    try {
        auto device = get(id);
        auto size = env->GetArrayLength(bytes);
        if (size < 512 || size > 65536) throw farolink::UsbError("Tamaño de lectura inválido");
        std::vector<unsigned char> buffer(size);
        int n = device->read(buffer.data(), size);
        if (n) env->SetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte*>(buffer.data()));
        return n;
    } catch (const std::exception& e) { fail(env, e); return -1; }
}
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeUsb_write(JNIEnv* env, jobject, jlong id, jbyteArray bytes) {
    try {
        auto device = get(id); auto size = env->GetArrayLength(bytes);
        if (size < 1 || size > 65536) throw farolink::UsbError("Tamaño de escritura inválido");
        std::vector<unsigned char> buffer(size);
        env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte*>(buffer.data()));
        device->write(buffer.data(), size);
    } catch (const std::exception& e) { fail(env, e); }
}
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeUsb_close(JNIEnv*, jobject, jlong id) {
    std::lock_guard<std::mutex> guard(registryMutex);
    auto it = registry.find(id);
    if (it != registry.end()) { it->second->cancel(); registry.erase(it); }
}
}
