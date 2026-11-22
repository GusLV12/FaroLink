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
    void publish(const uint8_t* data, size_t count, uint32_t width, uint32_t height) { publisher_->publish(data, count, width, height); }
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
        if (!pixels || env->GetArrayLength(pixels) < 8) throw std::runtime_error("Fotograma de cámara virtual inválido");
        jbyte header[8]{}; env->GetByteArrayRegion(pixels, 0, 8, header);
        if (env->ExceptionCheck()) return;
        auto dimension = [&](int offset) {
            uint32_t value = 0;
            for (int i = 0; i < 4; ++i) value = (value << 8) | static_cast<uint8_t>(header[offset + i]);
            return value;
        };
        const uint32_t frameWidth = dimension(0), frameHeight = dimension(4);
        if (!farolink::virtual_camera::valid_size(frameWidth, frameHeight) ||
            env->GetArrayLength(pixels) != 8 + static_cast<jsize>(frameWidth * frameHeight * 4)) throw std::runtime_error("Dimensiones de cámara virtual inválidas");
        std::lock_guard lock(guard);
        if (!camera) return;
        std::vector<uint8_t> bytes(static_cast<size_t>(frameWidth) * frameHeight * 4);
        env->GetByteArrayRegion(pixels, 8, static_cast<jsize>(bytes.size()), reinterpret_cast<jbyte*>(bytes.data()));
        if (env->ExceptionCheck()) return;
        if (rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270) throw std::runtime_error("Orientación de cámara inválida");
        if (rotation == 0) { camera->publish(bytes.data(), bytes.size(), frameWidth, frameHeight); return; }
        const int w = static_cast<int>(frameWidth), h = static_cast<int>(frameHeight);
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
        camera->publish(output.data(), output.size(), frameWidth, frameHeight);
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
