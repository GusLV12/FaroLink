#include "frame_pipe.h"
#include <chrono>
#include <thread>
#include <vector>

using namespace farolink::virtual_camera;
int main() {
    const std::wstring name = std::wstring(L"\\\\.\\pipe\\FaroLink.VirtualCamera.Test.") + std::to_wstring(GetCurrentProcessId());
    FrameConsumer consumer(name.c_str());
    std::vector<uint8_t> input(frame_bytes, 42), output(frame_bytes, 0);
    if (consumer.copy(output.data(), output.size())) return 1;
    {
        FramePublisher publisher(true, name.c_str());
        publisher.publish(input.data(), input.size());
        bool received = false;
        for (int i = 0; i < 30 && !received; ++i) {
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
            received = consumer.copy(output.data(), output.size());
        }
        if (!received || output != input) return 2;
        std::this_thread::sleep_for(std::chrono::milliseconds(1200));
        if (consumer.copy(output.data(), output.size())) return 3;
        publisher.publish(input.data(), input.size());
    }
    std::this_thread::sleep_for(std::chrono::milliseconds(1200));
    if (consumer.copy(output.data(), output.size())) return 4;
    return 0;
}
