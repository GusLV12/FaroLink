#pragma once
#include <cwctype>
#include <string>
#include <string_view>

namespace farolink {
// Only a direct parent with the same USB VID/PID identifies a composite function.
inline bool sameUsbProduct(std::wstring_view child, std::wstring_view parent) {
    auto prefix = [](std::wstring_view id) -> std::wstring {
        std::wstring value(id);
        for (auto& ch : value) ch = static_cast<wchar_t>(std::towupper(ch));
        if (value.size() < 21 || value.compare(0, 8, L"USB\\VID_") != 0 || value.compare(12, 5, L"&PID_") != 0) return {};
        for (size_t i : {size_t(8), size_t(9), size_t(10), size_t(11), size_t(17), size_t(18), size_t(19), size_t(20)}) {
            if (!std::iswxdigit(value[i])) return {};
        }
        if (value.size() > 21 && value[21] != L'&' && value[21] != L'\\') return {};
        return value.substr(0, 21);
    };
    const auto childId = prefix(child);
    return !childId.empty() && childId == prefix(parent);
}
}
