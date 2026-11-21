#include <windows.h>
#include <mfapi.h>
#include <mfvirtualcamera.h>
#include <wrl/client.h>
#include <jni.h>
#include "../../virtual-camera/frame_pipe.h"
#include <condition_variable>
#include <algorithm>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>

namespace {
using Microsoft::WRL::ComPtr;
using farolink::virtual_camera::FramePublisher;
class VirtualCamera {
    std::unique_ptr<FramePublisher> publisher_;
    std::thread worker_;
    std::mutex mutex_;
    std::condition_variable condition_;
    bool ready_{}, stop_{};
    HRESULT result_{E_FAIL};
    void run() {
        HRESULT hr = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
        const bool com = SUCCEEDED(hr);
        bool mf = false;
        ComPtr<IMFVirtualCamera> camera;
        if (SUCCEEDED(hr)) { hr = MFStartup(MF_VERSION); mf = SUCCEEDED(hr); }
        if (SUCCEEDED(hr)) hr = MFCreateVirtualCamera(MFVirtualCameraType_SoftwareCameraSource,
            MFVirtualCameraLifetime_Session, MFVirtualCameraAccess_CurrentUser, L"FaroLink",
            L"{AD92D0A1-8ED8-4EBA-9D79-442A656843F1}", nullptr, 0, &camera);
        if (SUCCEEDED(hr)) hr = camera->Start(nullptr);
        {
            std::lock_guard lock(mutex_); result_ = hr; ready_ = true;
        }
        condition_.notify_all();
        if (SUCCEEDED(hr)) {
            std::unique_lock lock(mutex_);
            condition_.wait(lock, [this] { return stop_; });
            lock.unlock();
            camera->Stop(); camera->Shutdown();
        }
        camera.Reset();
        if (mf) MFShutdown();
        if (com) CoUninitialize();
    }
public:
    VirtualCamera() : publisher_(std::make_unique<FramePublisher>()) {
        worker_ = std::thread(&VirtualCamera::run, this);
        std::unique_lock lock(mutex_);
        condition_.wait(lock, [this] { return ready_; });
        if (FAILED(result_)) {
            auto result = result_; lock.unlock(); worker_.join();
            throw std::runtime_error("No se pudo activar la cámara virtual (HRESULT " + std::to_string(static_cast<unsigned long>(result)) + "). Revisa su instalación y los permisos de cámara de Windows.");
        }
    }
    ~VirtualCamera() {
        publisher_->clear();
        { std::lock_guard lock(mutex_); stop_ = true; }
        condition_.notify_all();
        if (worker_.joinable()) worker_.join();
        publisher_.reset();
    }
    void publish(const uint8_t* data, size_t count) { publisher_->publish(data, count); }
    void clear() { publisher_->clear(); }
};
std::mutex guard;
std::unique_ptr<VirtualCamera> camera;
void failure(JNIEnv* env, const std::exception& e) { env->ThrowNew(env->FindClass("java/io/IOException"), e.what()); }
}

extern "C" {
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeVirtualCamera_start(JNIEnv* env, jobject) {
    try { std::lock_guard lock(guard); if (!camera) camera = std::make_unique<VirtualCamera>(); }
    catch (const std::exception& e) { failure(env, e); }
}
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeVirtualCamera_publish(JNIEnv* env, jobject, jbyteArray pixels, jint rotation) {
    try {
        if (!pixels || env->GetArrayLength(pixels) != 8 + farolink::virtual_camera::frame_bytes) throw std::runtime_error("Dimensiones de cámara virtual inválidas");
        std::lock_guard lock(guard);
        if (!camera) return;
        std::vector<uint8_t> bytes(farolink::virtual_camera::frame_bytes);
        env->GetByteArrayRegion(pixels, 8, static_cast<jsize>(bytes.size()), reinterpret_cast<jbyte*>(bytes.data()));
        if (env->ExceptionCheck()) return;
        if (rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270) throw std::runtime_error("Orientación de cámara inválida");
        if (rotation == 0) { camera->publish(bytes.data(), bytes.size()); return; }
        constexpr int w = farolink::virtual_camera::width, h = farolink::virtual_camera::height;
        const int rw = rotation == 180 ? w : h, rh = rotation == 180 ? h : w;
        const int outW = rotation == 180 ? w : h * h / w, outH = h, left = (w - outW) / 2;
        std::vector<uint8_t> output(bytes.size(), 0);
        for (int y = 0; y < outH; ++y) for (int x = 0; x < outW; ++x) {
            const int rx = x * rw / outW, ry = y * rh / outH;
            int sx, sy;
            if (rotation == 90) { sx = ry; sy = h - 1 - rx; }
            else if (rotation == 180) { sx = w - 1 - rx; sy = h - 1 - ry; }
            else { sx = w - 1 - ry; sy = rx; }
            const auto source = (static_cast<size_t>(sy) * w + sx) * 4;
            const auto target = (static_cast<size_t>(y) * w + x + left) * 4;
            std::copy_n(bytes.data() + source, 4, output.data() + target);
        }
        camera->publish(output.data(), output.size());
    } catch (const std::exception& e) { failure(env, e); }
}
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeVirtualCamera_clear(JNIEnv*, jobject) {
    std::lock_guard lock(guard); if (camera) camera->clear();
}
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeVirtualCamera_stop(JNIEnv*, jobject) {
    std::unique_ptr<VirtualCamera> old;
    { std::lock_guard lock(guard); old = std::move(camera); }
}
}
