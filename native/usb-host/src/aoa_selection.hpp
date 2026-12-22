#pragma once
#include <windows.h>
#include <objbase.h>
#include <algorithm>
#include <string>
#include <vector>

namespace farolink::selection {
inline bool parseMulti(const wchar_t* data, size_t count, std::vector<std::wstring>& result) {
    result.clear();
    if (count < 2 || data[count - 1] || data[count - 2]) return false;
    size_t i = 0;
    while (i + 1 < count && data[i]) {
        size_t end = i;
        while (end < count && data[end]) ++end;
        if (end >= count) return false;
        result.emplace_back(data + i, end - i);
        i = end + 1;
    }
    for (; i < count; ++i) if (data[i]) return false;
    return true;
}
// 2D01 also carries ADB, so only its function 0 is the accessory. 2D00 is the accessory alone, without USB debugging.
inline bool accessoryHardware(const std::vector<std::wstring>& ids) {
    return std::any_of(ids.begin(), ids.end(), [](const auto& id) {
        return _wcsicmp(id.c_str(), L"USB\\VID_18D1&PID_2D01&MI_00") == 0 || _wcsicmp(id.c_str(), L"USB\\VID_18D1&PID_2D00") == 0;
    });
}
inline bool accessory(const std::vector<std::wstring>& ids, const wchar_t* service) {
    return _wcsicmp(service, L"WinUSB") == 0 && accessoryHardware(ids);
}
inline void addGuids(std::vector<GUID>& guids, const std::vector<std::wstring>& values) {
    for (const auto& value : values) {
        GUID guid{};
        if (CLSIDFromString(value.c_str(), &guid) == S_OK && std::none_of(guids.begin(), guids.end(), [&](const GUID& known) { return IsEqualGUID(known, guid); })) guids.push_back(guid);
    }
}
inline bool sameInstance(const std::wstring& current, const wchar_t* candidate) {
    return current.empty() || _wcsicmp(current.c_str(), candidate) == 0;
}
template <typename TryOpen>
bool tryPaths(const std::vector<std::wstring>& paths, TryOpen attempt) {
    for (const auto& path : paths) if (attempt(path)) return true;
    return false;
}
}
