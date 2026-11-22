#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mftransform.h>
#include <mferror.h>
#include <wmcodecdsp.h>
#include <wrl/client.h>
#include <jni.h>
#include <vector>
#include <stdexcept>
#include <string>
#include <algorithm>
#include <utility>
#include "video_geometry.h"

using Microsoft::WRL::ComPtr;
static void checked(HRESULT hr) { if (FAILED(hr)) throw std::runtime_error("Error Media Foundation: " + std::to_string(static_cast<unsigned long>(hr))); }
struct Decoder {
    ComPtr<IMFTransform> transform;
    UINT32 width{}, height{}, codedWidth{}, codedHeight{}, cropLeft{}, cropTop{};
    UINT32 expectedWidth{}, expectedHeight{};
    UINT32 frameRate{};
    LONG stride{};
    bool comStarted{}, mfStarted{};
    void outputType() {
        ComPtr<IMFMediaType> type;
        for (DWORD i = 0; SUCCEEDED(transform->GetOutputAvailableType(0, i, &type)); ++i, type.Reset()) {
            GUID subtype{};
            if (SUCCEEDED(type->GetGUID(MF_MT_SUBTYPE, &subtype)) && subtype == MFVideoFormat_NV12) {
                checked(transform->SetOutputType(0, type.Get(), 0));
                checked(MFGetAttributeSize(type.Get(), MF_MT_FRAME_SIZE, &codedWidth, &codedHeight));
                MFVideoArea aperture{};
                UINT32 apertureBytes = 0;
                HRESULT areaResult = type->GetBlob(MF_MT_MINIMUM_DISPLAY_APERTURE, reinterpret_cast<UINT8*>(&aperture), sizeof(aperture), &apertureBytes);
                if (areaResult == MF_E_ATTRIBUTENOTFOUND) areaResult = type->GetBlob(MF_MT_GEOMETRIC_APERTURE, reinterpret_cast<UINT8*>(&aperture), sizeof(aperture), &apertureBytes);
                UINT32 left = 0, top = 0, displayWidth = expectedWidth, displayHeight = expectedHeight;
                if (SUCCEEDED(areaResult)) {
                    if (apertureBytes != sizeof(aperture) || aperture.OffsetX.value < 0 || aperture.OffsetY.value < 0 ||
                        aperture.OffsetX.fract || aperture.OffsetY.fract || aperture.Area.cx <= 0 || aperture.Area.cy <= 0)
                        throw std::runtime_error("Área visible de vídeo inválida");
                    left = aperture.OffsetX.value; top = aperture.OffsetY.value;
                    displayWidth = static_cast<UINT32>(aperture.Area.cx); displayHeight = static_cast<UINT32>(aperture.Area.cy);
                } else if (areaResult != MF_E_ATTRIBUTENOTFOUND) checked(areaResult);
                const auto geometry = videoGeometry(codedWidth, codedHeight, expectedWidth, expectedHeight, left, top, displayWidth, displayHeight);
                width = geometry.width; height = geometry.height; cropLeft = geometry.left; cropTop = geometry.top;
                UINT32 value{};
                stride = SUCCEEDED(type->GetUINT32(MF_MT_DEFAULT_STRIDE, &value)) ? static_cast<LONG>(value) : static_cast<LONG>(codedWidth);
                if (stride < static_cast<LONG>(codedWidth) || stride > 8192) throw std::runtime_error("Stride inválido");
                return;
            }
        }
        throw std::runtime_error("Decodificador NV12 no disponible");
    }
    Decoder(int w, int h, int fps) : expectedWidth(static_cast<UINT32>(w)), expectedHeight(static_cast<UINT32>(h)), frameRate(static_cast<UINT32>(fps)) {
        try {
            checked(CoInitializeEx(nullptr, COINIT_MULTITHREADED)); comStarted = true;
            checked(MFStartup(MF_VERSION)); mfStarted = true;
            checked(CoCreateInstance(CLSID_CMSH264DecoderMFT, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&transform)));
            ComPtr<IMFAttributes> attributes;
            if (SUCCEEDED(transform->GetAttributes(&attributes))) attributes->SetUINT32(MF_LOW_LATENCY, TRUE);
            ComPtr<IMFMediaType> input;
            checked(MFCreateMediaType(&input));
            checked(input->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video));
            checked(input->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_H264));
            checked(MFSetAttributeSize(input.Get(), MF_MT_FRAME_SIZE, w, h));
            checked(MFSetAttributeRatio(input.Get(), MF_MT_FRAME_RATE, frameRate, 1));
            checked(input->SetUINT32(MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive));
            checked(transform->SetInputType(0, input.Get(), 0));
            outputType();
            checked(transform->ProcessMessage(MFT_MESSAGE_NOTIFY_BEGIN_STREAMING, 0));
            checked(transform->ProcessMessage(MFT_MESSAGE_NOTIFY_START_OF_STREAM, 0));
        } catch (...) { cleanup(); throw; }
    }
    void cleanup() { transform.Reset(); if (mfStarted) MFShutdown(); if (comStarted) CoUninitialize(); }
    ~Decoder() { cleanup(); }
    std::vector<unsigned char> drain() {
        std::vector<unsigned char> result;
        for (int attempts = 0; attempts < 16; ++attempts) {
            MFT_OUTPUT_STREAM_INFO info{}; checked(transform->GetOutputStreamInfo(0, &info));
            ComPtr<IMFSample> sample; checked(MFCreateSample(&sample));
            ComPtr<IMFMediaBuffer> buffer; checked(MFCreateMemoryBuffer(std::max(info.cbSize, static_cast<DWORD>(stride * codedHeight * 3 / 2)), &buffer));
            checked(sample->AddBuffer(buffer.Get()));
            MFT_OUTPUT_DATA_BUFFER out{}; out.pSample = sample.Get(); DWORD status{};
            HRESULT hr = transform->ProcessOutput(0, 1, &out, &status);
            if (out.pEvents) out.pEvents->Release();
            if (hr == MF_E_TRANSFORM_NEED_MORE_INPUT) break;
            if (hr == MF_E_TRANSFORM_STREAM_CHANGE) { outputType(); continue; }
            checked(hr);
            ComPtr<IMFMediaBuffer> contiguous; checked(sample->ConvertToContiguousBuffer(&contiguous));
            BYTE* data{}; DWORD count{}; checked(contiguous->Lock(&data, nullptr, &count));
            if (count < static_cast<DWORD>(stride * codedHeight * 3 / 2)) { contiguous->Unlock(); throw std::runtime_error("Fotograma NV12 incompleto"); }
            result.resize(8 + width * height * 4);
            for (int i = 0; i < 4; ++i) { result[i] = static_cast<unsigned char>(width >> (24 - 8 * i)); result[4 + i] = static_cast<unsigned char>(height >> (24 - 8 * i)); }
            // Each NV12 chroma pair belongs to four pixels. Reuse its conversion
            // for the 2x2 block instead of recalculating it for every pixel.
            auto clamp = [](int value) { return static_cast<unsigned char>(std::clamp(value, 0, 255)); };
            for (UINT32 y = 0; y < height; y += 2) for (UINT32 x = 0; x < width; x += 2) {
                const auto chroma = stride * codedHeight + ((y + cropTop) / 2) * stride + x + cropLeft;
                const int u = static_cast<int>(data[chroma]) - 128;
                const int v = static_cast<int>(data[chroma + 1]) - 128;
                const int red = 409 * v + 128, green = -100 * u - 208 * v + 128, blue = 516 * u + 128;
                for (UINT32 dy = 0; dy < 2; ++dy) for (UINT32 dx = 0; dx < 2; ++dx) {
                    const int luma = 298 * (static_cast<int>(data[(y + dy + cropTop) * stride + x + dx + cropLeft]) - 16);
                    const auto offset = 8 + ((y + dy) * width + x + dx) * 4;
                    result[offset] = clamp((luma + red) >> 8);
                    result[offset + 1] = clamp((luma + green) >> 8);
                    result[offset + 2] = clamp((luma + blue) >> 8);
                    result[offset + 3] = 255;
                }
            }
            contiguous->Unlock();
        }
        return result;
    }
    std::vector<unsigned char> decode(const unsigned char* data, int size, long long pts) {
        ComPtr<IMFMediaBuffer> buffer; checked(MFCreateMemoryBuffer(size, &buffer));
        BYTE* destination{}; checked(buffer->Lock(&destination, nullptr, nullptr));
        memcpy(destination, data, size); buffer->Unlock(); checked(buffer->SetCurrentLength(size));
        ComPtr<IMFSample> sample; checked(MFCreateSample(&sample)); checked(sample->AddBuffer(buffer.Get()));
        checked(sample->SetSampleTime(pts * 10)); checked(sample->SetSampleDuration(10000000LL / frameRate));
        auto previous = drain();
        checked(transform->ProcessInput(0, sample.Get(), 0));
        auto latest = drain(); return latest.empty() ? previous : latest;
    }
};
extern "C" {
JNIEXPORT jlong JNICALL Java_com_farolink_desktop_usb_NativeVideo_create(JNIEnv* env, jobject, jint width, jint height, jint fps) {
    try {
        const bool supported = (width == 640 && height == 480) || (width == 1280 && height == 720) || (width == 1920 && height == 1080);
        if (!supported || (fps != 15 && fps != 30 && fps != 60)) throw std::runtime_error("Perfil de vídeo no admitido");
        return reinterpret_cast<jlong>(new Decoder(width, height, fps));
    }
    catch (const std::exception& e) { env->ThrowNew(env->FindClass("java/io/IOException"), e.what()); return 0; }
}
#ifdef FAROLINK_DECODER_SMOKE
int main() {
    try {
        const auto padded = videoGeometry(1920, 1088, 1920, 1080, 0, 0, 1920, 1080);
        if (padded.codedHeight != 1088 || padded.height != 1080) return 3;
        try { videoGeometry(1920, 1100, 1920, 1080, 0, 0, 1920, 1080); return 4; } catch (const std::runtime_error&) {}
        try { videoGeometry(1920, 1088, 1920, 1080, 0, 10, 1920, 1080); return 5; } catch (const std::runtime_error&) {}
        for (const auto& size : { std::pair<int, int>{640, 480}, {1280, 720}, {1920, 1080} }) for (const auto fps : {15, 30, 60}) {
            Decoder decoder(size.first, size.second, fps);
            if (decoder.width != size.first || decoder.height != size.second || !decoder.drain().empty()) return 1;
        }
        return 0;
    } catch (...) { return 2; }
}
#endif
JNIEXPORT jbyteArray JNICALL Java_com_farolink_desktop_usb_NativeVideo_decode(JNIEnv* env, jobject, jlong id, jbyteArray data, jlong pts) {
    try {
        auto size = env->GetArrayLength(data);
        if (!id || size < 1 || size > 2 * 1024 * 1024 || pts < 0 || pts > INT64_MAX / 10) throw std::runtime_error("Vídeo inválido");
        std::vector<unsigned char> bytes(size); env->GetByteArrayRegion(data, 0, size, reinterpret_cast<jbyte*>(bytes.data()));
        auto rgba = reinterpret_cast<Decoder*>(id)->decode(bytes.data(), size, pts);
        if (rgba.empty()) return nullptr;
        auto result = env->NewByteArray(static_cast<jsize>(rgba.size()));
        if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(rgba.size()), reinterpret_cast<const jbyte*>(rgba.data()));
        return result;
    } catch (const std::exception& e) { env->ThrowNew(env->FindClass("java/io/IOException"), e.what()); return nullptr; }
}
JNIEXPORT void JNICALL Java_com_farolink_desktop_usb_NativeVideo_destroy(JNIEnv*, jobject, jlong id) { delete reinterpret_cast<Decoder*>(id); }
}
