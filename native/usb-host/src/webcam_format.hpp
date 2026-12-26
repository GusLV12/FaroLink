#pragma once
#include <algorithm>
#include <cstdint>
#include <cstdlib>
#include <tuple>

namespace farolink {
struct WebcamFormat { uint32_t width, height, rate; };

// Lower is better. A smooth image comes first, then 720p, which every effect handles at 30 FPS.
inline auto webcamRank(const WebcamFormat& f) {
    const auto area = static_cast<int64_t>(f.width) * f.height;
    const int size = f.width == 1280 && f.height == 720 ? 0 : f.width == 1920 && f.height == 1080 ? 1 : f.width == 640 && f.height == 480 ? 2 :
        area > 1920 * 1080 ? 4 : f.width >= 640 ? 3 : 5;
    // Below 640 and in between the largest wins; above 1080p the smallest does.
    return std::make_tuple(f.rate < 24, size, size == 4 ? area : -area, std::abs(static_cast<int>(f.rate) - 30));
}

// The virtual camera accepts three sizes. Any other image goes whole inside one of them, with black bars.
struct WebcamFit { uint32_t width, height, left, top, innerWidth, innerHeight; };
inline WebcamFit webcamFit(uint32_t width, uint32_t height) {
    WebcamFit fit{1280, 720, 0, 0, 0, 0};
    if (width == 1920 && height == 1080) { fit.width = 1920; fit.height = 1080; }
    else if (width <= 640 && height <= 480) { fit.width = 640; fit.height = 480; }
    const bool wide = static_cast<uint64_t>(width) * fit.height >= static_cast<uint64_t>(height) * fit.width;
    fit.innerWidth = wide ? fit.width : std::max<uint32_t>(1, static_cast<uint32_t>(static_cast<uint64_t>(width) * fit.height / height));
    fit.innerHeight = wide ? std::max<uint32_t>(1, static_cast<uint32_t>(static_cast<uint64_t>(height) * fit.width / width)) : fit.height;
    fit.left = (fit.width - fit.innerWidth) / 2; fit.top = (fit.height - fit.innerHeight) / 2;
    return fit;
}

// BGRX rows, bottom-up when the stride is negative, to opaque RGBA. "first" is the top row of the image.
inline void webcamToRgba(const uint8_t* first, ptrdiff_t stride, uint32_t width, uint32_t height, const WebcamFit& fit, uint8_t* rgba) {
    const bool exact = fit.innerWidth == width && fit.innerHeight == height;
    for (uint32_t y = 0; y < fit.height; ++y) for (uint32_t x = 0; x < fit.width; ++x) {
        uint8_t* out = rgba + (static_cast<size_t>(y) * fit.width + x) * 4;
        out[0] = out[1] = out[2] = 0; out[3] = 255;
        if (x < fit.left || y < fit.top || x >= fit.left + fit.innerWidth || y >= fit.top + fit.innerHeight) continue;
        const uint32_t ix = x - fit.left, iy = y - fit.top;
        if (exact) { const uint8_t* in = first + static_cast<ptrdiff_t>(iy) * stride + ix * 4; out[0] = in[2]; out[1] = in[1]; out[2] = in[0]; continue; }
        // Bilinear, in 1/256 of a pixel.
        const int64_t sx = std::clamp<int64_t>((2LL * ix + 1) * width * 128 / fit.innerWidth - 128, 0, (width - 1) * 256LL);
        const int64_t sy = std::clamp<int64_t>((2LL * iy + 1) * height * 128 / fit.innerHeight - 128, 0, (height - 1) * 256LL);
        const auto x0 = sx >> 8, y0 = sy >> 8, x1 = std::min<int64_t>(x0 + 1, width - 1), y1 = std::min<int64_t>(y0 + 1, height - 1);
        const int fx = static_cast<int>(sx & 255), fy = static_cast<int>(sy & 255);
        const uint8_t* a = first + y0 * stride; const uint8_t* b = first + y1 * stride;
        for (int c = 0; c < 3; ++c) {
            const int i = 2 - c;
            const int up = a[x0 * 4 + i] * (256 - fx) + a[x1 * 4 + i] * fx, down = b[x0 * 4 + i] * (256 - fx) + b[x1 * 4 + i] * fx;
            out[c] = static_cast<uint8_t>((up * (256 - fy) + down * fy + 32768) >> 16);
        }
    }
}
}
