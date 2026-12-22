#pragma once
#include <cwchar>
#include <iterator>
#include <string>

namespace farolink {
// Virtual cameras, FaroLink's own included, are published under other enumerators such as SWD.
inline bool usbCameraLink(const std::wstring& link) {
    constexpr wchar_t prefix[] = L"\\\\?\\usb#";
    return _wcsnicmp(link.c_str(), prefix, std::size(prefix) - 1) == 0;
}
// One line per USB camera: symbolic link and friendly name (tab separated). Never activates a camera.
std::string listWebcams();
}
