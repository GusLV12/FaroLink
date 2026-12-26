#include "webcam_capture.hpp"
#include <mfapi.h>
#include <mferror.h>
#include <wrl/implements.h>
#include <algorithm>
#include <condition_variable>
#include <mutex>
#include <stdexcept>
#include <utility>
#include "webcam_format.hpp"

using Microsoft::WRL::ComPtr;
namespace farolink {
namespace {
constexpr DWORD video = static_cast<DWORD>(MF_SOURCE_READER_FIRST_VIDEO_STREAM);
void checked(HRESULT hr) {
    if (SUCCEEDED(hr)) return;
    switch (hr) {
    case E_ACCESSDENIED: throw std::runtime_error("Windows no permite usar la cámara. Revisa Configuración, Privacidad y seguridad, Cámara.");
    case MF_E_VIDEO_RECORDING_DEVICE_INVALIDATED: case HRESULT_FROM_WIN32(ERROR_DEVICE_NOT_CONNECTED): case HRESULT_FROM_WIN32(ERROR_GEN_FAILURE):
        throw std::runtime_error("La webcam se desconectó.");
    case MF_E_VIDEO_RECORDING_DEVICE_PREEMPTED: case MF_E_HW_MFT_FAILED_START_STREAMING:
    case HRESULT_FROM_WIN32(ERROR_SHARING_VIOLATION): case HRESULT_FROM_WIN32(ERROR_BUSY):
        throw std::runtime_error("Otra aplicación está usando la webcam. Ciérrala y vuelve a intentarlo.");
    default: throw std::runtime_error("No se pudo usar la webcam (error " + std::to_string(static_cast<unsigned long>(hr)) + ").");
    }
}
}
// The blocking way of reading may never return once the camera is shut down from another thread, so Windows
// delivers each image here and the wait can always be ended.
class WebcamSamples : public Microsoft::WRL::RuntimeClass<Microsoft::WRL::RuntimeClassFlags<Microsoft::WRL::ClassicCom>, IMFSourceReaderCallback> {
public:
    struct Result { HRESULT status = S_OK; DWORD flags = 0; ComPtr<IMFSample> sample; };
    IFACEMETHODIMP OnReadSample(HRESULT status, DWORD, DWORD flags, LONGLONG, IMFSample* sample) override {
        { std::lock_guard lock(mutex_); result_ = {status, flags, sample}; ready_ = true; }
        changed_.notify_all();
        return S_OK;
    }
    IFACEMETHODIMP OnFlush(DWORD) override { return S_OK; }
    IFACEMETHODIMP OnEvent(DWORD, IMFMediaEvent*) override { return S_OK; }
    void cancel() { { std::lock_guard lock(mutex_); cancelled_ = true; } changed_.notify_all(); }
    Result next() {
        std::unique_lock lock(mutex_);
        changed_.wait(lock, [this] { return ready_ || cancelled_; });
        if (cancelled_) throw std::runtime_error("Webcam cerrada");
        ready_ = false;
        return std::exchange(result_, {});
    }
private:
    std::mutex mutex_;
    std::condition_variable changed_;
    Result result_;
    bool ready_ = false, cancelled_ = false;
};
WebcamCapture::WebcamCapture(const std::wstring& link) {
    try {
        samples_ = Microsoft::WRL::Make<WebcamSamples>();
        if (!samples_) throw std::bad_alloc();
        checked(CoInitializeEx(nullptr, COINIT_MULTITHREADED)); com_ = true;
        checked(MFStartup(MF_VERSION)); mf_ = true;
        open(link);
        chooseFormat();
        checked(reader_->SetStreamSelection(static_cast<DWORD>(MF_SOURCE_READER_ALL_STREAMS), FALSE));
        checked(reader_->SetStreamSelection(video, TRUE));
    } catch (...) { cleanup(); throw; }
}
WebcamCapture::~WebcamCapture() { cleanup(); }
void WebcamCapture::cleanup() {
    reader_.Reset();
    if (source_) source_->Shutdown();
    source_.Reset();
    if (mf_) MFShutdown();
    if (com_) CoUninitialize();
}
void WebcamCapture::cancel() { samples_->cancel(); }
void WebcamCapture::open(const std::wstring& link) {
    ComPtr<IMFAttributes> device, options;
    checked(MFCreateAttributes(&device, 2));
    checked(device->SetGUID(MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE, MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_GUID));
    checked(device->SetString(MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_SYMBOLIC_LINK, link.c_str()));
    checked(MFCreateDeviceSource(device.Get(), &source_));
    checked(MFCreateAttributes(&options, 2));
    checked(options->SetUINT32(MF_SOURCE_READER_ENABLE_ADVANCED_VIDEO_PROCESSING, TRUE));
    checked(options->SetUnknown(MF_SOURCE_READER_ASYNC_CALLBACK, samples_.Get()));
    checked(MFCreateSourceReaderFromMediaSource(source_.Get(), options.Get(), &reader_));
}
void WebcamCapture::chooseFormat() {
    struct Option { WebcamFormat format; ComPtr<IMFMediaType> type; };
    std::vector<Option> options;
    ComPtr<IMFMediaType> type;
    for (DWORD i = 0; SUCCEEDED(reader_->GetNativeMediaType(video, i, &type)); ++i, type.Reset()) {
        UINT32 width = 0, height = 0, top = 0, bottom = 1;
        if (FAILED(MFGetAttributeSize(type.Get(), MF_MT_FRAME_SIZE, &width, &height)) || !width || !height || width > 8192 || height > 8192) continue;
        if (FAILED(MFGetAttributeRatio(type.Get(), MF_MT_FRAME_RATE, &top, &bottom)) || !bottom) { top = 30; bottom = 1; }
        options.push_back({{width, height, (top + bottom / 2) / bottom}, type});
    }
    std::stable_sort(options.begin(), options.end(), [](const Option& a, const Option& b) { return webcamRank(a.format) < webcamRank(b.format); });
    HRESULT last = MF_E_INVALIDMEDIATYPE;
    // Windows may list a format that it cannot convert, so the next best one is tried.
    for (const auto& option : options) {
        ComPtr<IMFMediaType> output;
        last = reader_->SetCurrentMediaType(video, nullptr, option.type.Get());
        if (SUCCEEDED(last)) last = MFCreateMediaType(&output);
        if (SUCCEEDED(last)) last = output->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video);
        if (SUCCEEDED(last)) last = output->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_RGB32);
        if (SUCCEEDED(last)) last = MFSetAttributeSize(output.Get(), MF_MT_FRAME_SIZE, option.format.width, option.format.height);
        if (SUCCEEDED(last)) last = reader_->SetCurrentMediaType(video, nullptr, output.Get());
        if (SUCCEEDED(last)) { readGeometry(); return; }
    }
    checked(last);
}
void WebcamCapture::readGeometry() {
    ComPtr<IMFMediaType> type;
    checked(reader_->GetCurrentMediaType(video, &type));
    checked(MFGetAttributeSize(type.Get(), MF_MT_FRAME_SIZE, &width_, &height_));
    if (!width_ || !height_ || width_ > 8192 || height_ > 8192) throw std::runtime_error("La webcam envió una imagen de tamaño inválido.");
    UINT32 value = 0;
    stride_ = SUCCEEDED(type->GetUINT32(MF_MT_DEFAULT_STRIDE, &value)) ? static_cast<LONG>(value) : static_cast<LONG>(width_ * 4);
    if (static_cast<UINT32>(std::abs(stride_)) < width_ * 4) throw std::runtime_error("La webcam envió una imagen con formato inválido.");
}
std::vector<uint8_t> WebcamCapture::read() {
    checked(reader_->ReadSample(video, 0, nullptr, nullptr, nullptr, nullptr));
    const auto [status, flags, sample] = samples_->next();
    checked(status);
    if (flags & (MF_SOURCE_READERF_ERROR | MF_SOURCE_READERF_ENDOFSTREAM)) throw std::runtime_error("La webcam dejó de enviar imagen.");
    if (flags & MF_SOURCE_READERF_CURRENTMEDIATYPECHANGED) readGeometry();
    if (!sample) return {};
    ComPtr<IMFMediaBuffer> buffer;
    checked(sample->ConvertToContiguousBuffer(&buffer));
    BYTE* data = nullptr;
    DWORD size = 0;
    checked(buffer->Lock(&data, nullptr, &size));
    const size_t row = static_cast<size_t>(std::abs(stride_));
    if (size < row * (height_ - 1) + static_cast<size_t>(width_) * 4) { buffer->Unlock(); throw std::runtime_error("La webcam envió una imagen incompleta."); }
    const auto fit = webcamFit(width_, height_);
    std::vector<uint8_t> result;
    try { result.resize(8 + static_cast<size_t>(fit.width) * fit.height * 4); } catch (...) { buffer->Unlock(); throw; }
    for (int i = 0; i < 4; ++i) { result[i] = static_cast<uint8_t>(fit.width >> (24 - 8 * i)); result[4 + i] = static_cast<uint8_t>(fit.height >> (24 - 8 * i)); }
    webcamToRgba(stride_ < 0 ? data + row * (height_ - 1) : data, stride_, width_, height_, fit, result.data() + 8);
    buffer->Unlock();
    return result;
}
}
