#pragma once

#include <windows.h>
#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace farolink::virtual_camera {
constexpr uint32_t width = 1280, height = 720, frame_bytes = width * height * 4;
constexpr wchar_t pipe_name[] = L"\\\\.\\pipe\\FaroLink.VirtualCamera.v1";

// One authorized producer and Windows FrameServer; local machine only.
class FramePublisher {
    std::wstring name_;
    HANDLE pipe_{INVALID_HANDLE_VALUE};
    std::atomic<bool> stopping_{false};
    std::atomic<bool> connected_{false};
    std::mutex mutex_;
    std::vector<uint8_t> latest_;
    uint64_t updated_{};
    std::thread worker_;
    void serve();
public:
    explicit FramePublisher(bool testCurrentUser = false, const wchar_t* name = pipe_name);
    ~FramePublisher();
    FramePublisher(const FramePublisher&) = delete;
    FramePublisher& operator=(const FramePublisher&) = delete;
    void publish(const uint8_t* rgba, size_t size);
    void clear();
};

// No frame is returned after disconnect, or after its freshness deadline.
class FrameConsumer {
    std::wstring name_;
    std::atomic<bool> stopping_{false};
    std::mutex mutex_;
    std::vector<uint8_t> latest_;
    uint64_t updated_{};
    std::thread worker_;
    void receive();
public:
    explicit FrameConsumer(const wchar_t* name = pipe_name);
    ~FrameConsumer();
    FrameConsumer(const FrameConsumer&) = delete;
    FrameConsumer& operator=(const FrameConsumer&) = delete;
    bool copy(uint8_t* rgba, size_t size);
};
}
