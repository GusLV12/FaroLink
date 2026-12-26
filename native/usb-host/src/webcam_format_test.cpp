#include "webcam_format.hpp"
#include <array>
#include <vector>

using namespace farolink;
static bool better(WebcamFormat a, WebcamFormat b) { return webcamRank(a) < webcamRank(b); }
int main() {
    if (!better({1280, 720, 30}, {1920, 1080, 30}) || !better({1920, 1080, 30}, {640, 480, 30})) return 1;
    if (!better({640, 480, 30}, {1280, 720, 10}) || !better({1280, 720, 30}, {1280, 720, 60})) return 2;
    if (!better({1024, 768, 30}, {800, 600, 30}) || !better({800, 600, 30}, {3840, 2160, 30}) || !better({2560, 1440, 30}, {3840, 2160, 30})) return 3;
    const auto same = webcamFit(1280, 720);
    if (same.innerWidth != 1280 || same.innerHeight != 720 || same.left || same.top) return 4;
    const auto square = webcamFit(1024, 1024);
    if (square.width != 1280 || square.innerWidth != 720 || square.left != 280 || square.top) return 5;
    const auto small = webcamFit(320, 240);
    if (small.width != 640 || small.height != 480 || small.innerWidth != 640 || small.innerHeight != 480) return 6;
    // Top row blue, bottom row red, stored bottom-up as Windows may give it.
    const std::array<uint8_t, 16> stored{0, 0, 255, 0, 0, 0, 255, 0, 255, 0, 0, 0, 255, 0, 0, 0};
    const auto fit = webcamFit(2, 2);
    std::vector<uint8_t> rgba(static_cast<size_t>(fit.width) * fit.height * 4, 7);
    webcamToRgba(stored.data() + 8, -8, 2, 2, fit, rgba.data());
    const auto at = [&](uint32_t x, uint32_t y) { return rgba.data() + (static_cast<size_t>(y) * fit.width + x) * 4; };
    if (at(0, 0)[0] || at(0, 0)[3] != 255) return 7;                       // black bar
    if (at(320, 0)[2] != 255 || at(320, 0)[0] || at(320, 479)[0] != 255 || at(320, 479)[2]) return 8;
    const WebcamFit exact{2, 2, 0, 0, 2, 2};
    std::array<uint8_t, 16> copy{};
    webcamToRgba(stored.data() + 8, -8, 2, 2, exact, copy.data());
    return copy == std::array<uint8_t, 16>{0, 0, 255, 255, 0, 0, 255, 255, 255, 0, 0, 255, 255, 0, 0, 255} ? 0 : 9;
}
