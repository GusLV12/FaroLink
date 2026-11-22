#pragma once

#include <cstdint>
#include <stdexcept>
#include <string>

struct VideoGeometry {
    uint32_t codedWidth, codedHeight, width, height, left, top;
};

// H.264 may pad a coded frame to macroblock boundaries. The displayed area
// must still be exactly the profile negotiated over the authenticated channel.
inline VideoGeometry videoGeometry(uint32_t codedWidth, uint32_t codedHeight,
    uint32_t expectedWidth, uint32_t expectedHeight, uint32_t left, uint32_t top,
    uint32_t displayWidth, uint32_t displayHeight) {
    if (!codedWidth || !codedHeight || codedWidth % 2 || codedHeight % 2 ||
        !expectedWidth || !expectedHeight || expectedWidth % 2 || expectedHeight % 2 ||
        codedWidth > expectedWidth + 15 || codedHeight > expectedHeight + 15 ||
        displayWidth != expectedWidth || displayHeight != expectedHeight ||
        left % 2 || top % 2 || left > codedWidth || top > codedHeight ||
        displayWidth > codedWidth - left || displayHeight > codedHeight - top)
        throw std::runtime_error("Dimensiones de vídeo inválidas: fotograma " + std::to_string(codedWidth) + "x" + std::to_string(codedHeight) +
            ", área " + std::to_string(displayWidth) + "x" + std::to_string(displayHeight) +
            ", esperada " + std::to_string(expectedWidth) + "x" + std::to_string(expectedHeight));
    return {codedWidth, codedHeight, displayWidth, displayHeight, left, top};
}
