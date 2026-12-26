#pragma once
#include <windows.h>
#include <mfidl.h>
#include <mfreadwrite.h>
#include <wrl/client.h>
#include <cstdint>
#include <string>
#include <vector>

namespace farolink {
class WebcamSamples;
// Turns a camera on for as long as it lives. One thread creates, reads and destroys it; only cancel() may come from another.
class WebcamCapture {
public:
    explicit WebcamCapture(const std::wstring& link);
    ~WebcamCapture();
    WebcamCapture(const WebcamCapture&) = delete;
    WebcamCapture& operator=(const WebcamCapture&) = delete;
    // Width and height, big endian, and RGBA; empty when the camera skipped an image. Waits for the next one.
    std::vector<uint8_t> read();
    // Ends a read() in progress, and any later one, with an error. Never waits; destroying the capture turns the camera off.
    void cancel();
private:
    void open(const std::wstring& link);
    void chooseFormat();
    void readGeometry();
    void cleanup();
    Microsoft::WRL::ComPtr<IMFMediaSource> source_;
    Microsoft::WRL::ComPtr<IMFSourceReader> reader_;
    Microsoft::WRL::ComPtr<WebcamSamples> samples_;
    UINT32 width_{}, height_{};
    LONG stride_{};
    bool com_{}, mf_{};
};
}
